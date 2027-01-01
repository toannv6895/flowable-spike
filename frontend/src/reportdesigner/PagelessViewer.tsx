import { useEffect, useMemo, useRef, useState } from "react";
import {
  cellClassOf, contentProfileFromRows, evalRowValue, fitFontSizePt,
  formatCellValue, groupRowCells, layoutPercents, measureTextMm,
  reportDateParts,
  solveTableLayout,
} from "./columnLayout";
import { Input } from "antd";
import {
  ArrowDownOutlined, ArrowUpOutlined, DownOutlined,
  PictureOutlined, RightOutlined, SearchOutlined,
} from "@ant-design/icons";
import {
  effectiveTableQuery, filterCollapsedPlan, freezeLeftOffsets,
  groupToggleKey, interactiveOf, nextTableSort,
  sortIndicesWithinGroups, type TableRuntimeQuery,
} from "./tableInteractive";
import {
  ReportBarcode, ReportImage, ReportQrCode,
} from "./ReportMedia";
import {
  allDatasetFields, amountWordsVi, derivePagelessSections,
  effectiveGroupPageBreakPolicy, fillPlaceholders,
  elementStyle, footerLabelSpan, hasTableFooter, mapRegionAlpha,
  pagelessHyperlinkHref, sampleValue,
  subtotalLabelText,
  validateLocal,
} from "./designerModel";
import {
  aggregateGroupDecimal, buildGroupRowPlan, displayModeOf,
  nestedConfigOf,
  distinctValues, groupRuns, parseNumericValue, sanitizeDisplayText,
  type GroupAggregate, type MergeSegmentCell,
} from "./groupDisplay";
import {
  appendPagelessRows, computePagelessWindow, filterSampleRows,
  formatPagelessTotal, pagelessFooterValue, shouldLoadMorePageless,
  type PagelessFeedFn,
} from "./pagelessWindow";
import { ELEMENT_LABEL } from "./designerUi";
import {
  categoryTotals, parseRichText, pivotRowsDecimal, seriesTotals,
  type AggregateKind,
} from "./elementRender";
import { formatDecimalPattern, patternScale } from "./decimal";
import type { Expression } from "./reportTypes";
import {
  lengthMm, rotationCss,
  mm, printableWidthMm, reportFontCss, tableBorderCss, commonHeaderCell, tableCellCss,
  sectionHeadingCss, summaryRowCss, tableStyleOf,
  type DatasetField, type ReportBand, type ReportDefinition,
  type ReportElement,
} from "./reportTypes";
import { guillocheSheetStyle } from "./reportPageBackground";
import { intlLocale, t, useLocale } from "../i18n";

/** Pageless viewer: the same banded definition rendered as one
 * continuous scroll (sections from `views.pageless`, derived when
 * absent). Bands are read, never mutated.
 *
 * With a server feed (`feed` prop + a chosen RECORD_TYPE source)
 * rows are real: cursor pages of 200 from /pageless/rows (read
 * permission enforced server-side), search/sort/filter
 * and footer totals computed server-side over the whole filtered
 * set. Without the feed, or when the server refuses (403: no
 * read grant), the viewer falls back to deterministic sample rows,
 * always labelled "Dữ liệu mẫu" so sample never reads as real.
 * The detail table is windowed (see pagelessWindow): at most a
 * viewport of rows plus overscan is in the DOM. */

const SAMPLE_ROWS = 24;
const PAGE_SIZE = 200;

type FeedState = {
  status: "sample" | "loading" | "real";
  rows: Record<string, unknown>[];
  total: number;
  nextCursor: string | null;
  totals: Record<string, unknown>;
  totalsTruncated: boolean;
  masked: Set<string>;
  tableRows: NonNullable<
    import("./pagelessWindow").PagelessFeedPage["tableRows"]>;
  notice: { key: string } | { text: string } | null;
};

const SAMPLE_STATE: FeedState = {
  status: "sample", rows: [], total: 0, nextCursor: null,
  totals: {}, totalsTruncated: false, masked: new Set(),
  tableRows: {},
  notice: null,
};

const PIE_COLORS = ["#0e7490", "#2563eb", "#059669", "#d97706",
  "#dc2626", "#7c3aed", "#db2777", "#65a30d"];
/** B4: authored series colours drive pageless too (print parity);
 * absent/empty keeps the pageless palette. */
export function chartColors(
    seriesColors?: string[]): string[] {
  const authored = (seriesColors ?? []).filter(
    (c) => typeof c === "string" && c.trim() !== "");
  return authored.length ? authored : PIE_COLORS;
}
export function pieGradient(
    data: { label: string; value: number }[],
    colors: string[] = PIE_COLORS): string {
  const palette = colors.length ? colors : PIE_COLORS;
  const total = data.reduce((a, d) => a + d.value, 0) || 1;
  let at = 0;
  const stops = data.map((d, i) => {
    const from = at;
    at += (d.value / total) * 100;
    return palette[i % palette.length] + " " + from + "% " + at + "%";
  });
  return "conic-gradient(" + stops.join(", ") + ")";
}

/** Signed scale including zero. Retest 2026-12-25: chart and
 * sparkline geometry used Math.abs, so a negative total drew as a
 * full positive bar/peak while the legend printed the negative
 * number — the opposite of the printed chart. */
function signedScale(values: number[]): {
  min: number; max: number; range: number; zeroFrac: number;
} {
  const min = Math.min(0, ...values);
  const max = Math.max(0, ...values);
  const range = max - min || 1;
  return { min, max, range, zeroFrac: (0 - min) / range };
}

export default function PagelessViewer({ value, parameters = {},
  feed }: {
  value: ReportDefinition;
  parameters?: Record<string, unknown>;
  feed?: PagelessFeedFn;
}) {
  const locale = useLocale();
  const rowCount = SAMPLE_ROWS;
  const [query, setQuery] = useState("");
  const [debouncedQuery, setDebouncedQuery] = useState("");
  const [sort] = useState<
    { field: string; direction: "ASC" | "DESC" } | null>(null);
  // T2 per-table runtime state: each table element filters and
  // sorts on its own; collapsed group instances by toggle key.
  const [tableRuntime, setTableRuntime] = useState<
    Record<string, TableRuntimeQuery>>({});
  const [debouncedTableRuntime, setDebouncedTableRuntime] =
    useState<Record<string, TableRuntimeQuery>>({});
  const [collapsedGroups, setCollapsedGroups] =
    useState<ReadonlySet<string>>(new Set());
  const [feedState, setFeedState] = useState<FeedState>(SAMPLE_STATE);
  const [loadingMore, setLoadingMore] = useState(false);
  const [retryNonce, setRetryNonce] = useState(0);
  const scrollRef = useRef<HTMLDivElement>(null);
  const tableWrapRef = useRef<HTMLDivElement>(null);
  const rafRef = useRef(0);
  const requestToken = useRef(0);
  const loadingMoreRef = useRef(false);
  const [scroll, setScroll] = useState(
    { top: 0, viewport: 0, tableTop: 0, moreBelow: false });
  const sections = value.views?.pageless?.sections?.length
    ? value.views.pageless.sections
    : derivePagelessSections(value);
  const bandByKey = useMemo(
    () => new Map(value.bands.map((b) => [b.key, b])),
    [value.bands]);

  const hardErrors = validateLocal(value)
    .filter((issue) => issue.severity === "error");
  const canReal = Boolean(feed && value.dataset.sourceKey
    && value.dataset.fields.length > 0 && hardErrors.length === 0);
  const real = feedState.status === "real";
  // Refetch only when the data definition changes, not on every
  // band/element edit: dataset + parameters + footer columns.
  const signature = useMemo(() => JSON.stringify({
    dataset: value.dataset,
    parameters,
    footers: value.bands.flatMap((b) => b.elements
      .filter((e) => e.type === "TABLE")
      .flatMap((e) => (e.table?.columns ?? []).map((c) => [
        c.key, c.footerExpression?.function ?? null,
        c.footerExpression?.args?.[0]?.ref ?? null]))),
    interactive: value.bands.flatMap((b) => b.elements
      .filter((e) => e.type === "TABLE")
      .map((e) => [e.key, e.table?.interactive ?? null])),
  }), [value.dataset, value.bands, parameters]);

  useEffect(() => {
    const timer = window.setTimeout(
      () => setDebouncedQuery(query.trim()), 300);
    return () => window.clearTimeout(timer);
  }, [query]);

  useEffect(() => {
    const timer = window.setTimeout(
      () => setDebouncedTableRuntime(tableRuntime), 300);
    return () => window.clearTimeout(timer);
  }, [tableRuntime]);

  // Effective per-table queries sent to the feed: authored sort
  // is the initial sort, the viewer's filter/sort for that one
  // table overrides it; tables without either stay on the
  // report-level feed.
  const tableQueries = useMemo(() => {
    const out: Record<string, {
      search?: string;
      sort?: { field: string; direction: "ASC" | "DESC" };
    }> = {};
    for (const band of value.bands) {
      for (const element of band.elements) {
        if (element.type !== "TABLE") continue;
        const effective = effectiveTableQuery(
          element.table?.interactive,
          debouncedTableRuntime[element.key]);
        if (effective.search || effective.sort) {
          out[element.key] = {
            ...(effective.search
              ? { search: effective.search } : {}),
            ...(effective.sort ? { sort: effective.sort } : {}),
          };
        }
      }
    }
    return out;
    // value identity changes per edit; signature gates refetch.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [signature, debouncedTableRuntime]);
  const tableQueriesJson = JSON.stringify(tableQueries);

  useEffect(() => {
    if (!canReal || !feed) {
      // QAD-D1 one path: hard design errors block save/export
      // (PDF and XLSX alike) and Pageless shows labelled sample
      // rows with the first error as the reason, never real
      // rows behind an invalid definition.
      setFeedState(hardErrors.length > 0
        ? { ...SAMPLE_STATE, notice: { text: hardErrors[0].message } }
        : SAMPLE_STATE);
      return;
    }
    const token = ++requestToken.current;
    setFeedState((prev) => ({ ...prev, status: "loading",
      notice: null }));
    feed(value, parameters, {
      cursor: null, pageSize: PAGE_SIZE, search: debouncedQuery,
      sort, includeTotals: true, tableQueries,
    }).then((page) => {
      if (requestToken.current !== token) return;
      setFeedState({
        status: "real", rows: page.rows, total: page.totalCount,
        nextCursor: page.nextCursor, totals: page.totals,
        totalsTruncated: page.totalsTruncated,
        masked: new Set(page.maskedFields), notice: null,
        tableRows: page.tableRows ?? {},
      });
    }).catch((error: unknown) => {
      if (requestToken.current !== token) return;
      const status = (error as { status?: number })?.status;
      const message = error instanceof Error ? error.message : "";
      setFeedState({ ...SAMPLE_STATE, notice: status === 403
        ? { key: "pagelessNoExportPermission" }
        : message ? { text: message }
          : { key: "pagelessNoRealData" } });
    });
    // value identity changes on every edit; signature gates refetch.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [canReal, feed, signature, debouncedQuery, sort, retryNonce,
    tableQueriesJson,
    hardErrors.length, hardErrors[0]?.message]);

  const sampleRows = useMemo(
    () => filterSampleRows(rowCount, query, value.dataset.fields,
      (f, row) => sampleValue(f, row, value.locale)),
    [rowCount, query, value.dataset.fields]);
  const totalRows = real ? feedState.total : sampleRows.length;
  const win = computePagelessWindow(
    totalRows, scroll.top, scroll.viewport, scroll.tableTop);

  // Cursor feed is sequential: fetch the next page as the window
  // approaches the loaded prefix, when the real scroll bottom is
  // near (grouped rendering has no total spacer, so the window
  // estimate alone stranded 300-row reports at 200 — QA28-E-4),
  // or from the explicit Load-more button. A jump to the end of a
  // huge set loads pages in order (placeholder rows meanwhile).
  const loadMore = () => {
    if (!real || !feed || !feedState.nextCursor
      || loadingMoreRef.current) {
      return;
    }
    const token = requestToken.current;
    const cursor = feedState.nextCursor;
    loadingMoreRef.current = true;
    setLoadingMore(true);
    feed(value, parameters, {
      cursor, pageSize: PAGE_SIZE,
      search: debouncedQuery, sort, includeTotals: false,
      tableQueries,
    }).then((page) => {
      if (requestToken.current !== token) return;
      // Idempotent append: a duplicate in-flight page for the
      // same cursor must not shift every later row by a page.
      setFeedState((prev) => prev.status !== "real"
        || prev.nextCursor !== cursor ? prev : {
        ...prev,
        rows: appendPagelessRows(prev.rows, prev.nextCursor,
          cursor, page.rows),
        total: page.totalCount,
        nextCursor: page.nextCursor,
        notice: null,
      });
    }).catch(() => {
      if (requestToken.current !== token) return;
      // Keep the cursor: a transient failure must not strand the
      // viewer on placeholder rows with no way to resume.
      setFeedState((prev) => ({ ...prev,
        notice: { key: "pagelessLoadMoreFailed" } }));
    }).finally(() => {
      loadingMoreRef.current = false;
      setLoadingMore(false);
    });
  };

  useEffect(() => {
    // Measure the bottom fresh from the DOM after render: after an
    // append the distance grows again, so one scroll to the bottom
    // loads one page instead of chaining the whole set.
    const sc = scrollRef.current;
    const distanceToBottomPx = sc
      ? sc.scrollHeight - sc.scrollTop - sc.clientHeight
      : null;
    if (!shouldLoadMorePageless({
      hasNext: real && !!feed && !!feedState.nextCursor,
      loading: loadingMoreRef.current,
      loaded: feedState.rows.length,
      windowEnd: win.end,
      distanceToBottomPx,
    })) {
      return;
    }
    loadMore();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [real, feed, win.end, feedState.rows.length,
    feedState.nextCursor, debouncedQuery, sort, signature,
    scroll.top, scroll.viewport]);

  const measure = () => {
    const sc = scrollRef.current;
    if (!sc) return;
    const wrap = tableWrapRef.current;
    const tableTop = wrap
      ? wrap.getBoundingClientRect().top
        - sc.getBoundingClientRect().top + sc.scrollTop
      : 0;
    const moreBelow = sc.scrollTop + sc.clientHeight
      < sc.scrollHeight - 4;
    setScroll((prev) => (
      prev.top === sc.scrollTop && prev.viewport === sc.clientHeight
        && Math.abs(prev.tableTop - tableTop) < 1
        && prev.moreBelow === moreBelow
        ? prev
        : { top: sc.scrollTop, viewport: sc.clientHeight, tableTop,
            moreBelow }));
  };

  // A new row set starts at the top; measuring after paint also picks
  // up the table offset once sections above it have laid out.
  useEffect(() => {
    const sc = scrollRef.current;
    if (sc) sc.scrollTop = 0;
    const raf = requestAnimationFrame(measure);
    return () => cancelAnimationFrame(raf);
  }, [rowCount, query, sort, signature]);

  useEffect(() => {
    const onResize = () => measure();
    window.addEventListener("resize", onResize);
    return () => {
      window.removeEventListener("resize", onResize);
      cancelAnimationFrame(rafRef.current);
    };
  }, []);

  const onScroll = () => {
    cancelAnimationFrame(rafRef.current);
    rafRef.current = requestAnimationFrame(measure);
  };

  const sv = (field: DatasetField | undefined, row = 0) =>
    field ? sampleValue(field, row, value.locale) : "—";
  const fieldOf = (key?: string) =>
    allDatasetFields(value).find((f) => f.key === key);
  const isMaskedField = (key?: string) => !!key
    && (fieldOf(key)?.sensitive === true || feedState.masked.has(key));
  const groups = value.groups ?? [];
  // Grouping by a masked value leaks group count/sizes through
  // headers, rowspans and subtotals: render flat instead.
  const maskedGroup = groups.some((g) => isMaskedField(g.field));
  const detailTableEl = value.bands.find((b) => b.type === "DETAIL")
    ?.elements.find((e) => e.type === "TABLE");
  const mergeFieldRefs = new Set(groups
    .filter((g) => displayModeOf(g) === "MERGE_ROWS")
    .flatMap((g) => g.mergeColumnKeys ?? [])
    .map((key) => detailTableEl?.table?.columns
      .find((c) => c.key === key)?.expression.ref)
    .filter((ref): ref is string => !!ref && !isMaskedField(ref)));
  /** Sample rows repeat each group value for its segment length
   * (innermost 3 rows, each outer level twice that) so nested
   * master headers, rowspans and continuations are all visible
   * in sample; other fields keep varying per row. */
  const samplePeriod = (level: number) =>
    3 * 2 ** Math.max(0, groups.length - 1 - level);
  const sampleRowFor = (field: DatasetField | undefined,
    rowIndex: number) => {
    if (!groups.length || maskedGroup || !field) return rowIndex;
    const level = groups.findIndex((g) => g.field === field.key);
    if (level >= 0) {
      return Math.floor(rowIndex / samplePeriod(level));
    }
    return mergeFieldRefs.has(field.key)
      ? Math.floor(rowIndex / 3) : rowIndex;
  };
  /** Cell text: real feed value (masked -> bullets) or sample. */
  const cellText = (field: DatasetField | undefined,
    rowIndex: number, format?: string) => {
    if (!real) return sanitizeDisplayText(
      sv(field, sampleRowFor(field, rowIndex)));
    if (!field) return "—";
    if (feedState.masked.has(field.key) || field.sensitive) {
      return "•••";
    }
    return sanitizeDisplayText(formatCellValue(format, field,
      feedState.rows[rowIndex]?.[field.key], value.timezone));
  };

  // T2: header click sorts only this table (inside its groups
  // when grouped: server mergeGroupSort for real rows, client
  // sortIndicesWithinGroups for sample rows).
  const toggleTableSort = (element: ReportElement,
      fieldKey: string) => {
    setTableRuntime((prev) => {
      const current = effectiveTableQuery(
        element.table?.interactive, prev[element.key]).sort;
      const authored = !(prev[element.key]
        && "sort" in prev[element.key]);
      return { ...prev, [element.key]: {
        ...prev[element.key],
        sort: nextTableSort(current, fieldKey, authored),
      } };
    });
  };

  // Rows shown to non-table elements: the real feed prefix or the
  // labelled sample set. Aggregates never invent values; when the
  // real set is only partly loaded the caption says so.
  const elementRows: Record<string, unknown>[] = real
    ? feedState.rows
    : sampleRows.map((row) => Object.fromEntries(
      value.dataset.fields.map((f) => [f.key, f.sensitive ? null
        : f.type === "BOOLEAN" ? row % 2 === 0
        : f.type === "NUMBER" || f.type === "MONEY"
          ? Number(sampleValue(f, row).replace(/\./g, "")
            .replace(",", "."))
          : sampleValue(f, row)])));
  const partialNote = real && feedState.rows.length < feedState.total
    ? t('reportPanels.pagelessPartialNote',
        [feedState.rows.length.toLocaleString(intlLocale())]) : null;
  const numericOf = (v: unknown): number | null => {
    const parsed = parseNumericValue(v,
      { canonical: real, locale: value.locale });
    return parsed === null ? null : Number(parsed);
  };
  const labelOf = (v: unknown): string =>
    v == null || v === "" ? "—" : String(v);
  const fmtNum = (v: number | null): string => v == null ? "—"
    : new Intl.NumberFormat("vi-VN", { maximumFractionDigits: 2 })
      .format(v);
  /** S10 printWhen parity: PDF hides band/element/table when
   *  printWhen is false; Pageless ignored it (QA1 P0-3/C2).
   *  Field reads bind to the given row (first row for free
   *  bands, matching the compiler), parameters and variable
   *  totals resolve, a masked field fails closed (visibility
   *  must not become a masking oracle), and an unevaluable
   *  expression stays visible rather than silently dropping
   *  content the PDF might print. */
  const printWhenVisible = (
    expr: Expression | undefined, rowIndex = 0,
  ): boolean => {
    if (!expr) return true;
    const refs: string[] = [];
    const collect = (e: Expression | undefined) => {
      if (!e) return;
      if (e.kind === "FIELD" && e.ref) refs.push(e.ref);
      (e.args ?? []).forEach(collect);
    };
    collect(expr);
    if (refs.some((ref) => isMaskedField(ref))) return false;
    const row = elementRows[rowIndex] ?? elementRows[0] ?? {};
    const withVars: Record<string, unknown> = { ...row };
    for (const variable of value.variables ?? []) {
      const totalKey = variable.expression?.ref;
      if (totalKey && feedState.totals[totalKey] != null) {
        withVars[`__var_${variable.key}`] =
          feedState.totals[totalKey];
      }
    }
    const params = {
      ...Object.fromEntries((value.parameters ?? [])
        .map((param) => [param.key, param.defaultValue])),
      ...parameters,
    };
    const rewrite = (e: Expression): Expression => {
      if (e.kind === "FUNCTION" && e.function === "COUNTIF") {
        // Dataset scope: count over every loaded row, matching
        // the server precompute over authorised rows. A masked
        // field inside already failed closed above.
        const condition = e.args?.[0];
        const count = condition
          ? elementRows.filter((r) =>
              evalRowValue(rewrite(condition),
                { ...withVars, ...r }, params) === true).length
          : 0;
        return { kind: "LITERAL", value: count };
      }
      return e.kind === "VARIABLE" && e.ref
        ? { kind: "FIELD", ref: `__var_${e.ref}` }
        : { ...e, args: e.args?.map(rewrite) };
    };
    const result = evalRowValue(rewrite(expr), withVars, params);
    return result === undefined ? true : Boolean(result);
  };
  const exprRaw = (element: ReportElement, row = 0): unknown => {
    const evalExpr = (
      expr: ReportElement["expression"],
    ): unknown => {
      if (!expr) return undefined;
      if (expr.kind === "FIELD" && expr.ref) {
        if (isMaskedField(expr.ref)) return undefined;
        return real ? feedState.rows[row]?.[expr.ref]
          : elementRows[row]?.[expr.ref];
      }
      if (expr.kind === "LITERAL") return expr.value;
      if (expr.kind === "PARAMETER" && expr.ref) {
        // Authored default is the static logo/code value when the
        // caller bound no runtime parameter (designer canvas
        // already previewed it; Pageless showed a placeholder).
        return parameters[expr.ref] ?? (value.parameters ?? [])
          .find((p) => p.key === expr.ref)?.defaultValue;
      }
      if (expr.kind === "BINARY") {
        const a = Number(evalExpr(expr.args?.[0]));
        const b = Number(evalExpr(expr.args?.[1]));
        if (!Number.isFinite(a) || !Number.isFinite(b)) return undefined;
        switch (expr.operator) {
          case "ADD": return a + b;
          case "SUBTRACT": return a - b;
          case "MULTIPLY": return a * b;
          case "DIVIDE": return b === 0 ? undefined : a / b;
          default: return undefined;
        }
      }
      if (expr.kind === "FUNCTION") {
        // Text/date helpers print in PDF (CONCAT "Ngay: " +
        // FORMAT_DATE, paired C1); Pageless must evaluate the
        // same allowlist instead of showing a dash. A masked
        // field anywhere inside taints the whole value.
        const maskedInside = (e: typeof expr): boolean =>
          !!e && ((e.kind === "FIELD" && isMaskedField(e.ref))
            || (e.args ?? []).some(maskedInside));
        if (maskedInside(expr)) return "•••";
        const args = (expr.args ?? []).map(evalExpr);
        const inner = args[0];
        switch (expr.function) {
          case "ROUND": case "ABS": {
            const n = Number(inner);
            if (!Number.isFinite(n)) return undefined;
            return expr.function === "ROUND"
              ? Math.round(n) : Math.abs(n);
          }
          case "CONCAT":
            return args.map((v) => v == null ? "" : String(v))
              .join("");
          case "COALESCE":
            return args.find((v) => v != null && v !== "");
          case "FORMAT_DATE": {
            if (inner == null || inner === "") return undefined;
            const parts = reportDateParts(inner, value.timezone);
            if (!parts) return String(inner);
            return intlLocale(locale).startsWith("en")
              ? `${parts.mo}/${parts.d}/${parts.y}`
              : `${parts.d}/${parts.mo}/${parts.y}`;
          }
          case "FORMAT_NUMBER": {
            const n = Number(inner);
            return Number.isFinite(n)
              ? new Intl.NumberFormat(intlLocale(locale),
                  { maximumFractionDigits: 0 }).format(n)
              : undefined;
          }
          case "AMOUNT_WORDS_VI": {
            const n = Number(inner);
            return Number.isFinite(n) ? amountWordsVi(n) : undefined;
          }
          case "UPPER":
            return inner == null ? undefined
              : String(inner).toUpperCase();
          case "LOWER":
            return inner == null ? undefined
              : String(inner).toLowerCase();
          case "TRIM":
            return inner == null ? undefined
              : String(inner).trim();
          case "LENGTH":
            return inner == null ? undefined
              : String(inner).length;
          case "IS_NULL":
            return inner == null;
          case "FLOOR": case "CEIL": {
            const n = Number(inner);
            if (!Number.isFinite(n)) return undefined;
            return expr.function === "FLOOR"
              ? Math.floor(n) : Math.ceil(n);
          }
          case "MOD": {
            const a = Number(args[0]); const b = Number(args[1]);
            return Number.isFinite(a) && b !== 0
              ? a % b : undefined;
          }
          case "YEAR": case "MONTH": case "DAY": {
            const m = String(inner ?? "").match(
              /^(\d{4})-(\d{2})-(\d{2})/);
            if (!m) return undefined;
            return Number(m[expr.function === "YEAR" ? 1
              : expr.function === "MONTH" ? 2 : 3]);
          }
          default:
            return undefined;
        }
      }
      if (expr.kind === "CONDITIONAL") {
        return evalExpr(expr.args?.[0])
          ? evalExpr(expr.args?.[1]) : evalExpr(expr.args?.[2]);
      }
      return undefined;
    };
    return evalExpr(element.expression);
  };
  const richNodes = (text: string | undefined) =>
    parseRichText(text).map((seg, i) => seg.br
      ? <br key={i} />
      : (
        <span key={i} style={{
          fontWeight: seg.bold ? 700 : undefined,
          fontStyle: seg.italic ? "italic" : undefined,
          textDecoration: seg.underline ? "underline" : undefined,
        }}>{seg.text}</span>
      ));
  const fmtDecimal = (v: string | null): string => v == null
    ? "—" : formatDecimalPattern(v, "#,##0.##") ?? v;
  const pivotTable = (
    rowKey: string, colKey: string, measureKey: string,
    kind: AggregateKind, showTotals: boolean,
    rowOrder?: string[], colOrder?: string[],
  ) => {
    if (elementRows.length === 0) {
      return <div className="rd-pl-muted">{t('reportPanels.pagelessNoData')}</div>;
    }
    // S8 domain-ordered axes + S10 exact decimal cells.
    const pivot = pivotRowsDecimal(elementRows, rowKey, colKey,
      measureKey, kind,
      (v) => parseNumericValue(v,
        { canonical: real, locale: value.locale }),
      labelOf, rowOrder, colOrder);
    return (
      <div className="rd-pl-pivot-wrap">
        <table className="rd-pl-table rd-pl-pivot">
          <thead><tr>
            <th>{fieldOf(rowKey)?.label ?? ""}</th>
            {pivot.cols.map((c) => <th key={c} className="num">{c}</th>)}
            {showTotals && <th className="num">{t('reportPanels.pagelessTotal')}</th>}
          </tr></thead>
          <tbody>
            {pivot.rows.map((r) => (
              <tr key={r}><td>{r}</td>
                {pivot.cols.map((c) => (
                  <td key={c} className="num">
                    {fmtDecimal(pivot.cell(r, c))}</td>
                ))}
                {showTotals && (
                  <td className="num"><strong>
                    {fmtDecimal(pivot.rowTotal(r))}</strong></td>
                )}
              </tr>
            ))}
          </tbody>
          {showTotals && (
            <tfoot><tr><td>{t('reportPanels.pagelessTotal')}</td>
              {pivot.cols.map((c) => (
                <td key={c} className="num">{fmtDecimal(pivot.colTotal(c))}</td>
              ))}
              <td className="num">{fmtDecimal(pivot.grand)}</td>
            </tr></tfoot>
          )}
        </table>
        {partialNote && <div className="rd-pl-muted">{partialNote}</div>}
      </div>
    );
  };

  const renderElement = (element: ReportElement, row = 0) => {
    const node = renderElementInner(element, row);
    const transform = rotationCss(element);
    if (!node || !transform) return node;
    return (
      <div style={{ transform, transformOrigin: "center" }}>
        {node}
      </div>
    );
  };

  const renderElementInner = (
    element: ReportElement, row = 0,
  ) => {
    if (!printWhenVisible(element.printWhen, row)) return null;
    switch (element.type) {
      case "TEXT": {
        const st = elementStyle(value, element);
        return (
          <div className="rd-pl-text" style={{
            fontWeight: st?.bold ? 700 : undefined,
            fontStyle: st?.italic ? "italic" : undefined,
            color: st?.color, background: st?.backgroundColor,
            fontSize: st?.fontSizePt ? `${st.fontSizePt}pt` : undefined,
            textAlign: st?.align?.toLowerCase() as
              "left" | "center" | "right" | undefined,
          }}>
            {real
              ? fillPlaceholders(element.text ?? "",
                Object.fromEntries(Object.entries(
                  feedState.rows[0] ?? {}).map(([k, v]) =>
                  [k, isMaskedField(k) ? "•••" : v])))
              : element.text ?? ""}
          </div>
        );
      }
      case "RICH_TEXT":
        return <div className="rd-pl-rich">{richNodes(element.text)}</div>;
      case "SIGNATURE":
        return (
          <div className="rd-pl-signature">
            <span>{element.text ?? t('reportPanels.pagelessSigner')}</span>
            <span className="rd-pl-signature-line" />
            <strong>{element.expression?.kind === "FIELD"
              && isMaskedField(element.expression.ref) ? "•••"
              : labelOf(exprRaw(element, row)) === "—"
              ? "" : labelOf(exprRaw(element, row))}</strong>
          </div>
        );
      case "HYPERLINK": {
        const href = pagelessHyperlinkHref(
          element.hyperlink?.url, element.hyperlink?.anchor);
        return href
          ? <a className="rd-pl-link" href={href}
              {...(href.startsWith("#") ? {}
                : { target: "_blank", rel: "noreferrer" })}>
              {element.text ?? href}</a>
          : <div className="rd-pl-text">{element.text ?? ""}</div>;
      }
      case "FIELD": {
        if (element.expression?.kind === "VARIABLE") {
          const variable = (value.variables ?? [])
            .find((v) => v.key === element.expression?.ref);
          const totalKey = variable?.expression?.ref;
          return (
            <div className="rd-pl-field">
              <span>{(totalKey ? fieldOf(totalKey)?.label : undefined) ?? t('reportPanels.pagelessTotal')}</span>
              <strong>
                {real && totalKey && !isMaskedField(totalKey)
                  && feedState.totals[totalKey] != null
                  ? formatPagelessTotal(feedState.totals[totalKey])
                  : "—"}
              </strong>
            </div>
          );
        }
        const field = fieldOf(element.expression?.ref);
        const raw = exprRaw(element, row);
        const param = element.expression?.kind === "PARAMETER"
          ? (value.parameters ?? []).find(
              (p) => p.key === element.expression?.ref)
          : undefined;
        const paramText = raw == null ? "—"
          : param?.type === "DATE"
              && /^\d{4}-\d{2}-\d{2}$/.test(String(raw))
            ? new Intl.DateTimeFormat(intlLocale(locale), {
                day: "2-digit", month: "2-digit", year: "numeric",
                timeZone: "UTC",
              }).format(new Date(String(raw) + "T00:00:00Z"))
            : String(raw);
        // A computed value (CONCAT "Ngay: " + FORMAT_DATE) is
        // self-labelled like in PDF; a generic "Calculated"
        // label beside it is noise. Plain field/parameter
        // elements keep their label.
        const showLabel = element.expression?.kind === "FIELD"
          || element.expression?.kind === "PARAMETER";
        return (
          <div className="rd-pl-field">
            {showLabel && <span>{param?.label ?? field?.label
              ?? t('reportPanels.pagelessCalculated')}</span>}
            <strong>{element.expression?.kind === "FIELD"
              ? cellText(field, row, element.format)
              : param ? paramText
              : raw == null ? "—"
              : typeof raw === "number"
                ? new Intl.NumberFormat(intlLocale(locale), {
                    maximumFractionDigits: 2 }).format(raw)
                : String(raw)}</strong>
          </div>
        );
      }
      case "LINE":
        return element.direction === "VERTICAL"
          ? <div className="rd-pl-line-v" aria-hidden />
          : <hr className="rd-pl-line" />;
      case "SHAPE":
        return <div aria-hidden className={
          "rd-pl-shape shape-"
          + (element.shapeKind ?? "RECTANGLE").toLowerCase()} />;
      case "PAGE_NUMBER":
        return <div className="rd-pl-muted">{t('reportPanels.pagelessNoPagination')}</div>;
      case "CHART": {
        const catKey = element.chart?.categoryExpression?.ref ?? "";
        const valKey = element.chart?.valueExpression?.ref ?? "";
        const chartRefs = [catKey, valKey,
          element.chart?.seriesExpression?.ref ?? "",
          element.chart?.startExpression?.ref ?? "",
          element.chart?.endExpression?.ref ?? "",
          element.chart?.progressExpression?.ref ?? ""];
        if (chartRefs.some((k) => k && isMaskedField(k))) {
          return <div className="rd-pl-muted">
            {t('reportPanels.pagelessMasked')}</div>;
        }
        if (element.chart?.chartType === "GANTT") {
          const startKey = element.chart?.startExpression?.ref ?? "";
          const endKey = element.chart?.endExpression?.ref ?? "";
          const progKey = element.chart?.progressExpression?.ref ?? "";
          const parseDate = (v: unknown): number | null => {
            if (v == null || v === "") return null;
            const ms = v instanceof Date ? v.getTime()
              : Date.parse(String(v).slice(0, 10) + "T00:00:00Z");
            return Number.isFinite(ms) ? ms : null;
          };
          const fmtDate = (ms: number) => new Intl.DateTimeFormat(
            intlLocale(locale),
            { day: "2-digit", month: "2-digit", year: "numeric",
              timeZone: "UTC" }).format(new Date(ms));
          const tasks = elementRows.slice(0, 500).map((r) => ({
            task: labelOf(r[catKey]),
            start: parseDate(r[startKey]),
            end: parseDate(r[endKey]),
            progress: progKey ? numericOf(r[progKey]) : null,
          })).filter((tk) => tk.task && tk.start != null
            && tk.end != null && tk.end >= tk.start);
          if (tasks.length === 0) {
            return <div className="rd-pl-muted">{t('reportPanels.pagelessNoChartData')}</div>;
          }
          const minMs = Math.min(...tasks.map((tk) => tk.start ?? 0));
          const maxMs = Math.max(...tasks.map((tk) => tk.end ?? 0));
          const span = Math.max(1, maxMs - minMs);
          return (
            <figure className="rd-pl-chart-fig">
              {element.chart?.title
                && <figcaption>{element.chart.title}</figcaption>}
              <div className="rd-pl-gantt" role="img"
                aria-label={element.chart?.title ?? t('reportPanels.pagelessChart')}
                data-chart-type="GANTT">
                {tasks.map((tk, i) => {
                  const left = ((tk.start ?? minMs) - minMs) / span * 100;
                  const width = Math.max(1,
                    ((tk.end ?? minMs) - (tk.start ?? minMs)) / span * 100);
                  const pct = tk.progress == null ? null
                    : Math.round(Math.max(0, Math.min(1, tk.progress)) * 100);
                  return (
                    <div key={i} className="rd-pl-gantt-row"
                      title={`${tk.task}: ${fmtDate(tk.start ?? minMs)} – ${fmtDate(tk.end ?? minMs)}${pct == null ? "" : ` (${pct}%)`}`}>
                      <small title={tk.task}>{tk.task}</small>
                      <span className="rd-pl-gantt-track">
                        <i style={{ left: left + "%", width: width + "%" }}>
                          {pct != null && (
                            <b style={{ width: pct + "%" }} />)}
                        </i>
                      </span>
                      <span className="rd-pl-gantt-dates">
                        {fmtDate(tk.start ?? minMs)} – {fmtDate(tk.end ?? minMs)}
                        {pct != null ? ` · ${pct}%` : ""}
                      </span>
                    </div>
                  );
                })}
              </div>
            </figure>
          );
        }
        const data = categoryTotals(elementRows, catKey, valKey,
          numericOf, labelOf);
        if (data.length === 0) {
          return <div className="rd-pl-muted">{t('reportPanels.pagelessNoChartData')}</div>;
        }
        const type = element.chart?.chartType ?? "COLUMN";
        // F C4: authored value axis wins over auto scale
        // (Pageless showed 455 where PDF axis max was 250).
        const autoScale = signedScale(data.map((d) => d.value));
        const axisMin = element.chart?.valueAxisMin ?? autoScale.min;
        const axisMax = element.chart?.valueAxisMax ?? autoScale.max;
        const scale = { min: axisMin, max: axisMax,
          range: (axisMax - axisMin) || 1,
          zeroFrac: (0 - axisMin) / ((axisMax - axisMin) || 1) };
        const colors = chartColors(element.chart?.seriesColors);
        // Value axis always labelled, zero included, negative
        // floor shown: a P&L chart without a Y scale cannot be
        // read against the table below it.
        const fmtAxis = (v: number) => new Intl.NumberFormat(
          intlLocale(locale),
          { notation: "compact", maximumFractionDigits: 1 })
          .format(v);
        const axisStep = element.chart?.valueAxisStep;
        const axisTicks = axisStep && axisStep > 0
          ? Array.from({ length: Math.floor(
              (scale.max - scale.min) / axisStep) + 1 },
            (_, i) => scale.max - i * axisStep)
          : [...new Set([
            scale.max,
            scale.min < 0 ? 0 : scale.max / 2,
            scale.min,
          ])].sort((a, b) => b - a);
        const yAxis = (
          <div className="rd-pl-yaxis" aria-hidden>
            {axisTicks.map((tick) => (
              <span key={tick} title={fmtNum(tick)}>
                {fmtAxis(tick)}</span>
            ))}
          </div>
        );
        const pieNegative = data.some((d) => d.value < 0);
        return (
          <figure className="rd-pl-chart-fig">
            {element.chart?.title
              && <figcaption>{element.chart.title}</figcaption>}
            {element.chart?.valueAxisTitle
              && <div className="rd-pl-axis-title">
                {element.chart.valueAxisTitle}</div>}
            {(type === "STACKED_BAR" || type === "STACKED_LINE"
              || type === "STACKED_AREA" || type === "TIME_SERIES"
              || type === "SCATTER") ? (() => {
              const seriesKey = element.chart?.seriesExpression?.ref ?? "";
              if (type === "SCATTER") {
                const pts = elementRows.map((r) => ({
                  x: numericOf(r[catKey]), y: numericOf(r[valKey]),
                  s: seriesKey ? labelOf(r[seriesKey]) : "",
                })).filter((pt) => pt.x != null && pt.y != null)
                  .slice(0, 500);
                const xs = signedScale(pts.map((pt) => pt.x ?? 0));
                const ys = signedScale(pts.map((pt) => pt.y ?? 0));
                const names = [...new Set(pts.map((pt) => pt.s))];
                return (<>
                  <svg className="rd-pl-linechart" viewBox="0 0 100 40"
                    role="img" aria-label={element.chart?.title
                      ?? t('reportPanels.pagelessChart')}>
                    {pts.map((pt, i) => (
                      <circle key={i} r="1.1"
                        cx={2 + (((pt.x ?? 0) - xs.min) / xs.range) * 96}
                        cy={38 - (((pt.y ?? 0) - ys.min) / ys.range) * 36}
                        fill={colors[Math.max(0,
                          names.indexOf(pt.s)) % colors.length]} />
                    ))}
                  </svg>
                  <ul className="rd-pl-legend">
                    {names.map((name) => (
                      <li key={name}>{name}: {pts.filter(
                        (pt) => pt.s === name).length}</li>
                    ))}
                  </ul>
                </>);
              }
              const grid = seriesTotals(elementRows, catKey,
                seriesKey, valKey, numericOf, labelOf);
              const categories = type === "TIME_SERIES"
                ? [...grid.categories].sort() : grid.categories;
              const totals = categories.map((category) =>
                grid.series.reduce((sum, name) => sum
                  + (grid.cells.get(category + "\u0001" + name) ?? 0), 0));
              const maxTotal = Math.max(1, ...totals.map(Math.abs));
              return (<>
                <div className="rd-pl-bars" role="img"
                  aria-label={element.chart?.title
                    ?? t('reportPanels.pagelessChart')}>
                  {categories.map((category, ci) => (
                    <span key={category} className="rd-pl-bar"
                      title={category + ": " + fmtNum(totals[ci])}
                      style={{ display: "flex",
                        flexDirection: "column-reverse" }}>
                      {grid.series.map((name, si) => {
                        const v = grid.cells.get(
                          category + "\u0001" + name) ?? 0;
                        return (
                          <i key={name} title={name + ": " + fmtNum(v)}
                            style={{
                              position: "static", width: "70%",
                              height: "calc((100% - 36px) * "
                                + (Math.abs(v) / maxTotal) + ")",
                              background: colors[
                                si % colors.length] }} />
                        );
                      })}
                      <small title={category}>{category}</small>
                    </span>
                  ))}
                </div>
                <ul className="rd-pl-legend">
                  {grid.series.map((name) => (
                    <li key={name}>{name}: {fmtNum(categories.reduce(
                      (sum, category) => sum + (grid.cells.get(
                        category + "\u0001" + name) ?? 0), 0))}</li>
                  ))}
                </ul>
              </>);
            })() : (type === "PIE" || type === "DOUGHNUT" || type === "PIE_3D") ? (
              <div className="rd-pl-pie-wrap">
                {pieNegative ? (
                  <div className="rd-pl-muted">
                    {t('reportPanels.pagelessPieNegative')}</div>
                ) : (
                  <div className={"rd-pl-pie"
                    + (type === "DOUGHNUT" ? " donut" : "")
                    + (type === "PIE_3D" ? " pie3d" : "")}
                    data-chart-type={type}
                    role="img" aria-label={element.chart?.title ?? t('reportPanels.pagelessChart')}
                    style={{ background: pieGradient(data, colors) }} />
                )}
                <ul className="rd-pl-legend">
                  {data.map((d) => (
                    <li key={d.label}>{d.label}: {fmtNum(d.value)}</li>
                  ))}
                </ul>
              </div>
            ) : (type === "LINE" || type === "AREA") ? (
              <div className="rd-pl-chart-body">
                {yAxis}
              <svg className="rd-pl-linechart" viewBox="0 0 100 40"
                preserveAspectRatio="none" role="img"
                aria-label={element.chart?.title ?? t('reportPanels.pagelessChart')}>
                <polyline fill={type === "AREA"
                    ? "var(--ds-primary-tint)" : "none"}
                  stroke={colors[0]} strokeWidth="1.5"
                  points={data.map((d, i) => {
                    const x = data.length === 1 ? 50
                      : (i / (data.length - 1)) * 100;
                    const y = 38 - ((d.value - scale.min)
                      / scale.range) * 34;
                    return x + "," + y;
                  }).join(" ")} />
                <line x1="0" x2="100"
                  y1={38 - scale.zeroFrac * 34}
                  y2={38 - scale.zeroFrac * 34}
                  stroke="var(--ds-border-mid)" strokeWidth="0.5" />
              </svg>
              </div>
            ) : (type === "BAR" || type === "BAR_3D") ? (
              <div>
              <div className={"rd-pl-bars horizontal"
                + (type === "BAR_3D" ? " bars3d" : "")} role="img"
                data-chart-type={type}
                aria-label={element.chart?.title ?? t('reportPanels.pagelessChart')}>
                {data.map((d) => {
                  const frac = Math.abs(d.value) / scale.range;
                  const startFrac = d.value >= 0
                    ? scale.zeroFrac : scale.zeroFrac - frac;
                  return (
                  <span key={d.label} className="rd-pl-bar"
                    title={d.label + ": " + fmtNum(d.value)}>
                    <small title={d.label}>{d.label}</small>
                    <i className={d.value < 0 ? "negative" : undefined}
                      style={{ width: frac * 100 + "%",
                        marginLeft: startFrac * 100 + "%",
                        background: d.value < 0
                          ? undefined : colors[0] }} />
                  </span>
                  );
                })}
              </div>
              <div className="rd-pl-xaxis" aria-hidden>
                {[...axisTicks].reverse().map((tick) => (
                  <span key={tick} title={fmtNum(tick)}>
                    {fmtAxis(tick)}</span>
                ))}
              </div>
              </div>
            ) : (
              <div className="rd-pl-chart-body">
                {yAxis}
              <div className={"rd-pl-bars"
                + (type === "COLUMN_3D" ? " bars3d" : "")} role="img"
                data-chart-type={type}
                aria-label={element.chart?.title ?? t('reportPanels.pagelessChart')}>
                {(() => {
                  // F C4: grouped series columns, not category
                  // totals merged across series.
                  const seriesKey = element.chart
                    ?.seriesExpression?.ref ?? "";
                  if (!seriesKey) return data.map((d) => {
                    const frac = Math.abs(d.value) / scale.range;
                    const startFrac = d.value >= 0
                      ? scale.zeroFrac : scale.zeroFrac - frac;
                    return (
                    <span key={d.label} className="rd-pl-bar"
                      title={d.label + ": " + fmtNum(d.value)}>
                      <i className={d.value < 0 ? "negative" : undefined}
                        style={{
                          height: "calc((100% - 36px) * " + frac + ")",
                          bottom: "calc(36px + (100% - 36px) * "
                            + startFrac + ")",
                          background: d.value < 0
                            ? undefined : colors[0] }} />
                      <small title={d.label}>{d.label}</small>
                    </span>);
                  });
                  const grid = seriesTotals(elementRows, catKey,
                    seriesKey, valKey, numericOf, labelOf);
                  return grid.categories.map((category) => (
                    <span key={category} className="rd-pl-bar"
                      title={category}
                      style={{ display: "flex", alignItems: "flex-end",
                        justifyContent: "center", gap: 2 }}>
                      {grid.series.map((name, si) => {
                        const v = grid.cells.get(
                          category + "\u0001" + name) ?? 0;
                        return <i key={name}
                          title={name + ": " + fmtNum(v)}
                          style={{ position: "static", width: "32%",
                            height: "calc((100% - 36px) * "
                              + (Math.abs(v) / scale.range) + ")",
                            background: colors[si % colors.length] }} />;
                      })}
                      <small title={category}>{category}</small>
                    </span>));
                })()}
              </div>
              </div>
            )}
            {(type === "COLUMN" || type === "COLUMN_3D")
              && element.chart?.seriesExpression
              && element.chart?.showLegend !== false
              && (() => {
                // F-minor C4: grouped columns printed series
                // colours with no legend in Pageless (stacked/
                // pie already had one). Same series totals.
                const grid = seriesTotals(elementRows, catKey,
                  element.chart.seriesExpression.ref ?? "",
                  valKey, numericOf, labelOf);
                if (grid.series.length === 0) return null;
                return (
                  <ul className="rd-pl-legend"
                    data-legend-position={
                      element.chart?.legendPosition ?? "BOTTOM"}>
                    {grid.series.map((name, si) => (
                      <li key={name}>
                        <span aria-hidden style={{
                          display: "inline-block", width: 10,
                          height: 10, marginRight: 6,
                          background: colors[si % colors.length],
                        }} />
                        {name}: {fmtNum(grid.categories.reduce(
                          (sum, category) => sum
                            + (grid.cells.get(
                              category + "\u0001" + name) ?? 0),
                          0))}
                      </li>
                    ))}
                  </ul>
                );
              })()}
            {partialNote
              && <div className="rd-pl-muted">{partialNote}</div>}
          </figure>
        );
      }
      case "SPARKLINE": {
        if (isMaskedField(element.sparkline?.categoryExpression?.ref)
          || isMaskedField(element.sparkline?.valueExpression?.ref
            ?? element.sparkline?.valueField)) {
          return <div className="rd-pl-muted">
            {t('reportPanels.pagelessMasked')}</div>;
        }
        const data = categoryTotals(elementRows,
          element.sparkline?.categoryExpression?.ref ?? "",
          element.sparkline?.valueExpression?.ref
            ?? element.sparkline?.valueField ?? "",
          numericOf, labelOf);
        if (data.length === 0) {
          return <div className="rd-pl-muted">{t('reportPanels.pagelessNoData')}</div>;
        }
        const scale = signedScale(data.map((d) => d.value));
        return (
          <svg className="rd-pl-spark" viewBox="0 0 100 32"
            preserveAspectRatio="none" role="img" aria-label={t('reportPanels.pagelessTrend')}>
            <polyline fill="none" stroke="var(--ds-primary)"
              strokeWidth="2"
              points={data.map((d, i) => {
                const x = data.length === 1 ? 50
                  : (i / (data.length - 1)) * 100;
                return x + "," + (30 - ((d.value - scale.min)
                  / scale.range) * 26);
              }).join(" ")} />
            <line x1="0" x2="100" y1={30 - scale.zeroFrac * 26}
              y2={30 - scale.zeroFrac * 26}
              stroke="var(--ds-border-mid)" strokeWidth="0.5" />
          </svg>
        );
      }
      case "GAUGE": {
        const min = element.gauge?.min ?? 0;
        const max = element.gauge?.max ?? 100;
        const value = element.expression?.kind === "FIELD"
          && isMaskedField(element.expression.ref)
          ? null : numericOf(exprRaw(element, row));
        const pct = value == null || !(max > min) ? 0
          : Math.max(0, Math.min(100,
            ((value - min) / (max - min)) * 100));
        return (
          <div className="rd-pl-gauge">
            <span>{element.gauge?.label ?? t('reportPanels.pagelessGauge')}</span>
            <span className="rd-pl-gauge-track">
              <i style={{ width: pct + "%" }} /></span>
            <strong>{fmtNum(value)}</strong>
            <small>{fmtNum(min)} – {fmtNum(max)}</small>
          </div>
        );
      }
      case "MATRIX": {
        const m = element.matrix;
        if (!m) return null;
        if (isMaskedField(m.rowField) || isMaskedField(m.colField)
          || isMaskedField(m.valueExpression?.ref)) {
          return <div className="rd-pl-muted">
            {t('reportPanels.pagelessMasked')}</div>;
        }
        return pivotTable(m.rowField, m.colField,
          m.valueExpression?.ref ?? "", m.aggregation, true,
          m.rowOrder, m.colOrder);
      }
      case "CROSSTAB": {
        const c = element.crosstab;
        if (!c) return null;
        if (isMaskedField(c.rowField) || isMaskedField(c.columnField)
          || isMaskedField(c.measureField)) {
          return <div className="rd-pl-muted">
            {t('reportPanels.pagelessMasked')}</div>;
        }
        return pivotTable(c.rowField, c.columnField, c.measureField,
          c.aggregation, c.showTotals !== false,
          c.rowOrder, c.columnOrder);
      }
      case "MAP": {
        const m = element.map;
        if (!m) return null;
        if (isMaskedField(m.regionField) || isMaskedField(m.valueField)
          || isMaskedField(m.labelField)
          || isMaskedField(m.latitudeField)
          || isMaskedField(m.longitudeField)) {
          return <div className="rd-pl-muted">
            {t('reportPanels.pagelessMasked')}</div>;
        }
        if (m.regionField) {
          const data = categoryTotals(elementRows, m.regionField,
            m.valueField ?? "", m.aggregation === "COUNT"
              ? () => 1 : numericOf, labelOf);
          const regionValues = data.map((d) => d.value);
          const minRegion = Math.min(0, ...regionValues);
          const maxRegion = Math.max(0, ...regionValues);
          return (<>
            <div className="rd-pl-map-tiles" role="img"
              aria-label={t('reportPanels.pagelessChart')}
              style={{ display: "flex", flexWrap: "wrap", gap: 6 }}>
              {data.map((d) => (
                <span key={d.label} title={d.label + ": " + fmtNum(d.value)}
                  style={{ padding: "10px 12px", borderRadius: 6,
                    color: "#fff", background: "rgba(14,116,144,"
                      + mapRegionAlpha(d.value, minRegion, maxRegion)
                      + ")" }}>
                  {d.label}<br /><strong>{fmtNum(d.value)}</strong>
                </span>
              ))}
            </div>
            <ul className="rd-pl-map-list">
              {data.map((d) => (
                <li key={d.label}><span>{d.label}</span>
                  <strong>{fmtNum(d.value)}</strong></li>
              ))}
              {data.length === 0 && <li>{t('reportPanels.pagelessNoData')}</li>}
            </ul>
          </>);
        }
        const allPoints = elementRows.map((r) => ({
          lat: numericOf(r[m.latitudeField ?? ""]),
          lng: numericOf(r[m.longitudeField ?? ""]),
          label: m.labelField ? labelOf(r[m.labelField]) : "",
        })).filter((p) => p.lat != null && p.lng != null
          && Math.abs(p.lat) <= 90 && Math.abs(p.lng) <= 180);
        const points = allPoints.slice(0, 50);
        const coord = (v: number | null) => v == null ? "—"
          : new Intl.NumberFormat(intlLocale(locale), {
              minimumFractionDigits: 4,
              maximumFractionDigits: 4 }).format(v);
        const lngScale = signedScale(points.map((p) => p.lng ?? 0));
        const latScale = signedScale(points.map((p) => p.lat ?? 0));
        return (
          <>
            <svg className="rd-pl-linechart" viewBox="0 0 100 40"
              role="img" aria-label={t('reportPanels.pagelessChart')}>
              {points.map((p, i) => (
                <circle key={i} r="1.2"
                  cx={2 + (((p.lng ?? 0) - lngScale.min)
                    / lngScale.range) * 96}
                  cy={38 - (((p.lat ?? 0) - latScale.min)
                    / latScale.range) * 36}
                  fill="var(--ds-primary)" />
              ))}
            </svg>
            <ul className="rd-pl-map-list">
              {points.map((p, i) => (
                <li key={i}><span>{p.label || t('reportPanels.pagelessPoint')}</span>
                  <strong>{coord(p.lat)}, {coord(p.lng)}</strong></li>
              ))}
              {points.length === 0 && <li>{t('reportPanels.pagelessNoCoords')}</li>}
            </ul>
            {allPoints.length > points.length && (
              <div className="rd-pl-muted">
                {t('reportPanels.pagelessMapTruncated',
                  [points.length, allPoints.length])}</div>)}
          </>
        );
      }
      case "TOC": {
        const maxLevel = element.toc?.maxLevel ?? 3;
        const entries = (element.toc?.entries ?? [])
          .filter((entry) => (entry.level ?? 1) <= maxLevel);
        if (entries.length === 0) {
          return <div className="rd-pl-muted">
            {t('reportPanels.pagelessNoData')}</div>;
        }
        return (
          <ol className="rd-pl-toc">
            {entries.map((entry, i) => (
              <li key={i} style={{
                marginLeft: ((entry.level ?? 1) - 1) * 18,
                fontWeight: (entry.level ?? 1) === 1 ? 600 : 400,
              }}>{entry.label}</li>
            ))}
          </ol>
        );
      }
      case "CONTAINER":
        return (
          <div className="rd-pl-container">
            {(element.container?.children
              ?? element.container?.elements ?? [])
              .map((child) => (
                <div key={child.key}>{renderElement(child, row)}</div>
              ))}
          </div>
        );
      case "SUBREPORT":
        return (
          <div className="rd-pl-placeholder">
            {t('reportPanels.pagelessSubreportPrintOnly')}
          </div>
        );
      case "BARCODE":
      case "QR_CODE": {
        // Masked values are never encoded: a barcode of the real
        // value would leak it to any scanner.
        if (element.expression?.kind === "FIELD"
            && isMaskedField(element.expression.ref)) {
          return (
            <div className="rd-pl-code" data-barcode-masked>
              <span>••• {t('reportPanels.pagelessMasked')}</span>
            </div>
          );
        }
        const raw = exprRaw(element, row);
        const showText = element.barcode?.showText
          ?? element.type === "BARCODE";
        return element.type === "QR_CODE" ? (
          <ReportQrCode value={raw} showText={showText}
            label={t('reportPanels.pagelessQrCode')}
            invalidLabel={t('reportPanels.pagelessCodeInvalid')} />
        ) : (
          <ReportBarcode value={raw}
            symbology={element.barcode?.symbology ?? "CODE128"}
            showText={showText}
            label={t('reportPanels.pagelessBarcode')}
            invalidLabel={t('reportPanels.pagelessCodeInvalid')} />
        );
      }
      case "IMAGE": {
        const raw = element.expression?.kind === "FIELD"
          && isMaskedField(element.expression.ref)
          ? undefined : exprRaw(element, row);
        // Inline PNG/JPEG/GIF only (reportMedia gate, mirror of
        // the print renderer): URL images are never fetched.
        return (
          <div className="rd-pl-image-frame" style={{
            width: `${lengthMm(element.width)}mm`,
            height: `${lengthMm(element.height)}mm`,
          }}>
            <ReportImage value={raw}
              sizing={element.image?.sizing}
              alignH={element.image?.alignH}
              alignV={element.image?.alignV}
              altText={element.image?.altText}
              label={t('reportPanels.pagelessImage')}
              fallback={(
                <div className="rd-pl-image">
                  <PictureOutlined aria-hidden /> {t('reportPanels.pagelessImage')}
                </div>
              )} />
          </div>
        );
      }
      case "DATE_TIME": {
        if (!element.expression) {
          return <div className="rd-pl-muted">
            {new Intl.DateTimeFormat("vi-VN", {
              day: "2-digit", month: "2-digit", year: "numeric",
              hour: "2-digit", minute: "2-digit",
            }).format(new Date())}
          </div>;
        }
        const field = fieldOf(element.expression.ref);
        return <div className="rd-pl-muted">
          {cellText(field, row)}</div>;
      }
      case "CHECKBOX": {
        const raw = exprRaw(element, row);
        const checked = raw === true || raw === "true"
          || raw === "\u0043\u00f3" || raw === "Yes";
        return (
          <div className="rd-pl-field">
            <span>{raw == null ? "☐" : checked ? "☑" : "☐"}{" "}
              {element.checkbox?.label ?? t('reportPanels.pagelessCheckboxFallback')}</span>
            <strong>{raw == null ? "—" : checked ? t('reportPanels.pagelessYes') : t('reportPanels.pagelessNo')}</strong>
          </div>
        );
      }
      case "SPI": {
        // Amount-words SPI reads the report total (server
        // totals over the whole filtered set when real, the
        // labelled sample sum otherwise), matching print
        // expansion in SUMMARY/TITLE; scope ROW reads the row.
        // A masked field never becomes words.
        const props = element.spi?.properties ?? {};
        const fieldKey = typeof props.field === "string"
          ? props.field : undefined;
        const suffix = typeof props.suffix === "string"
          ? props.suffix : "";
        const spiRefs: string[] = [];
        const collectSpiRefs = (e: unknown): void => {
          if (!e || typeof e !== "object") return;
          const node = e as { kind?: string; ref?: string;
            args?: unknown[] };
          if (node.kind === "FIELD" && node.ref) {
            spiRefs.push(node.ref);
          }
          (node.args ?? []).forEach(collectSpiRefs);
        };
        collectSpiRefs(
          (props.expression as { args?: unknown[] } | undefined)
            ?.args?.[0]);
        if (!fieldKey || isMaskedField(fieldKey)
            || spiRefs.some((ref) => isMaskedField(ref))) {
          return <div className="rd-pl-muted">
            {t('reportPanels.pagelessMasked')}</div>;
        }
        let amount: number | null = null;
        const spiExpr = props.expression as
          | { kind?: string; function?: string; args?: unknown[] }
          | undefined;
        const factor = typeof props.factor === "number"
          ? props.factor : 1;
        if (real && props.scope !== "ROW"
            && feedState.totals[fieldKey] != null) {
          // Server whole-set total keyed by footer column key:
          // the same value PDF prints, even before every cursor
          // page has loaded. Aggregating elementRows here read
          // only the loaded prefix (>200 rows = wrong words).
          amount = numericOf(feedState.totals[fieldKey]);
          if (amount != null) amount *= factor;
        } else if (spiExpr?.function && spiExpr.args?.[0]
            && !(real && feedState.rows.length
              < feedState.total)) {
          // Bound to the table grand-total expression (computed
          // column included): aggregate it over the rows, the
          // same value PDF prints, instead of reading a raw
          // field total that may not exist (Pageless "—").
          // Real + partially loaded + no server total falls
          // through to "—" below, never partial words.
          // T3 L32: null cells excluded, never fabricated 0.
          const values = elementRows.map((r) =>
            numericOf(evalRowValue(
              spiExpr.args![0] as never, r)))
            .filter((v): v is number => v !== null);
          amount = spiExpr.function === "SUM"
            ? values.reduce((a, b) => a + b, 0)
            : spiExpr.function === "COUNT" ? values.length
            : spiExpr.function === "AVERAGE" && values.length
              ? values.reduce((a, b) => a + b, 0) / values.length
              : spiExpr.function === "MIN" && values.length
                ? Math.min(...values)
                : spiExpr.function === "MAX" && values.length
                  ? Math.max(...values) : null;
          if (amount != null) amount *= factor;
        } else if (props.scope === "ROW") {
          amount = numericOf(elementRows[row]?.[fieldKey]);
        } else if (real && feedState.totals[fieldKey] != null) {
          amount = numericOf(feedState.totals[fieldKey]);
          if (amount != null) amount *= factor;
        } else if (!real) {
          amount = elementRows.reduce((sum, r) =>
            sum + (numericOf(r[fieldKey]) ?? 0), 0) * factor;
        }
        return (
          <div className="rd-pl-text">
            {amount == null ? "—"
              : amountWordsVi(amount) + suffix}
          </div>
        );
      }
      case "TABLE":
        return null;
      case "PAGE_BREAK":
        return null;
      default:
        return (
          <div className="rd-pl-placeholder">
            {ELEMENT_LABEL[element.type]}
          </div>
        );
    }
  };

  const renderDetailTable = (band: ReportBand,
      tableElement?: ReportElement) => {
    const element = tableElement
      ?? band.elements.find((e) => e.type === "TABLE");
    const table = element?.table;
    const style = tableStyleOf(table);
    // T2 interactive config + this table's effective query.
    const interactive = interactiveOf(table);
    const tableKey = element?.key ?? "pageless-fallback";
    const effectiveQuery = effectiveTableQuery(
      table?.interactive, debouncedTableRuntime[tableKey]);
    // PARITY28-B: own-dataset/own-group table reads its own
    // fields, groups, rows, masked set and totals.
    const ownFeed = element?.key
      ? feedState.tableRows[element.key] : undefined;
    const tGroups = table?.groups ?? groups;
    const tRows = ownFeed ? ownFeed.rows : feedState.rows;
    const tMasked = ownFeed
      ? new Set(ownFeed.maskedFields) : feedState.masked;
    const tTotals = ownFeed ? ownFeed.totals : feedState.totals;
    const tNextCursor = ownFeed ? null : feedState.nextCursor;
    const fields = table?.dataset
      ? [...table.dataset.fields,
          ...(table.dataset.detail?.fields ?? [])]
      : allDatasetFields(value);
    const tFieldOf = (key?: string) =>
      fields.find((f) => f.key === key);
    const tIsMasked = (key?: string) => !!key
      && (tFieldOf(key)?.sensitive === true || tMasked.has(key));
    const tMaskedGroup = tGroups.some(
      (g) => tIsMasked(g.field));
    const tElementRows: Record<string, unknown>[] = real
      ? tRows
      : Array.from({ length: rowCount }, (_, row) =>
          Object.fromEntries(
          fields.map((f) => [f.key, f.sensitive ? null
            : f.type === "BOOLEAN" ? row % 2 === 0
            : f.type === "NUMBER" || f.type === "MONEY"
              ? Number(sampleValue(f, row).replace(/\./g, "")
                .replace(",", "."))
              : sampleValue(f, row)])));
    const tCellText = (field: DatasetField | undefined,
      rowIndex: number, format?: string) => {
      if (!real) return sanitizeDisplayText(
        sv(field, rowIndex));
      if (!field) return "—";
      if (tMasked.has(field.key) || field.sensitive) {
        return "•••";
      }
      return sanitizeDisplayText(formatCellValue(format, field,
        tRows[rowIndex]?.[field.key]));
    };
    // One geometry source: the same solver the canvas uses.
    // Raw authored widths here made Pageless drift from canvas/print
    // whenever min/flex/shrink/hidden/dynamic/STT were in play.
    const fallback: ReportElement = {
      key: "pageless-fallback", type: "TABLE", x: mm(0), y: mm(0),
      width: mm(printableWidthMm(value)), height: mm(30),
      table: { repeatHeader: true, columns:
        value.dataset.fields.slice(0, 5).map((f) => ({
          key: f.key, label: f.label, width: mm(30),
          expression: { kind: "FIELD" as const, ref: f.key },
        })) },
    };
    const layoutElement = table?.columns?.length
      ? element! : fallback;
    const layout = solveTableLayout(
      layoutElement,
      fields, printableWidthMm(value), 0,
      contentProfileFromRows(layoutElement, fields,
        tElementRows.slice(0, 2000), {
          footerTotals: real ? tTotals : undefined,
          groupFields: tGroups.map((g) => g.field),
        }));
    const leaves = layout.leaves;
    const showStt = layout.rowNumberMm > 0;
    const percents = layoutPercents(layout);
    // T2 frozen leading columns: px offsets from solved widths;
    // the table takes its natural width and the wrap scrolls
    // sideways so sticky left offsets line up with columns.
    const freezeOffsets = freezeLeftOffsets(
      leaves.map((leaf) => leaf.widthMm),
      interactive.freezeColumns, layout.rowNumberMm);
    const naturalWidthPx = Math.round(
      (layout.rowNumberMm
        + leaves.reduce((sum, leaf) => sum + leaf.widthMm, 0))
      * 96 / 25.4);
    const frozenStyle = (leafIndex: number):
        React.CSSProperties => {
      const left = freezeOffsets[leafIndex];
      return left === null || left === undefined ? {}
        : { left, position: "sticky" as const, zIndex: 2 };
    };
    const hasFooter = hasTableFooter(table)
      && table?.footerMode !== "NONE";
    const hasGrandFooter = hasTableFooter(table)
      && (table?.footerMode ?? "SUMMARY") === "SUMMARY";
    const hasGroupSubtotal = leaves.some(
      (leaf) => leaf.column.groupFooterExpression)
      && table?.footerMode !== "NONE";
    const footerLabel = table?.footerLabel;
    const footerSpan = footerLabelSpan(
      leaves.map((leaf) => leaf.column), footerLabel, false,
      table?.columnGroups);
    const headerMode = table?.headerMode
      ?? (table?.repeatHeader === false ? "FIRST" : "REPEAT");
    const groupDepths = layout.spans.length
      ? Math.max(...layout.spans.map((span) => span.depth)) + 1 : 0;
    // Sticky offsets follow the solved header geometry: a wrapped
    // group-span label or an authored minHeight makes its row
    // taller than the one-line 33px the old constant assumed, and
    // the leaf header then stuck underneath it.
    const groupRowHeights = Array.from({ length: groupDepths },
      (_, depth) => {
        const lines = Math.max(1, ...layout.spans
          .filter((span) => span.depth === depth)
          .map((span) => span.headerLines));
        const minPx = (table?.rows?.groupHeader?.minHeightMm ?? 0)
          * 96 / 25.4;
        return Math.max(33, 14 + lines * 19, minPx);
      });
    const groupRowTop = (depth: number) => groupRowHeights
      .slice(0, depth).reduce((sum, h) => sum + h, 0);
    if (!leaves.length) {
      return <div className="rd-pl-muted rd-pl-empty-centre">
        {t('reportPanels.pagelessNoFields')}</div>;
    }
    const grouped = tGroups.length > 0 && !tMaskedGroup;
    // T2 per-table sample filter: this table's own query over
    // the sample set; other tables keep the report-level rows.
    const tSampleBase = effectiveQuery.search
      ? filterSampleRows(rowCount, effectiveQuery.search, fields,
          (f, row) => sampleValue(f, row, value.locale))
      : sampleRows;
    const tSampleIndices = sortIndicesWithinGroups(
      tSampleBase,
      grouped ? tGroups.map((g) => g.field) : [],
      (row, fieldKey) => {
        const field = fields.find((f) => f.key === fieldKey);
        if (!field || field.sensitive) return null;
        const level = tGroups.findIndex(
          (g) => g.field === fieldKey);
        return sampleValue(field,
          level >= 0
            ? Math.floor(row / samplePeriod(level)) : row,
          value.locale);
      },
      effectiveQuery.sort);
    const tTotalRows = real
      ? (ownFeed ? ownFeed.totalCount : totalRows)
      : tSampleIndices.length;
    // Grouped rendering never window-slices: cutting between rows
    // of one group would break the rowspan and orphan the Cộng.
    // All loaded rows render; the cursor still loads more on scroll
    // and the last group is marked incomplete until fully loaded.
    const visibleIndices = grouped
      ? (real
        ? Array.from({ length: tRows.length }, (_, i) => i)
        : tSampleIndices)
      : real
        ? (ownFeed
          ? Array.from({ length: tRows.length }, (_, i) => i)
          : Array.from({ length: win.end - win.start },
            (_, i) => win.start + i))
        : (effectiveQuery.search || effectiveQuery.sort
          ? tSampleIndices
          : sampleRows.slice(win.start, win.end));
    const alignClass = (leaf: typeof leaves[number]) =>
      leaf.numeric ? "num"
        : leaf.align === "CENTER" ? "center"
        : leaf.align === "RIGHT" ? "num" : undefined;
    const cellClass = (leaf: typeof leaves[number]) => [
      alignClass(leaf), cellClassOf(leaf),
    ].filter(Boolean).join(" ");
    // Formatted values scale instead of ellipsising when the
    // solved column is still too narrow (fixed/authored width or
    // an unfundable page); explicit ELLIPSIS/CLIP keeps its cut.
    const numFontStyle = (leaf: typeof leaves[number],
      text: string, bold = false): React.CSSProperties => {
      if (!leaf.numeric || leaf.wrapMode === "ELLIPSIS"
          || leaf.wrapMode === "CLIP") return {};
      const basePt = leaf.column.cell?.fontSizePt ?? 9;
      const fit = fitFontSizePt(text, leaf.widthMm, basePt,
        bold || leaf.column.cell?.bold === true);
      return fit < basePt ? { fontSize: `${fit}pt` } : {};
    };
    // Every header cell shares one row height: the tallest
    // wrapped label (or authored minimum) sets it, so a two-line
    // header does not leave neighbours shorter.
    const leafHeaderPx = Math.max(33,
      14 + Math.max(1, ...leaves.map((leaf) => leaf.headerLines)) * 19,
      (table?.rows?.header?.minHeightMm ?? 0) * 96 / 25.4);
    const headStyle = {
      background: style.headerBackgroundColor,
      color: style.headerColor,
      fontWeight: style.headerBold ? 700 : 400,
      fontStyle: style.headerItalic ? "italic" : "normal",
    } as React.CSSProperties;
    const sttHeadCss = tableCellCss(
      { headerCell: commonHeaderCell(table) } as never,
      "headerCell", style);
    const colSpanAll = leaves.length + (showStt ? 1 : 0);
    const rawOf = (rowIndex: number, fieldKey?: string): unknown => {
      if (!fieldKey) return undefined;
      if (real) return tRows[rowIndex]?.[fieldKey];
      const field = tFieldOf(fieldKey);
      const level = tGroups.findIndex((g) => g.field === fieldKey);
      if (field && level >= 0) {
        return sampleValue(field,
          Math.floor(rowIndex / samplePeriod(level)), value.locale);
      }
      if (field && mergeFieldRefs.has(fieldKey)) {
        return sampleValue(field, Math.floor(rowIndex / 3),
          value.locale);
      }
      return tElementRows[rowIndex]?.[fieldKey]
        ?? (field ? sampleValue(field, rowIndex, value.locale)
          : undefined);
    };
    // Canonical decimal string for BigInt-safe aggregation.
    // Real feed decimals are canonical ("125500000.50"); sample
    // values are locale-formatted. Parsing one as the other
    // summed group subtotals x100 (QA 2026-12-26).
    const numericRaw = (rowIndex: number, fieldKey?: string) =>
      parseNumericValue(rawOf(rowIndex, fieldKey),
        { canonical: real, locale: value.locale });
    const groupValueText = (group: typeof tGroups[number],
      rowIndex: number) => {
      const raw = rawOf(rowIndex, group.field);
      if (raw === null || raw === undefined || raw === "") {
        return t('reportPanels.pagelessGroupEmptyValue');
      }
      if (typeof raw === "string" && raw.trim() === "") {
        return t('reportPanels.pagelessGroupWhitespaceValue');
      }
      const field = tFieldOf(group.field);
      const text = tCellText(field, rowIndex);
      return text === "" || text === "—"
        ? t('reportPanels.pagelessGroupEmptyValue') : text;
    };
    /** Header/footer band content for one group instance. Footer
     * notes exclude the Cộng label and variable totals, so the
     * Cộng row always renders before Ghi chú regardless of the
     * authored element order in the band. */
    const bandGroupText = (bandType: "GROUP_HEADER" | "GROUP_FOOTER",
      group: typeof tGroups[number], rowIndices: number[]) => {
      const band = value.bands.find((b) => b.type === bandType
        && b.groupKey === group.key);
      if (!band) return "";
      const subtotalText = table?.groupFooterLabel?.text
        ?? t('reportPanels.pagelessGroupSubtotal');
      const parts: string[] = [];
      const elements = [...band.elements].sort((a, b) =>
        a.y.value - b.y.value || a.x.value - b.x.value);
      for (const el of elements) {
        if (!printWhenVisible(el.printWhen,
            rowIndices[0] ?? 0)) continue;
        if (el.type === "TEXT" && el.text) {
          if (bandType === "GROUP_FOOTER"
            && el.text.includes(subtotalText)) continue;
          const filled = el.text.replace(
            /\{\{\s*([A-Za-z][A-Za-z0-9_]{0,63})\s*\}\}/g,
            (_m, key: string) => tIsMasked(key) ? "•••"
              : distinctValues(rowIndices.map((i) => rawOf(i, key)))
                .map((v) => sanitizeDisplayText(String(v)))
                .join(" · "));
          if (filled.trim()) parts.push(filled.trim());
        } else if (el.type === "FIELD"
          && (el.expression?.kind === "FIELD"
            || (el.expression?.kind === "FUNCTION"
              && el.expression.function === "COALESCE"
              && el.expression.args?.[0]?.kind === "FIELD"))) {
          // COALESCE(field, "(Không có giá trị)") là nhãn nhóm
          // rỗng designer sinh ra; Pageless phải đọc như PDF.
          const ref = el.expression.kind === "FIELD"
            ? el.expression.ref : el.expression.args?.[0]?.ref;
          if (tIsMasked(ref)) { parts.push("•••"); continue; }
          const vals = distinctValues(
            rowIndices.map((i) => rawOf(i, ref)));
          if (vals.length) {
            parts.push(vals.map((v) =>
              sanitizeDisplayText(String(v))).join(" · "));
          } else if (el.expression?.kind === "FUNCTION"
              && typeof el.expression.args?.[1]?.value === "string") {
            parts.push(el.expression.args[1].value);
          }
        } else if (el.type === "RICH_TEXT" && el.text) {
          const text = parseRichText(el.text)
            .map((seg) => seg.br ? " " : seg.text).join("").trim();
          if (text) parts.push(text);
        }
      }
      return parts.join(" ");
    };
    const groupNoteText = (group: typeof tGroups[number],
      rowIndices: number[]) => {
      const fromBand = bandGroupText("GROUP_FOOTER", group, rowIndices);
      if (fromBand) return fromBand;
      const noteField = fields.find((f) =>
        /^(note|ghiChu|remark)$/i.test(f.key)
        && !leaves.some((leaf) =>
          leaf.column.expression.ref === f.key)
        && !tIsMasked(f.key));
      if (!noteField) return "";
      const notes = distinctValues(
        rowIndices.map((i) => rawOf(i, noteField.key)));
      return notes.length
        ? `${t('reportPanels.pagelessGroupNote')}: `
          + notes.map((v) => sanitizeDisplayText(String(v)))
            .join(" · ")
        : "";
    };
    const detailRow = (rowIndex: number,
      mergePlan?: Record<string, MergeSegmentCell>) => (
      <tr key={`row-${rowIndex}`} aria-rowindex={rowIndex + 1}
        data-summary-row={rowIndex === 0 && table?.summaryRow
          ? "" : undefined}
        style={{
          height: table?.rows?.detail?.minHeightMm
            ? `${table.rows.detail.minHeightMm}mm` : undefined,
          ...(style.zebra ? {
            background: rowIndex % 2 === 0
              ? style.oddRowColor : style.evenRowColor,
          } : {}),
          ...summaryRowCss(table?.summaryRow,
            rowIndex === 0) }}>
        {showStt && <td className="center"
          style={{ ...(interactive.freezeColumns > 0
            ? { left: 0, position: "sticky" as const,
                zIndex: 2 }
            : {}),
            ...summaryRowCss(table?.summaryRow,
              rowIndex === 0) }}>{rowIndex + 1}</td>}
        {leaves.map((leaf, leafIndex) => {
          const cell = mergePlan?.[leaf.key];
          if (cell?.hidden) return null;
          const field = tFieldOf(
            leaf.column.expression.ref ?? leaf.key);
          const computed = leaf.column.expression.kind !== "FIELD"
            ? evalRowValue(leaf.column.expression,
                tElementRows[rowIndex] ?? {})
            : undefined;
          const rawText = computed !== undefined
            ? formatCellValue(leaf.column.format, field, computed)
            : tCellText(field, rowIndex, leaf.column.format);
          const baseText = cell
              && (rawText === "" || rawText === "—")
            ? t('reportPanels.pagelessGroupEmptyValue') : rawText;
          const text = cell?.continuation
              && baseText !== t('reportPanels.pagelessGroupEmptyValue')
            ? baseText + t('reportPanels.pagelessGroupContinuation')
            : baseText;
          return (
            <td key={leaf.key} data-col-key={leaf.key}
              rowSpan={cell && cell.span > 1 ? cell.span : undefined}
              data-merge-rowspan={cell && cell.span > 1
                ? cell.span : undefined}
              data-merge-level={cell ? cell.level : undefined}
              data-merge-continuation={cell?.continuation
                ? "" : undefined}
              className={cellClass(leaf)
                + (cell && cell.span > 1 ? " rd-pl-merged" : "")}
              title={text}
              data-conditional={leaf.column.conditionalStyle
                && evalRowValue(
                  leaf.column.conditionalStyle.expression,
                  tElementRows[rowIndex] ?? {}) === true
                ? "" : undefined}
              data-token-policy={leaf.column.tokenPolicy}
              style={{
                ...frozenStyle(leafIndex),
                ...tableCellCss(leaf.column, "cell", style),
                ...numFontStyle(leaf, text),
                ...(leaf.column.tokenPolicy === "BREAK_TOKEN"
                  ? { overflowWrap: "anywhere" as const,
                      wordBreak: "break-all" as const } : {}),
                ...(leaf.column.tokenPolicy === "SCALE_FONT"
                  ? { whiteSpace: "nowrap" as const,
                      fontSize: `${fitFontSizePt(text,
                        leaf.widthMm,
                        leaf.column.cell?.fontSizePt ?? 9,
                        false)}pt` } : {}),
                ...summaryRowCss(table?.summaryRow,
                  rowIndex === 0),
                ...(leaf.column.conditionalStyle
                  && evalRowValue(
                    leaf.column.conditionalStyle.expression,
                    tElementRows[rowIndex] ?? {}) === true
                  ? { background: leaf.column
                        .conditionalStyle.style
                        .backgroundColor,
                      color: leaf.column.conditionalStyle
                        .style.color,
                      fontWeight: leaf.column
                        .conditionalStyle.style.bold
                        ? 700 : undefined }
                  : {}),
                // Negative red composes over an authored
                // conditional colour (bg still applies).
                ...(leaf.column.format?.includes("[Red]")
                  && text.startsWith("(")
                  ? { color: "#FF0000" } : {}),
                verticalAlign: cell && cell.span > 1 ? "top"
                  : leaf.verticalAlign.toLowerCase() as
                    "top" | "middle" | "bottom",
              }}>
              {leaf.column.contentType === "IMAGE"
                && !tIsMasked(leaf.column.expression.ref)
                && typeof rawOf(rowIndex,
                    leaf.column.expression.ref) === "string"
                && /^data:image\/(png|jpeg|gif);base64,/.test(
                    String(rawOf(rowIndex,
                      leaf.column.expression.ref)).trim())
                ? <img alt={leaf.column.label}
                    src={String(rawOf(rowIndex,
                      leaf.column.expression.ref)).trim()}
                    style={{ maxWidth: "100%",
                      maxHeight: "100%",
                      objectFit: "contain",
                      display: "block", margin: "0 auto" }} />
                : leaf.column.contentType === "IMAGE"
                  ? "" : text}
            </td>
          );
        })}
      </tr>
    );
    const subtotalRow = (group: typeof tGroups[number],
      rowIndices: number[], incomplete: boolean) => {
      const hasTotal = leaves.some((leaf) =>
        leaf.column.groupFooterExpression
        || leaf.column.footerExpression);
      if (!hasTotal && !table?.groupFooterLabel?.text) return null;
      const label = subtotalLabelText(
        table?.groupFooterLabel?.text
          ?? t('reportPanels.pagelessGroupSubtotal'),
        groupValueText(group, rowIndices[0] ?? 0),
        tGroups.length > 1);
      let labelSpan = Math.max(1, Math.min(leaves.length,
        table?.groupFooterLabel?.colSpan ?? 1));
      const firstTotal = leaves.findIndex((leaf) =>
        leaf.column.groupFooterExpression
        || leaf.column.footerExpression);
      const labelLimit = firstTotal > 0 ? firstTotal : leaves.length;
      // Cong <customer> must fit its span: borrow following
      // non-total columns until the measured label fits instead
      // of ellipsising inside the first narrow column.
      const labelNeedMm = measureTextMm(label, true) + 3;
      while (labelSpan < labelLimit
          && layout.rowNumberMm + leaves.slice(0, labelSpan)
            .reduce((sum, leaf) => sum + leaf.widthMm, 0)
            < labelNeedMm) {
        labelSpan += 1;
      }
      labelSpan = Math.min(labelSpan, labelLimit);
      const totalText = (leaf: typeof leaves[number]) => {
        const expr = leaf.column.groupFooterExpression
          ?? leaf.column.footerExpression;
        if (!expr) return "";
        if (incomplete) return "—";
        const variable = expr.kind === "VARIABLE"
          ? (value.variables ?? []).find((v) => v.key === expr.ref)
          : undefined;
        const fn = (expr.kind === "FUNCTION" ? expr.function
          : variable?.calculation ?? "SUM") as GroupAggregate;
        const argExpr = expr.args?.[0] ?? variable?.expression;
        const ref = argExpr?.ref ?? leaf.column.expression.ref;
        if (tIsMasked(ref)) return "•••";
        const total = aggregateGroupDecimal(
          rowIndices.map((i) => argExpr
            && argExpr.kind !== "FIELD"
            ? parseNumericValue(
                evalRowValue(argExpr, tElementRows[i] ?? {}),
                { canonical: true })
            : numericRaw(i, ref)), fn,
          patternScale(leaf.column.format));
        return total === null ? "—"
          : formatCellValue(leaf.column.format,
              tFieldOf(leaf.column.expression.ref ?? leaf.key), total);
      };
      return (
        <tr key={`subtotal-${group.key}-${rowIndices[0]}`}
          className="rd-pl-group-subtotal"
          data-group-subtotal={group.key}
          data-group-level={tGroups.indexOf(group)}
          style={{ height: table?.rows?.groupFooter?.minHeightMm
            ? `${table.rows.groupFooter.minHeightMm}mm`
            : undefined }}
          title={incomplete
            ? t('reportPanels.pagelessGroupPartial') : undefined}>
          <td colSpan={labelSpan + (showStt ? 1 : 0)}
            className="rd-cell-wrap" title={label}
            style={{ background: style.groupBackgroundColor ?? style.footerBackgroundColor,
              fontWeight: style.footerBold ? 700 : 400,
              height: table?.rows?.groupFooter?.minHeightMm
                ? `${table.rows.groupFooter.minHeightMm}mm`
                : undefined }}>
            {label}
          </td>
          {leaves.slice(labelSpan).map((leaf, leafOffset) => {
            const text = totalText(leaf);
            return (
            <td key={leaf.key} data-col-key={leaf.key}
              className={cellClass(leaf)} title={text}
              style={{ ...frozenStyle(labelSpan + leafOffset),
                background: style.groupBackgroundColor ?? style.footerBackgroundColor,
                fontWeight: style.footerBold ? 700 : 400,
                ...tableCellCss(leaf.column, "footerCell", style),
                ...numFontStyle(leaf, text, style.footerBold),
                height: table?.rows?.groupFooter?.minHeightMm
                  ? `${table.rows.groupFooter.minHeightMm}mm`
                  : undefined }}>
              {text}
            </td>
            );
          })}
        </tr>
      );
    };
    /** Multilevel rows from the shared plan: merge segments
     * break at every deeper boundary and reprint as a
     * continuation, Cộng before Ghi chú at each level, inner
     * level closing before outer. */
    const planGroups = tGroups.map((group) =>
      displayModeOf(group) === "MERGE_ROWS"
        ? { ...group, mergeColumnKeys:
            (group.mergeColumnKeys ?? []).filter((key) =>
              leaves.some((leaf) => leaf.key === key)
              && !tIsMasked(leaves.find(
                (leaf) => leaf.key === key)
                ?.column.expression.ref)) }
        : group);
    const outerRunCount = grouped
      ? groupRuns(visibleIndices,
          (i) => rawOf(i, tGroups[0].field)).length : 0;
    const groupedPlan = grouped
      ? buildGroupRowPlan(planGroups, visibleIndices,
          (i, field) => rawOf(i, field), {
            hasSubtotal: (level) => hasGroupSubtotal
              && !(level === 0
                && outerRunCount <= 1 && hasFooter
                && !(real && tNextCursor)),
            hasNote: (_level, group, runRows) =>
              !!groupNoteText(group, runRows),
            // Tail run = the run holding the last loaded row.
            // Sorted order is not feed order (empty groups sort
            // last), so runIndex-last marked the wrong group
            // incomplete and showed the tail subtotal as final.
            incompleteRun: (_level, _runIndex, _runCount,
                runRows) =>
              real && !!tNextCursor
                && runRows.includes(
                  visibleIndices[visibleIndices.length - 1]),
            // Closing order detail -> Cộng -> Tổng cộng ->
            // Ghi chú: only an authored GROUP_FOOTER note of
            // the final outermost group moves after the grand
            // total, and only once the feed is complete. An
            // inferred note/ghiChu field note stays with its
            // group, matching the print compilers.
            deferFinalOuterNote: (group, runRows) =>
              hasGrandFooter
              && !(real && tNextCursor)
              && !!bandGroupText("GROUP_FOOTER", group, runRows),
            mergeValueOf: (i, key, group) => rawOf(i,
              leaves.find((leaf) => leaf.key === key)
                ?.column.expression.ref ?? group.field),
          })
      : [];
    const deferredNoteRow = groupedPlan.find(
      (row) => row.deferred);
    const groupNoteRow = (
      row: typeof groupedPlan[number]) => {
      const group = tGroups[row.level];
      return (
        <tr key={`gn-${group.key}-${row.rowIndices[0]}`}
          className="rd-pl-group-note"
          data-group-note={group.key}
          data-group-level={row.level}
          data-deferred-note={row.deferred ? "" : undefined}>
          <td colSpan={colSpanAll}>
            {groupNoteText(group, row.rowIndices)}
          </td>
        </tr>);
    };
    const planToggleKey = (
        row: typeof groupedPlan[number]) =>
      groupToggleKey(tableKey, row.groupKey,
        tGroups.slice(0, row.level + 1).map((g) =>
          rawOf(row.rowIndices[0] ?? 0, g.field)));
    const collapsedMap = new Map(groupedPlan
      .filter((row) => row.kind === "MASTER_HEADER"
        && collapsedGroups.has(planToggleKey(row)))
      .map((row) => [planToggleKey(row), {
        level: row.level, rows: new Set(row.rowIndices),
      }]));
    const groupedRows = grouped
      ? filterCollapsedPlan(
          groupedPlan.filter((row) => !row.deferred),
          interactive.toggleGroups ? collapsedMap : new Map(),
          planToggleKey)
          .map((row) => {
            const group = tGroups[row.level];
            const groupBandOf = (type: string) =>
              value.bands.find((b) => b.type === type
                && b.groupKey === group.key);
            switch (row.kind) {
              case "MASTER_HEADER": {
                if (!printWhenVisible(
                    groupBandOf("GROUP_HEADER")?.printWhen,
                    row.rowIndices[0] ?? 0)) return null;
                const header = bandGroupText(
                    "GROUP_HEADER", group, row.rowIndices)
                  || `${tFieldOf(group.field)?.label
                      ?? group.label ?? ""}: `
                    + groupValueText(group, row.rowIndices[0] ?? 0);
                const toggleKey = planToggleKey(row);
                const collapsed = interactive.toggleGroups
                  && collapsedGroups.has(toggleKey);
                return (
                  <tr key={`gh-${group.key}-${row.rowIndices[0]}`}
                    className="rd-pl-group-header"
                    data-group-header={group.key}
                    data-group-level={row.level}
                    data-collapsed={collapsed ? "" : undefined}
                    data-display-mode="MASTER_DETAIL">
                    <td colSpan={colSpanAll}>
                      {interactive.toggleGroups ? (
                        <button type="button"
                          className="rd-pl-group-toggle"
                          aria-expanded={!collapsed}
                          aria-label={t(collapsed
                            ? 'reportPanels.pagelessGroupExpand'
                            : 'reportPanels.pagelessGroupCollapse',
                            [header])}
                          onClick={() => setCollapsedGroups(
                            (prev) => {
                              const next = new Set(prev);
                              if (next.has(toggleKey)) {
                                next.delete(toggleKey);
                              } else {
                                next.add(toggleKey);
                              }
                              return next;
                            })}>
                          {collapsed
                            ? <RightOutlined aria-hidden />
                            : <DownOutlined aria-hidden />}
                          <span>{header}</span>
                          <span className="rd-pl-group-count">
                            {t('reportPanels.pagelessTableCount',
                              [row.rowIndices.length
                                .toLocaleString(
                                  intlLocale(locale))])}
                          </span>
                        </button>
                      ) : header}
                    </td>
                  </tr>);
              }
              case "DETAIL":
                return detailRow(row.detailIndex!, row.merge);
              case "SUBTOTAL":
                return printWhenVisible(
                    groupBandOf("GROUP_FOOTER")?.printWhen,
                    row.rowIndices[0] ?? 0)
                  ? subtotalRow(group, row.rowIndices,
                      row.incomplete)
                  : null;
              case "NOTE":
                return printWhenVisible(
                    groupBandOf("GROUP_FOOTER")?.printWhen,
                    row.rowIndices[0] ?? 0)
                  ? groupNoteRow(row) : null;
              default:
                return null;
            }
          })
      : null;
    // NESTED_SUMMARY: summary table + indented detail
    // sub-table per group, same geometry contract as print.
    const nestedGroup = tGroups.length === 1 && !tMaskedGroup
      ? tGroups[0] : undefined;
    const nested = nestedGroup
      ? nestedConfigOf(nestedGroup) : undefined;
    if (nestedGroup && nested && table) {
      const byKey = new Map(table.columns.map((c) => [c.key, c]));
      const summaryTotalMm = nested.summaryLabelWidthMm
        + nested.summaryColumns.reduce(
          (sum, c) => sum + c.widthMm, 0);
      const pctOf = (mm: number) =>
        `${mm / summaryTotalMm * 100}%`;
      const aggregateText = (
        columnKey: string, exprKind: "group" | "grand",
        rowIndices: number[], incomplete: boolean) => {
        const column = byKey.get(columnKey);
        const expr = exprKind === "group"
          ? column?.groupFooterExpression
          : column?.footerExpression;
        if (!column || !expr) return "";
        if (incomplete) return "—";
        const variable = expr.kind === "VARIABLE"
          ? (value.variables ?? []).find((v) => v.key === expr.ref)
          : undefined;
        const fn = (expr.kind === "FUNCTION" ? expr.function
          : variable?.calculation ?? "SUM") as GroupAggregate;
        const argExpr = expr.args?.[0] ?? variable?.expression;
        const ref = argExpr?.ref ?? column.expression.ref;
        if (tIsMasked(ref)) return "•••";
        const total = aggregateGroupDecimal(
          rowIndices.map((i) => argExpr
            && argExpr.kind !== "FIELD"
            ? parseNumericValue(
                evalRowValue(argExpr, tElementRows[i] ?? {}),
                { canonical: true })
            : numericRaw(i, ref)), fn,
          patternScale(column.format));
        return total === null ? "—"
          : formatCellValue(column.format,
              tFieldOf(column.expression.ref ?? column.key),
              total);
      };
      const runs = groupRuns(visibleIndices,
        (i) => rawOf(i, nestedGroup.field));
      const grandIncomplete = !!(real && tNextCursor);
      const grandRow = (
        <tr className="rd-pl-nested-grand"
          data-nested-grand={nested.grandTotalPosition ?? "BOTTOM"}>
          <td style={{
            background: style.footerBackgroundColor,
            fontWeight: style.footerBold ? 700 : 400 }}>
            {(nested.grandTotalPosition ?? "BOTTOM") === "BOTTOM"
              ? table.footerLabel?.text
                ?? t('reportPanels.pagelessGrandTotal')
              : table.footerLabel?.text ?? ""}
          </td>
          {nested.summaryColumns.map((item) => (
            <td key={item.key} data-col-key={item.key}
              className="num" style={{
                background: style.footerBackgroundColor,
                fontWeight: style.footerBold ? 700 : 400 }}>
              {aggregateText(item.key, "grand",
                visibleIndices, grandIncomplete)}
            </td>))}
        </tr>);
      return (
        <div className="rd-pl-table-wrap" ref={tableWrapRef}>
          <table className={`rd-pl-table rd-pl-nested border-${style.borderPreset.toLowerCase()}`}
            data-display-mode="NESTED_SUMMARY"
            style={{
              ["--rd-border" as string]: tableBorderCss(style),
              ["--rd-cell-pad-x" as string]:
                `${style.cellPaddingPt}pt`,
              ["--rd-cell-pad-y" as string]:
                `${style.cellPaddingVerticalPt}pt`,
              fontFamily: reportFontCss(style.fontFamily),
            }}>
            <colgroup>
              <col style={{ width: pctOf(
                nested.summaryLabelWidthMm) }} />
              {nested.summaryColumns.map((item) => (
                <col key={item.key} style={{
                  width: pctOf(item.widthMm) }} />))}
            </colgroup>
            <thead>
              <tr>
                <th style={{ ...headStyle, textAlign: "left" }}>
                  {nested.summaryLabel
                    || nestedGroup.label || ""}
                </th>
                {nested.summaryColumns.map((item) => (
                  <th key={item.key} data-col-key={item.key}
                    className="num" style={headStyle}>
                    {byKey.get(item.key)?.label ?? item.key}
                  </th>))}
              </tr>
            </thead>
            <tbody>
              {(nested.grandTotalPosition ?? "BOTTOM") === "TOP"
                && grandRow}
              {runs.map((run) => {
                const incomplete = !!(real && tNextCursor
                  && run.rows.includes(
                    visibleIndices[visibleIndices.length - 1]));
                const detailTotalMm = nested.detailColumns
                  .reduce((sum, c) => sum + c.widthMm, 0);
                return (<>
                  <tr key={`ng-${run.startIndex}`}
                    className="rd-pl-nested-group"
                    data-nested-group={nestedGroup.key}>
                    <td style={{
                      background: style.groupBackgroundColor,
                      fontWeight: 700,
                      color: nested.groupValueColor }}>
                      {groupValueText(nestedGroup,
                        run.rows[0] ?? 0)}
                    </td>
                    {nested.summaryColumns.map((item) => (
                      <td key={item.key} data-col-key={item.key}
                        className="num" style={{
                          background: style.groupBackgroundColor }}>
                        {aggregateText(item.key, "group",
                          run.rows, incomplete)}
                      </td>))}
                  </tr>
                  <tr key={`nd-${run.startIndex}`}
                    className="rd-pl-nested-detail">
                    <td colSpan={1 + nested.summaryColumns.length}
                      style={{ padding: 0 }}>
                      <table className="rd-pl-table rd-pl-nested-sub"
                        style={{
                          marginLeft: pctOf(
                            nested.detailIndentMm),
                          width: pctOf(detailTotalMm),
                        }}>
                        <colgroup>
                          {nested.detailColumns.map((item) => (
                            <col key={item.key} style={{
                              width: `${item.widthMm
                                / detailTotalMm * 100}%` }} />))}
                        </colgroup>
                        <thead>
                          <tr>
                            {nested.detailColumns.map((item) => (
                              <th key={item.key}
                                data-col-key={item.key}
                                style={{
                                  ...headStyle,
                                  background: nested
                                    .detailHeaderBackgroundColor
                                    ?? headStyle.background,
                                  color: nested.detailHeaderColor
                                    ?? headStyle.color,
                                  textAlign: "left",
                                }}>
                                {byKey.get(item.key)?.label
                                  ?? item.key}
                              </th>))}
                          </tr>
                        </thead>
                        <tbody>
                          {run.rows.map((rowIndex, ri) => (
                            <tr key={rowIndex} style={style.zebra
                              ? { background: ri % 2 === 0
                                  ? style.oddRowColor
                                  : style.evenRowColor }
                              : undefined}>
                              {nested.detailColumns.map((item) => {
                                const column = byKey.get(item.key);
                                const field = tFieldOf(
                                  column?.expression.ref
                                    ?? item.key);
                                const computed = column
                                  && column.expression.kind !== "FIELD"
                                  ? evalRowValue(
                                      column.expression,
                                      tElementRows[rowIndex] ?? {})
                                  : undefined;
                                const text = computed !== undefined
                                  ? formatCellValue(
                                      column?.format, field, computed)
                                  : tCellText(field, rowIndex,
                                      column?.format);
                                return (
                                  <td key={item.key}
                                    data-col-key={item.key}
                                    className={column?.align === "RIGHT"
                                      ? "num"
                                      : column?.align === "CENTER"
                                        ? "center" : undefined}
                                    title={text}
                                    style={column
                                      ? tableCellCss(column, "cell",
                                          style)
                                      : undefined}>
                                    {text}
                                  </td>);
                              })}
                            </tr>))}
                        </tbody>
                      </table>
                    </td>
                  </tr>
                </>);
              })}
              {(nested.grandTotalPosition ?? "BOTTOM") !== "TOP"
                && grandRow}
            </tbody>
          </table>
        </div>);
    }
    return (
      <div className="rd-pl-table-wrap" ref={tableWrapRef}
        style={interactive.freezeColumns > 0
          ? { overflowX: "auto" } : undefined}>
        {interactive.filter && (
          <div className="rd-pl-table-tools">
            <Input size="small" allowClear
              className="rd-pl-table-filter"
              data-table-filter={tableKey}
              prefix={<SearchOutlined aria-hidden />}
              aria-label={t(
                'reportPanels.pagelessTableFilterLabel')}
              placeholder={t(
                'reportPanels.pagelessTableFilter')}
              value={tableRuntime[tableKey]?.search ?? ""}
              onChange={(event) => setTableRuntime((prev) => ({
                ...prev,
                [tableKey]: { ...prev[tableKey],
                  search: event.target.value },
              }))} />
            {(effectiveQuery.search || ownFeed) && (
              <span className="rd-pl-count" role="status">
                {t('reportPanels.pagelessTableCount',
                  [tTotalRows.toLocaleString(
                    intlLocale(locale))])}
                {ownFeed?.truncated
                  ? t('reportPanels.pagelessTableTruncated')
                  : ""}
              </span>
            )}
          </div>
        )}
        {tMaskedGroup && tGroups.length > 0 && (
          <div className="rd-pl-muted" role="status">
            {t('reportPanels.pagelessGroupMasked')}
          </div>
        )}
        {layout.diagnostics
          .filter((d) => d.code === "CONTENT_UNDERFUNDED")
          .map((d, n) => (
            <div key={n} className="rd-pl-muted" role="status">
              {d.message}
            </div>
          ))}
        {table?.sectionHeading?.text && (
          <div className="rd-pl-section-heading"
            data-section-heading=""
            style={sectionHeadingCss(table.sectionHeading)}>
            {table.sectionHeading.text}
          </div>
        )}
        <table className={`rd-pl-table border-${style.borderPreset.toLowerCase()}`}
          data-header-mode={headerMode}
          data-footer-mode={table?.footerMode ?? "SUMMARY"}
          data-freeze-header={interactive.freezeHeader
            ? "" : undefined}
          data-freeze-columns={interactive.freezeColumns
            || undefined}
          aria-rowcount={tTotalRows}
          aria-busy={loadingMore || feedState.status === "loading"}
          style={{
            ...(interactive.freezeColumns > 0
              ? { width: naturalWidthPx }
              : {}),
            ["--rd-border" as string]: tableBorderCss(style),
            ["--rd-head-rows" as string]: groupDepths + 1,
            ["--rd-cell-pad-x" as string]:
              `${style.cellPaddingPt}pt`,
            ["--rd-cell-pad-y" as string]:
              `${style.cellPaddingVerticalPt}pt`,
            fontFamily: reportFontCss(style.fontFamily),
          }}>
          <colgroup>
            {showStt && <col style={{
              width: `${percents.rowNumberPct}%` }} />}
            {leaves.map((leaf) => (
              <col key={leaf.key} style={{
                width: `${percents.leafPct.get(leaf.key) ?? 0}%`,
              }} />
            ))}
          </colgroup>
          {/* S10: headerMode NONE = no repeated print header;
              Pageless/XLSX still show exactly one header row
              (gate RG-HDR-001), never a headless table. */}
          {(
          <thead>
            {Array.from({ length: groupDepths }, (_, depth) => (
              <tr key={depth} className="rd-pl-group-head">
                {showStt && depth === 0 && (
                  <th rowSpan={groupDepths} className="center"
                    style={headStyle}>
                    {table?.rowNumber?.label ?? t('reportPanels.pagelessRowNumber')}
                  </th>
                )}
                {groupRowCells(leaves, layout.spans, depth)
                  .map((cell) => !("span" in cell) ? (
                    <th key={`gap-${cell.gapKey}`} aria-hidden
                      style={{ ...headStyle,
                        top: groupRowTop(depth),
                        height: groupRowHeights[depth] }} />
                  ) : (
                    <th key={cell.span.key} colSpan={cell.colSpan}
                      className={[cell.span.align === "CENTER" ? "center"
                        : cell.span.align === "RIGHT" ? "num" : undefined,
                        cell.span.headerWrapMode === "WRAP"
                          ? "rd-cell-wrap" : "rd-cell-ellipsis"]
                        .filter(Boolean).join(" ")}
                      title={cell.span.label}
                      data-col-group={cell.span.key}
                      data-header-wrap={cell.span.headerWrapMode}
                      style={{ ...headStyle,
                        top: groupRowTop(depth),
                        height: groupRowHeights[depth],
                        textAlign: cell.span.align.toLowerCase() as
                          "left" | "center" | "right" | "justify",
                        whiteSpace: cell.span.headerWrapMode === "WRAP"
                          ? "normal" : "nowrap",
                        textOverflow: cell.span.headerWrapMode === "CLIP"
                          ? "clip" : undefined,
                        fontSize: cell.span.headerFontPt + "pt" }}>
                      {cell.span.label}
                    </th>
                  ))}
              </tr>
            ))}
            <tr>
              {showStt && groupDepths === 0 && (
                <th className="center"
                  style={{ ...headStyle, ...sttHeadCss,
                    height: leafHeaderPx }}>
                  {table?.rowNumber?.label ?? t('reportPanels.pagelessRowNumber')}
                </th>
              )}
              {leaves.map((leaf, leafIndex) => {
                const field = tFieldOf(
                  leaf.column.expression.ref ?? leaf.key);
                return (
                <th key={leaf.key} data-col-key={leaf.key}
                  data-header-wrap={leaf.headerWrapMode}
                  className={[leaf.headerAlign === "CENTER" ? "center"
                    : leaf.headerAlign === "RIGHT" ? "num" : undefined,
                    leaf.headerWrapMode === "WRAP" ? "rd-cell-wrap"
                      : "rd-cell-ellipsis"].filter(Boolean).join(" ")}
                  aria-sort={effectiveQuery.sort
                      && effectiveQuery.sort.field === field?.key
                    ? effectiveQuery.sort.direction === "ASC"
                      ? "ascending" : "descending"
                    : undefined}
                  style={{ ...headStyle,
                    ...frozenStyle(leafIndex),
                    ...(freezeOffsets[leafIndex] !== null
                      ? { zIndex: 4 } : {}),
                    ...tableCellCss(leaf.column, "headerCell", style),
                    fontSize: leaf.headerFontPt + "pt",
                    top: groupRowTop(groupDepths),
                    textAlign: leaf.headerAlign.toLowerCase() as
                      "left" | "center" | "right" | "justify",
                    verticalAlign: leaf.verticalAlign.toLowerCase() as
                      "top" | "middle" | "bottom",
                    height: leafHeaderPx,
                    whiteSpace: leaf.headerWrapMode === "WRAP"
                      ? "normal" : "nowrap",
                    textOverflow: leaf.headerWrapMode === "CLIP"
                      ? "clip" : undefined }}>
                  {interactive.sortable && field
                      && !tIsMasked(field.key) && element ? (
                    <button type="button" className="rd-pl-sort"
                      data-table-sort={field.key}
                      aria-label={t('reportPanels.pagelessSortByField', [leaf.column.label])}
                      onClick={() => toggleTableSort(
                        element, field.key)}>
                      {leaf.column.label}
                      {effectiveQuery.sort?.field === field.key && (
                        effectiveQuery.sort.direction === "ASC"
                          ? <ArrowUpOutlined aria-hidden />
                          : <ArrowDownOutlined aria-hidden />)}
                    </button>
                  ) : leaf.column.label}
                </th>
                );
              })}
            </tr>
          </thead>
          )}
          <tbody>
            {!grouped && win.topSpacer > 0 && (
              <tr data-spacer aria-hidden>
                <td colSpan={leaves.length + (showStt ? 1 : 0)}
                  className="rd-pl-spacer"
                  style={{ height: win.topSpacer }} />
              </tr>
            )}
            {grouped
              ? groupedRows
              : visibleIndices.map((row) => {
                const loaded = !real || row < tRows.length;
                if (loaded) return detailRow(row);
                return (
                  <tr key={row} aria-rowindex={row + 1}>
                    {showStt && <td className="center">{row + 1}</td>}
                    {leaves.map((leaf, colIndex) => (
                      <td key={leaf.key} data-col-key={leaf.key}
                        className={cellClass(leaf)}>
                        {colIndex === 0
                          ? t('reportPanels.pagelessLoadingRows') : ""}
                      </td>
                    ))}
                  </tr>
                );
              })}
            {!grouped && win.bottomSpacer > 0 && (
              <tr data-spacer aria-hidden>
                <td colSpan={leaves.length + (showStt ? 1 : 0)} className="rd-pl-spacer"
                  style={{ height: win.bottomSpacer }} />
              </tr>
            )}
            {tTotalRows === 0 && (
              <tr>
                <td colSpan={leaves.length + (showStt ? 1 : 0)} className="rd-pl-empty-cell">
                  {t('reportPanels.pagelessNoMatchingRows')}
                </td>
              </tr>
            )}
          </tbody>
          {hasFooter && (tTotalRows > 0 || real) && (
            <tfoot>
              <tr style={{
                height: table?.rows?.footer?.minHeightMm
                  ? `${table.rows.footer.minHeightMm}mm`
                  : undefined }}>
                {footerSpan > 0 ? (
                  <td data-col-key="__footer_label"
                    title={footerLabel?.text}
                    colSpan={footerSpan + (showStt ? 1 : 0)}
                    className={["rd-cell-wrap",
                      footerLabel?.align === "CENTER" ? "center"
                      : footerLabel?.align === "RIGHT" ? "num"
                      : undefined].filter(Boolean).join(" ")}
                    style={{
                      background: style.footerBackgroundColor,
                      fontWeight: style.footerBold ? 700 : 400,
                      height: table?.rows?.footer?.minHeightMm
                        ? `${table.rows.footer.minHeightMm}mm`
                        : undefined,
                    }}>
                    {footerLabel?.text
                      ?? t('reportPanels.pagelessGrandTotal')}
                  </td>
                ) : showStt && <td aria-hidden />}
                {leaves.slice(footerSpan).map((leaf, leafIdx) => {
                  const frozen = frozenStyle(footerSpan + leafIdx);
                  const text = leaf.column.footerExpression
                    ? real
                      ? formatCellValue(leaf.column.format,
                          tFieldOf(leaf.column.expression.ref
                            ?? leaf.key),
                          tTotals[leaf.key])
                      : pagelessFooterValue(fields,
                        leaf.column.footerExpression,
                        tSampleIndices,
                        (f, row) => sampleValue(f, row),
                        undefined, leaf.column.expression,
                        leaf.column.format)
                    : leafIdx === 0 && footerSpan === 0
                      ? table?.footerLabel?.text
                        ?? t('reportPanels.pagelessGrandTotal') : "";
                  return (
                  <td key={leaf.key} data-col-key={leaf.key}
                    className={cellClass(leaf)} title={text}
                    style={{
                      ...frozen,
                      background: style.footerBackgroundColor,
                      fontWeight: style.footerBold ? 700 : 400,
                      ...tableCellCss(leaf.column, "footerCell", style),
                      ...numFontStyle(leaf, text, style.footerBold),
                      height: table?.rows?.footer?.minHeightMm
                        ? `${table.rows.footer.minHeightMm}mm`
                        : undefined,
                    }}>
                    {text}
                  </td>
                  );
                })}
              </tr>
              {deferredNoteRow && hasGrandFooter
                && groupNoteRow(deferredNoteRow)}
            </tfoot>
          )}
        </table>
      </div>
    );
  };

  const num = (n: number) => n.toLocaleString(intlLocale(locale));
  const countLabel = !value.dataset.fields.length
    ? t('reportPanels.pagelessNoFields')
    : feedState.status === "loading"
      ? t('reportPanels.pagelessLoadingReal')
      : real
        ? t('reportPanels.pagelessRealCount', [num(totalRows)])
          + (feedState.rows.length < totalRows
            ? t('reportPanels.pagelessLoadedCount', [num(feedState.rows.length)]) : "")
          + (feedState.totalsTruncated
            ? t('reportPanels.pagelessTotalsTruncated') : "")
        : t('reportPanels.pagelessSampleCount', [num(sampleRows.length), num(rowCount)]);

  return (
    <div className="rd-pageless" data-region="report.pageless">
      <div className="rd-pl-toolbar">
        <Input size="small" allowClear className="rd-pl-search"
          prefix={<SearchOutlined aria-hidden />}
          placeholder={canReal ? t('reportPanels.pagelessFilterReal') : t('reportPanels.pagelessFilterSample')}
          aria-label={canReal ? t('reportPanels.pagelessFilterReal') : t('reportPanels.pagelessFilterSample')}
          value={query} onChange={(e) => setQuery(e.target.value)} />
        <span className={`rd-pl-badge${real ? " real" : ""}`}>
          {real ? t('reportPanels.pagelessRealData') : t('reportPanels.pagelessSampleData')}
        </span>
        <span className="rd-pl-count">{countLabel}</span>
        {real && feedState.nextCursor && (
          <button type="button" className="rd-pl-retry"
            data-load-more="true" disabled={loadingMore}
            aria-busy={loadingMore}
            onClick={() => loadMore()}>
            {loadingMore
              ? t('reportPanels.pagelessLoadingRows')
              : t('form.loadMoredd5d',
                  [num(feedState.rows.length), num(totalRows)])}
          </button>
        )}
        {feedState.notice && (
          <span className="rd-pl-notice" role="status">
            {"key" in feedState.notice
              ? t(`reportPanels.${feedState.notice.key}` as never)
              : feedState.notice.text}
            <button type="button" className="rd-pl-retry"
              onClick={() => real
                ? loadMore()
                : setRetryNonce((v) => v + 1)}>
              {t('reportPanels.pagelessRetry' as never)}
            </button>
          </span>
        )}
      </div>
      <div className="rd-pl-scroll-wrap">
      <div className="rd-pl-scroll" ref={scrollRef} onScroll={onScroll}
        tabIndex={0} role="region"
        aria-label={t('reportPanels.pagelessRegionLabel')}>
        <div className="rd-pl-sheet" style={guillocheSheetStyle(value.page)}>
          {value.page.watermark && (
            <span className="rd-pl-watermark" aria-hidden>
              {value.page.watermark}
            </span>
          )}
          {sections.filter((s) => !s.hidden).filter((section) =>
            !(detailTableEl && !maskedGroup && section.bandKeys.length
              && section.bandKeys.every((key) => {
                const b = bandByKey.get(key);
                return b && (b.type === "GROUP_HEADER"
                  || b.type === "GROUP_FOOTER")
                  && groups.some((g) => g.key === b.groupKey);
              }))).map((section) => (
            <section key={section.key} className="rd-pl-section"
              aria-label={section.title ?? section.key}>
              {section.title && (
                <h3 className="rd-pl-section-title">{section.title}</h3>
              )}
              {section.bandKeys.map((bandKey) => {
                const band = bandByKey.get(bandKey);
                if (!band) return null;
                // Group header/footer render per group instance
                // inside the detail table (Cộng before Ghi chú);
                // the standalone band would duplicate them once.
                if ((band.type === "GROUP_HEADER"
                    || band.type === "GROUP_FOOTER")
                  && groups.some((g) => g.key === band.groupKey)
                  && detailTableEl && !maskedGroup) {
                  return null;
                }
                if (!printWhenVisible(band.printWhen)) return null;
                if (band.type === "DETAIL") {
                  // S5 multi-table parity: every table renders
                  // in authored order, not only the first.
                  // S8: a table whose printWhen is false is
                  // suppressed, like other elements.
                  const tables = band.elements
                    .filter((e) => e.type === "TABLE");
                  return (
                    <div key={band.key}>
                      {band.elements.map((e) => e.type === "TABLE"
                        ? (printWhenVisible(e.printWhen)
                          ? <div key={e.key}
                              data-pageless-table={e.key}>
                              {renderDetailTable(band, e)}
                            </div>
                          : null)
                        : <div key={e.key}>
                            {renderElement(e)}
                          </div>)}
                      {/* Fallback raw-field table only when the
                          DETAIL band authored nothing: beside
                          authored FIELD/TEXT elements it dumped
                          system fields (EXTERNALID, raw 0,09)
                          under the formatted content (C1). */}
                      {tables.length === 0
                        && band.elements.length === 0
                        && renderDetailTable(band)}
                    </div>
                  );
                }
                const policyGroup = (value.groups ?? [])
                  .find((g) => g.key === band.groupKey);
                const groupPolicy = policyGroup
                  ? effectiveGroupPageBreakPolicy(value, policyGroup)
                  : undefined;
                const boundary = band.type === "GROUP_HEADER"
                  && groupPolicy && groupPolicy !== "CONTINUOUS";
                // Paired C6: summaryNewPage closing starts a
                // new print page; Pageless shows the same
                // boundary instead of flowing it under the table.
                const summaryBoundary = band.type === "SUMMARY"
                  && !!value.page.summaryNewPage;
                return (
                  <div key={band.key}
                    className={boundary || summaryBoundary
                      ? "rd-pl-band rd-pl-group-boundary"
                      : "rd-pl-band"}
                    data-page-break-policy={groupPolicy}
                    data-summary-new-page={summaryBoundary
                      ? "" : undefined}>
                    {band.elements.map((e) => e.type === "TABLE"
                      ? (printWhenVisible(e.printWhen)
                        ? <div key={e.key}
                            data-pageless-table={e.key}>
                            {renderDetailTable(band, e)}
                          </div>
                        : null)
                      : <div key={e.key}>
                          {renderElement(e)}
                        </div>)}
                  </div>
                );
              })}
            </section>
          ))}
        </div>
      </div>
      {scroll.moreBelow && (
        <div className="rd-pl-scroll-cue" aria-hidden
          data-scroll-cue="more-below" />
      )}
      </div>
    </div>
  );
}
