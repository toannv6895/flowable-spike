import { useEffect, useMemo, useRef, useState } from "react";
import {
  contentProfileFromRows, formatCellValue, layoutPercents,
  solveTableLayout,
} from "./columnLayout";
import { Input } from "antd";
import {
  ArrowDownOutlined, ArrowUpOutlined, BarcodeOutlined,
  PictureOutlined, QrcodeOutlined, SearchOutlined,
} from "@ant-design/icons";
import {
  allDatasetFields, derivePagelessSections,
  effectiveGroupPageBreakPolicy, fillPlaceholders,
  sampleValue,
} from "./designerModel";
import {
  computePagelessWindow, filterSampleRows,
  formatPagelessTotal, pagelessFooterValue,
  type PagelessFeedFn,
} from "./pagelessWindow";
import { ELEMENT_LABEL } from "./designerUi";
import {
  categoryTotals, parseRichText, pivotRows,
  type AggregateKind,
} from "./elementRender";
import {
  mm, printableWidthMm, tableCellCss, tableStyleOf,
  type DatasetField, type ReportBand, type ReportDefinition,
  type ReportElement,
} from "./reportTypes";
import { intlLocale, t, useLocale } from "../i18n";

/** Pageless viewer: the same banded definition rendered as one
 * continuous scroll (sections from `views.pageless`, derived when
 * absent). Bands are read, never mutated.
 *
 * With a server feed (`feed` prop + a chosen RECORD_TYPE source)
 * rows are real: cursor pages of 200 from /pageless/rows (RBAC
 * export + dataset EXPORT grant server-side), search/sort/filter
 * and footer totals computed server-side over the whole filtered
 * set. Without the feed, or when the server refuses (403: no
 * EXPORT), the viewer falls back to deterministic sample rows,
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
  notice: { key: string } | { text: string } | null;
};

const SAMPLE_STATE: FeedState = {
  status: "sample", rows: [], total: 0, nextCursor: null,
  totals: {}, totalsTruncated: false, masked: new Set(),
  notice: null,
};

const PIE_COLORS = ["#0e7490", "#2563eb", "#059669", "#d97706",
  "#dc2626", "#7c3aed", "#db2777", "#65a30d"];
function pieGradient(data: { label: string; value: number }[]): string {
  const total = data.reduce((a, d) => a + d.value, 0) || 1;
  let at = 0;
  const stops = data.map((d, i) => {
    const from = at;
    at += (d.value / total) * 100;
    return PIE_COLORS[i % PIE_COLORS.length] + " " + from + "% " + at + "%";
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
  const [sort, setSort] = useState<
    { field: string; direction: "ASC" | "DESC" } | null>(null);
  const [feedState, setFeedState] = useState<FeedState>(SAMPLE_STATE);
  const [loadingMore, setLoadingMore] = useState(false);
  const [retryNonce, setRetryNonce] = useState(0);
  const [moreRetryNonce, setMoreRetryNonce] = useState(0);
  const scrollRef = useRef<HTMLDivElement>(null);
  const tableWrapRef = useRef<HTMLDivElement>(null);
  const rafRef = useRef(0);
  const requestToken = useRef(0);
  const loadingMoreRef = useRef(false);
  const [scroll, setScroll] = useState(
    { top: 0, viewport: 0, tableTop: 0 });
  const sections = value.views?.pageless?.sections?.length
    ? value.views.pageless.sections
    : derivePagelessSections(value);
  const bandByKey = useMemo(
    () => new Map(value.bands.map((b) => [b.key, b])),
    [value.bands]);

  const canReal = Boolean(feed && value.dataset.sourceKey
    && value.dataset.fields.length > 0);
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
  }), [value.dataset, value.bands, parameters]);

  useEffect(() => {
    const timer = window.setTimeout(
      () => setDebouncedQuery(query.trim()), 300);
    return () => window.clearTimeout(timer);
  }, [query]);

  useEffect(() => {
    if (!canReal || !feed) {
      setFeedState(SAMPLE_STATE);
      return;
    }
    const token = ++requestToken.current;
    setFeedState((prev) => ({ ...prev, status: "loading",
      notice: null }));
    feed(value, parameters, {
      cursor: null, pageSize: PAGE_SIZE, search: debouncedQuery,
      sort, includeTotals: true,
    }).then((page) => {
      if (requestToken.current !== token) return;
      setFeedState({
        status: "real", rows: page.rows, total: page.totalCount,
        nextCursor: page.nextCursor, totals: page.totals,
        totalsTruncated: page.totalsTruncated,
        masked: new Set(page.maskedFields), notice: null,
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
  }, [canReal, feed, signature, debouncedQuery, sort, retryNonce]);

  const sampleRows = useMemo(
    () => filterSampleRows(rowCount, query, value.dataset.fields,
      (f, row) => sampleValue(f, row, value.locale)),
    [rowCount, query, value.dataset.fields]);
  const totalRows = real ? feedState.total : sampleRows.length;
  const win = computePagelessWindow(
    totalRows, scroll.top, scroll.viewport, scroll.tableTop);

  // Cursor feed is sequential: fetch the next page as the window
  // approaches the loaded prefix. A jump to the end of a huge set
  // loads pages in order (placeholder rows meanwhile).
  useEffect(() => {
    if (!real || !feed || !feedState.nextCursor
      || loadingMoreRef.current
      || win.end < feedState.rows.length - 20) {
      return;
    }
    const token = requestToken.current;
    const cursor = feedState.nextCursor;
    loadingMoreRef.current = true;
    setLoadingMore(true);
    feed(value, parameters, {
      cursor, pageSize: PAGE_SIZE,
      search: debouncedQuery, sort, includeTotals: false,
    }).then((page) => {
      if (requestToken.current !== token) return;
      // Idempotent append: a duplicate in-flight page for the
      // same cursor must not shift every later row by a page.
      setFeedState((prev) => prev.status !== "real"
        || prev.nextCursor !== cursor ? prev : {
        ...prev,
        rows: [...prev.rows, ...page.rows],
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
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [real, feed, win.end, feedState.rows.length,
    feedState.nextCursor, debouncedQuery, sort, signature,
    moreRetryNonce]);

  const measure = () => {
    const sc = scrollRef.current;
    if (!sc) return;
    const wrap = tableWrapRef.current;
    const tableTop = wrap
      ? wrap.getBoundingClientRect().top
        - sc.getBoundingClientRect().top + sc.scrollTop
      : 0;
    setScroll((prev) => (
      prev.top === sc.scrollTop && prev.viewport === sc.clientHeight
        && Math.abs(prev.tableTop - tableTop) < 1
        ? prev
        : { top: sc.scrollTop, viewport: sc.clientHeight, tableTop }));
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
  /** Cell text: real feed value (masked -> bullets) or sample. */
  const cellText = (field: DatasetField | undefined,
    rowIndex: number, format?: string) => {
    if (!real) return sv(field, rowIndex);
    if (!field) return "—";
    if (feedState.masked.has(field.key)) return "•••";
    return formatCellValue(format, field,
      feedState.rows[rowIndex]?.[field.key]);
  };

  const toggleSort = (fieldKey: string) => {
    setSort((prev) => prev?.field !== fieldKey
      ? { field: fieldKey, direction: "ASC" }
      : prev.direction === "ASC"
        ? { field: fieldKey, direction: "DESC" }
        : null);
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
    if (v == null || v === "") return null;
    const n = Number(v);
    return Number.isFinite(n) ? n : null;
  };
  const labelOf = (v: unknown): string =>
    v == null || v === "" ? "—" : String(v);
  const fmtNum = (v: number | null): string => v == null ? "—"
    : new Intl.NumberFormat("vi-VN", { maximumFractionDigits: 2 })
      .format(v);
  const exprRaw = (element: ReportElement, row = 0): unknown => {
    const expr = element.expression;
    if (!expr) return undefined;
    if (expr.kind === "FIELD" && expr.ref) {
      return real ? feedState.rows[row]?.[expr.ref]
        : elementRows[row]?.[expr.ref];
    }
    if (expr.kind === "LITERAL") return expr.value;
    if (expr.kind === "PARAMETER" && expr.ref) {
      return parameters[expr.ref];
    }
    return undefined;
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
  const pivotTable = (
    rowKey: string, colKey: string, measureKey: string,
    kind: AggregateKind, showTotals: boolean,
  ) => {
    if (elementRows.length === 0) {
      return <div className="rd-pl-muted">{t('reportPanels.pagelessNoData')}</div>;
    }
    const pivot = pivotRows(elementRows, rowKey, colKey, measureKey,
      kind, numericOf, labelOf);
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
                    {fmtNum(pivot.cell(r, c))}</td>
                ))}
                {showTotals && (
                  <td className="num"><strong>
                    {fmtNum(pivot.rowTotal(r))}</strong></td>
                )}
              </tr>
            ))}
          </tbody>
          {showTotals && (
            <tfoot><tr><td>{t('reportPanels.pagelessTotal')}</td>
              {pivot.cols.map((c) => (
                <td key={c} className="num">{fmtNum(pivot.colTotal(c))}</td>
              ))}
              <td className="num">{fmtNum(pivot.grand)}</td>
            </tr></tfoot>
          )}
        </table>
        {partialNote && <div className="rd-pl-muted">{partialNote}</div>}
      </div>
    );
  };

  const renderElement = (element: ReportElement, row = 0) => {
    switch (element.type) {
      case "TEXT":
        return (
          <div className="rd-pl-text">
            {real
              ? fillPlaceholders(element.text ?? "",
                feedState.rows[0] ?? {})
              : element.text ?? ""}
          </div>
        );
      case "RICH_TEXT":
        return <div className="rd-pl-rich">{richNodes(element.text)}</div>;
      case "SIGNATURE":
        return (
          <div className="rd-pl-signature">
            <span>{element.text ?? t('reportPanels.pagelessSigner')}</span>
            <span className="rd-pl-signature-line" />
            <strong>{labelOf(exprRaw(element, row)) === "—"
              ? "" : labelOf(exprRaw(element, row))}</strong>
          </div>
        );
      case "HYPERLINK": {
        const url = element.hyperlink?.url ?? "";
        const safe = /^https:\/\//.test(url) && !url.includes("@");
        return safe
          ? <a className="rd-pl-link" href={url} target="_blank"
              rel="noreferrer">{element.text ?? url}</a>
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
                {real && totalKey && feedState.totals[totalKey] != null
                  ? formatPagelessTotal(feedState.totals[totalKey])
                  : "—"}
              </strong>
            </div>
          );
        }
        const field = fieldOf(element.expression?.ref);
        const raw = exprRaw(element, row);
        return (
          <div className="rd-pl-field">
            <span>{field?.label ?? t('reportPanels.pagelessFieldFallback')}</span>
            <strong>{element.expression?.kind === "FIELD"
              ? cellText(field, row)
              : raw == null ? "—" : String(raw)}</strong>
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
        const data = categoryTotals(elementRows, catKey, valKey,
          numericOf, labelOf);
        if (data.length === 0) {
          return <div className="rd-pl-muted">{t('reportPanels.pagelessNoChartData')}</div>;
        }
        const scale = signedScale(data.map((d) => d.value));
        const type = element.chart?.chartType ?? "COLUMN";
        const pieNegative = data.some((d) => d.value < 0);
        return (
          <figure className="rd-pl-chart-fig">
            {element.chart?.title
              && <figcaption>{element.chart.title}</figcaption>}
            {(type === "PIE" || type === "DOUGHNUT") ? (
              <div className="rd-pl-pie-wrap">
                {pieNegative ? (
                  <div className="rd-pl-muted">
                    {t('reportPanels.pagelessPieNegative')}</div>
                ) : (
                  <div className={"rd-pl-pie"
                    + (type === "DOUGHNUT" ? " donut" : "")}
                    role="img" aria-label={element.chart?.title ?? t('reportPanels.pagelessChart')}
                    style={{ background: pieGradient(data) }} />
                )}
                <ul className="rd-pl-legend">
                  {data.map((d) => (
                    <li key={d.label}>{d.label}: {fmtNum(d.value)}</li>
                  ))}
                </ul>
              </div>
            ) : (type === "LINE" || type === "AREA") ? (
              <svg className="rd-pl-linechart" viewBox="0 0 100 40"
                preserveAspectRatio="none" role="img"
                aria-label={element.chart?.title ?? t('reportPanels.pagelessChart')}>
                <polyline fill={type === "AREA"
                    ? "var(--ds-primary-tint)" : "none"}
                  stroke="var(--ds-primary)" strokeWidth="1.5"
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
            ) : (
              <div className={"rd-pl-bars"
                + (type === "BAR" ? " horizontal" : "")} role="img"
                aria-label={element.chart?.title ?? t('reportPanels.pagelessChart')}>
                {data.map((d) => {
                  const frac = Math.abs(d.value) / scale.range;
                  const startFrac = d.value >= 0
                    ? scale.zeroFrac : scale.zeroFrac - frac;
                  return (
                  <span key={d.label} className="rd-pl-bar"
                    title={d.label + ": " + fmtNum(d.value)}>
                    <i className={d.value < 0 ? "negative" : undefined}
                      style={type === "BAR"
                        ? { width: frac * 100 + "%",
                            marginLeft: startFrac * 100 + "%" }
                        : { height: "calc((100% - 22px) * " + frac + ")",
                            bottom: "calc(22px + (100% - 22px) * "
                              + startFrac + ")" }} />
                    <small>{d.label}</small>
                  </span>
                  );
                })}
              </div>
            )}
            {partialNote
              && <div className="rd-pl-muted">{partialNote}</div>}
          </figure>
        );
      }
      case "SPARKLINE": {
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
        const value = numericOf(exprRaw(element, row));
        const pct = value == null ? 0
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
        return pivotTable(m.rowField, m.colField,
          m.valueExpression?.ref ?? "", m.aggregation, true);
      }
      case "CROSSTAB": {
        const c = element.crosstab;
        if (!c) return null;
        return pivotTable(c.rowField, c.columnField, c.measureField,
          c.aggregation, c.showTotals !== false);
      }
      case "MAP": {
        const m = element.map;
        if (!m) return null;
        if (m.regionField) {
          const data = categoryTotals(elementRows, m.regionField,
            m.valueField ?? "", m.aggregation === "COUNT"
              ? () => 1 : numericOf, labelOf);
          return (
            <ul className="rd-pl-map-list">
              {data.map((d) => (
                <li key={d.label}><span>{d.label}</span>
                  <strong>{fmtNum(d.value)}</strong></li>
              ))}
              {data.length === 0 && <li>{t('reportPanels.pagelessNoData')}</li>}
            </ul>
          );
        }
        const points = elementRows.slice(0, 50).map((r) => ({
          lat: numericOf(r[m.latitudeField ?? ""]),
          lng: numericOf(r[m.longitudeField ?? ""]),
          label: m.labelField ? labelOf(r[m.labelField]) : "",
        })).filter((p) => p.lat != null && p.lng != null);
        return (
          <ul className="rd-pl-map-list">
            {points.map((p, i) => (
              <li key={i}><span>{p.label || t('reportPanels.pagelessPoint')}</span>
                <strong>{p.lat}, {p.lng}</strong></li>
            ))}
            {points.length === 0 && <li>{t('reportPanels.pagelessNoCoords')}</li>}
          </ul>
        );
      }
      case "TOC":
        return (
          <ol className="rd-pl-toc">
            {(element.toc?.entries ?? []).map((entry, i) => (
              <li key={i} style={{
                marginLeft: ((entry.level ?? 1) - 1) * 18,
                fontWeight: (entry.level ?? 1) === 1 ? 600 : 400,
              }}>{entry.label}</li>
            ))}
          </ol>
        );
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
        const raw = exprRaw(element, row);
        return (
          <div className="rd-pl-code">
            {element.type === "QR_CODE"
              ? <QrcodeOutlined aria-hidden />
              : <BarcodeOutlined aria-hidden />}
            <span>{raw == null || raw === "" ? "—" : String(raw)}</span>
          </div>
        );
      }
      case "IMAGE": {
        const raw = exprRaw(element, row);
        return typeof raw === "string"
          && raw.startsWith("data:image/")
          ? <img className="rd-pl-img" src={raw} alt={t('reportPanels.pagelessImage')} />
          : (
            <div className="rd-pl-image">
              <PictureOutlined aria-hidden /> {t('reportPanels.pagelessImage')}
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

  const renderDetailTable = (band: ReportBand) => {
    const element = band.elements.find((e) => e.type === "TABLE");
    const table = element?.table;
    const style = tableStyleOf(table);
    const fields = allDatasetFields(value);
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
        elementRows.slice(0, 2000)));
    const leaves = layout.leaves;
    const showStt = layout.rowNumberMm > 0;
    const percents = layoutPercents(layout);
    const hasFooter = leaves.some(
      (leaf) => leaf.column.footerExpression)
      && table?.footerMode !== "NONE";
    const footerLabel = table?.footerLabel;
    const footerSpan = footerLabel?.text
      ? Math.max(1, Math.min(leaves.length,
          footerLabel.colSpan ?? 1)) : 0;
    const headerMode = table?.headerMode
      ?? (table?.repeatHeader === false ? "FIRST" : "REPEAT");
    const groupDepths = layout.spans.length
      ? Math.max(...layout.spans.map((span) => span.depth)) + 1 : 0;
    if (!leaves.length) {
      return <div className="rd-pl-muted rd-pl-empty-centre">
        {t('reportPanels.pagelessNoFields')}</div>;
    }
    const visibleIndices = real
      ? Array.from({ length: win.end - win.start },
        (_, i) => win.start + i)
      : sampleRows.slice(win.start, win.end);
    const alignClass = (leaf: typeof leaves[number]) =>
      leaf.numeric ? "num"
        : leaf.align === "CENTER" ? "center"
        : leaf.align === "RIGHT" ? "num" : undefined;
    const cellClass = (leaf: typeof leaves[number]) => [
      alignClass(leaf),
      leaf.numeric ? "rd-cell-num" : leaf.wrap ? "rd-cell-wrap"
        : "rd-cell-ellipsis",
    ].filter(Boolean).join(" ");
    const headStyle = {
      background: style.headerBackgroundColor,
      color: style.headerColor,
      fontWeight: style.headerBold ? 700 : 400,
    } as React.CSSProperties;
    const spanLeafCount = (span: typeof layout.spans[number]) =>
      leaves.filter((leaf) => leaf.page === span.page
        && leaf.xMm >= span.xMm - 0.01
        && leaf.xMm + leaf.widthMm <= span.xMm + span.widthMm + 0.01)
        .length;
    return (
      <div className="rd-pl-table-wrap" ref={tableWrapRef}>
        <table className={`rd-pl-table border-${style.borderPreset.toLowerCase()}`}
          aria-rowcount={totalRows}
          aria-busy={loadingMore || feedState.status === "loading"}
          style={{
            ["--rd-border" as string]:
              `${style.borderWidthPt}px ${style.borderStyle.toLowerCase()} ${style.borderColor}`,
            ["--rd-head-rows" as string]: groupDepths + 1,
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
          {headerMode !== "NONE" && (
          <thead>
            {Array.from({ length: groupDepths }, (_, depth) => (
              <tr key={depth} className="rd-pl-group-head">
                {showStt && depth === 0 && (
                  <th rowSpan={groupDepths} className="center"
                    style={headStyle}>
                    {table?.rowNumber?.label ?? t('reportPanels.pagelessRowNumber')}
                  </th>
                )}
                {layout.spans.filter((span) => span.depth === depth)
                  .map((span) => (
                    <th key={span.key} colSpan={spanLeafCount(span)}
                      className="center" title={span.label}
                      data-col-group={span.key}
                      style={{ ...headStyle,
                        top: depth * 33 }}>
                      {span.label}
                    </th>
                  ))}
              </tr>
            ))}
            <tr>
              {showStt && groupDepths === 0 && (
                <th className="center" style={headStyle}>
                  {table?.rowNumber?.label ?? t('reportPanels.pagelessRowNumber')}
                </th>
              )}
              {leaves.map((leaf) => {
                const field = fieldOf(
                  leaf.column.expression.ref ?? leaf.key);
                return (
                <th key={leaf.key} data-col-key={leaf.key}
                  className={[leaf.headerAlign === "CENTER" ? "center"
                    : leaf.headerAlign === "RIGHT" ? "num" : undefined,
                    leaf.headerWrap ? "rd-cell-wrap"
                      : "rd-cell-ellipsis"].filter(Boolean).join(" ")}
                  aria-sort={real && sort && sort.field === field?.key
                    ? sort.direction === "ASC"
                      ? "ascending" : "descending"
                    : undefined}
                  style={{ ...headStyle,
                    ...tableCellCss(leaf.column, "headerCell"),
                    top: groupDepths * 33,
                    textAlign: leaf.headerAlign.toLowerCase() as
                      "left" | "center" | "right" | "justify",
                    verticalAlign: leaf.verticalAlign.toLowerCase() as
                      "top" | "middle" | "bottom",
                    height: table?.rows?.header?.minHeightMm
                      ? `${table.rows.header.minHeightMm}mm` : undefined,
                    whiteSpace: leaf.headerWrap ? "normal" : undefined }}>
                  {real && field ? (
                    <button type="button" className="rd-pl-sort"
                      aria-label={t('reportPanels.pagelessSortByField', [leaf.column.label])}
                      onClick={() => toggleSort(field.key)}>
                      {leaf.column.label}
                      {sort?.field === field.key && (
                        sort.direction === "ASC"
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
            {win.topSpacer > 0 && (
              <tr data-spacer aria-hidden>
                <td colSpan={leaves.length + (showStt ? 1 : 0)}
                  className="rd-pl-spacer"
                  style={{ height: win.topSpacer }} />
              </tr>
            )}
            {visibleIndices.map((row, i) => {
              const loaded = !real || row < feedState.rows.length;
              return (
                <tr key={row} aria-rowindex={win.start + i + 1}
                  style={{
                    height: table?.rows?.detail?.minHeightMm
                      ? `${table.rows.detail.minHeightMm}mm` : undefined,
                    ...(style.zebra ? {
                    background: row % 2 === 0
                      ? style.oddRowColor : style.evenRowColor,
                  } : {}) }}>
                  {showStt && <td className="center">{row + 1}</td>}
                  {leaves.map((leaf, colIndex) => {
                    const field = fieldOf(
                      leaf.column.expression.ref ?? leaf.key);
                    const text = loaded
                      ? cellText(field, row, leaf.column.format)
                      : colIndex === 0 ? t('reportPanels.pagelessLoadingRows') : "";
                    return (
                      <td key={leaf.key} data-col-key={leaf.key}
                        className={cellClass(leaf)} title={text}
                        style={{
                          ...tableCellCss(leaf.column, "cell"),
                          verticalAlign:
                            leaf.verticalAlign.toLowerCase() as
                              "top" | "middle" | "bottom",
                        }}>
                        {text}
                      </td>
                    );
                  })}
                </tr>
              );
            })}
            {win.bottomSpacer > 0 && (
              <tr data-spacer aria-hidden>
                <td colSpan={leaves.length + (showStt ? 1 : 0)} className="rd-pl-spacer"
                  style={{ height: win.bottomSpacer }} />
              </tr>
            )}
            {totalRows === 0 && (
              <tr>
                <td colSpan={leaves.length + (showStt ? 1 : 0)} className="rd-pl-empty-cell">
                  {t('reportPanels.pagelessNoMatchingRows')}
                </td>
              </tr>
            )}
          </tbody>
          {hasFooter && (totalRows > 0 || real) && (
            <tfoot>
              <tr>
                {footerSpan > 0 ? (
                  <td data-col-key="__footer_label"
                    colSpan={footerSpan + (showStt ? 1 : 0)}
                    className={footerLabel?.align === "CENTER"
                      ? "center" : footerLabel?.align === "RIGHT"
                        ? "num" : undefined}
                    style={{
                      background: style.footerBackgroundColor,
                      fontWeight: style.footerBold ? 700 : 400,
                    }}>
                    {footerLabel?.text}
                  </td>
                ) : showStt && <td aria-hidden />}
                {leaves.slice(footerSpan).map((leaf, leafIdx) => (
                  <td key={leaf.key} data-col-key={leaf.key}
                    className={cellClass(leaf)}
                    style={{
                      background: style.footerBackgroundColor,
                      fontWeight: style.footerBold ? 700 : 400,
                      ...tableCellCss(leaf.column, "footerCell"),
                      height: table?.rows?.footer?.minHeightMm
                        ? `${table.rows.footer.minHeightMm}mm`
                        : undefined,
                    }}>
                    {leaf.column.footerExpression
                      ? real
                        ? formatCellValue(leaf.column.format,
                            fieldOf(leaf.column.expression.ref
                              ?? leaf.key),
                            feedState.totals[leaf.key])
                        : pagelessFooterValue(fields,
                          leaf.column.footerExpression, sampleRows,
                          (f, row) => sampleValue(f, row))
                      : leafIdx === 0 && footerSpan === 0
                        ? table?.footerLabel?.text ?? t('reportPanels.pagelessGrandTotal') : ""}
                  </td>
                ))}
              </tr>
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
        {feedState.notice && (
          <span className="rd-pl-notice" role="status">
            {"key" in feedState.notice
              ? t(`reportPanels.${feedState.notice.key}` as never)
              : feedState.notice.text}
            <button type="button" className="rd-pl-retry"
              onClick={() => real
                ? setMoreRetryNonce((v) => v + 1)
                : setRetryNonce((v) => v + 1)}>
              {t('reportPanels.pagelessRetry' as never)}
            </button>
          </span>
        )}
      </div>
      <div className="rd-pl-scroll" ref={scrollRef} onScroll={onScroll}
        tabIndex={0} role="region"
        aria-label={t('reportPanels.pagelessRegionLabel')}>
        <div className="rd-pl-sheet">
          {sections.filter((s) => !s.hidden).map((section) => (
            <section key={section.key} className="rd-pl-section"
              aria-label={section.title ?? section.key}>
              {section.title && (
                <h3 className="rd-pl-section-title">{section.title}</h3>
              )}
              {section.bandKeys.map((bandKey) => {
                const band = bandByKey.get(bandKey);
                if (!band) return null;
                if (band.type === "DETAIL") {
                  return (
                    <div key={band.key}>
                      {band.elements
                        .filter((e) => e.type !== "TABLE")
                        .map((e) => (
                          <div key={e.key}>{renderElement(e)}</div>
                        ))}
                      {renderDetailTable(band)}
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
                return (
                  <div key={band.key}
                    className={boundary
                      ? "rd-pl-band rd-pl-group-boundary"
                      : "rd-pl-band"}
                    data-page-break-policy={groupPolicy}>
                    {band.elements.map((e) => (
                      <div key={e.key}>{renderElement(e)}</div>
                    ))}
                  </div>
                );
              })}
            </section>
          ))}
        </div>
      </div>
    </div>
  );
}
