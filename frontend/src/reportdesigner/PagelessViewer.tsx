import { useEffect, useMemo, useRef, useState } from "react";
import { expandColumns } from "./columnLayout";
import { Input } from "antd";
import {
  ArrowDownOutlined, ArrowUpOutlined, BarcodeOutlined,
  PictureOutlined, QrcodeOutlined, SearchOutlined,
} from "@ant-design/icons";
import { derivePagelessSections, sampleValue } from "./designerModel";
import {
  computePagelessWindow, filterSampleRows, formatPagelessCell,
  formatPagelessTotal, pagelessFooterValue,
  type PagelessFeedFn,
} from "./pagelessWindow";
import { ELEMENT_LABEL } from "./designerUi";
import {
  tableStyleOf,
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
        ? { key: "pageless.noExportPermission" }
        : message ? { text: message }
          : { key: "pageless.noRealData" } });
    });
    // value identity changes on every edit; signature gates refetch.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [canReal, feed, signature, debouncedQuery, sort]);

  const sampleRows = useMemo(
    () => filterSampleRows(rowCount, query, value.dataset.fields,
      (f, row) => sampleValue(f, row)),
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
    loadingMoreRef.current = true;
    setLoadingMore(true);
    feed(value, parameters, {
      cursor: feedState.nextCursor, pageSize: PAGE_SIZE,
      search: debouncedQuery, sort, includeTotals: false,
    }).then((page) => {
      if (requestToken.current !== token) return;
      setFeedState((prev) => prev.status !== "real" ? prev : {
        ...prev,
        rows: [...prev.rows, ...page.rows],
        total: page.totalCount,
        nextCursor: page.nextCursor,
      });
    }).catch(() => {
      if (requestToken.current !== token) return;
      setFeedState((prev) => ({ ...prev, nextCursor: null,
        notice: { key: "pageless.loadMoreFailed" } }));
    }).finally(() => {
      loadingMoreRef.current = false;
      setLoadingMore(false);
    });
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [real, feed, win.end, feedState.rows.length,
    feedState.nextCursor, debouncedQuery, sort, signature]);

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
    field ? sampleValue(field, row) : "—";
  const fieldOf = (key?: string) =>
    value.dataset.fields.find((f) => f.key === key);
  /** Cell text: real feed value (masked -> bullets) or sample. */
  const cellText = (field: DatasetField | undefined,
    rowIndex: number) => {
    if (!real) return sv(field, rowIndex);
    if (!field) return "—";
    return formatPagelessCell(field,
      feedState.rows[rowIndex]?.[field.key],
      feedState.masked.has(field.key));
  };

  const toggleSort = (fieldKey: string) => {
    setSort((prev) => prev?.field !== fieldKey
      ? { field: fieldKey, direction: "ASC" }
      : prev.direction === "ASC"
        ? { field: fieldKey, direction: "DESC" }
        : null);
  };

  const renderElement = (element: ReportElement, row = 0) => {
    switch (element.type) {
      case "TEXT":
      case "RICH_TEXT":
      case "SIGNATURE":
      case "HYPERLINK":
        return <div className="rd-pl-text">{element.text ?? ""}</div>;
      case "FIELD": {
        const field = fieldOf(element.expression?.ref);
        return (
          <div className="rd-pl-field">
            <span>{field?.label ?? t('reportDesigner.panels.pageless.fieldFallback' as never)}</span>
            <strong>{cellText(field, row)}</strong>
          </div>
        );
      }
      case "LINE":
        return <hr className="rd-pl-line" />;
      case "SHAPE":
        return <div className="rd-pl-shape" aria-hidden />;
      case "PAGE_NUMBER":
        return <div className="rd-pl-muted">{t('reportDesigner.panels.pageless.noPagination' as never)}</div>;
      case "CHART":
        return (
          <div className="rd-pl-chart" role="img"
            aria-label={element.chart?.title ?? t('reportDesigner.panels.pageless.chart' as never)}>
            {[45, 70, 55, 90, 65, 80].map((h, i) => (
              <span key={i} style={{ height: `${h}%` }} />
            ))}
          </div>
        );
      case "BARCODE":
        return (
          <div className="rd-pl-code" aria-label={t('reportDesigner.panels.pageless.barcode' as never)}>
            <BarcodeOutlined aria-hidden />
            <span className="rd-barcode" aria-hidden />
          </div>
        );
      case "QR_CODE":
        return (
          <div className="rd-pl-code rd-pl-qr" aria-label={t('reportDesigner.panels.pageless.qrCode' as never)}>
            <QrcodeOutlined aria-hidden />
          </div>
        );
      case "IMAGE":
        return (
          <div className="rd-pl-image">
            <PictureOutlined aria-hidden /> {t('reportDesigner.panels.pageless.image' as never)}
          </div>
        );
      case "DATE_TIME":
        return <div className="rd-pl-muted">{t('reportDesigner.panels.pageless.sampleDateTime' as never)}</div>;
      case "CHECKBOX":
        return (
          <div className="rd-pl-field">
            <span>{element.checkbox?.label ?? t('reportDesigner.panels.pageless.checkboxFallback' as never)}</span>
            <strong>{row % 2 ? t('reportDesigner.panels.pageless.no' as never) : t('reportDesigner.panels.pageless.yes' as never)}</strong>
          </div>
        );
      case "TABLE":
        return null; // rendered as the detail table below
      case "PAGE_BREAK":
        return null; // no page concept in the scroll view
      default:
        return (
          <div className="rd-pl-placeholder">
            {ELEMENT_LABEL[element.type]}
          </div>
        );
    }
  };

  const renderDetailTable = (band: ReportBand) => {
    const table = band.elements.find((e) => e.type === "TABLE")?.table;
    const style = tableStyleOf(table);
    const showStt = table?.rowNumber?.enabled ?? false;
    const expanded = table?.columns?.length
      ? expandColumns(table.columns, value.dataset.fields).columns
          .filter((c) => c.visible !== false)
      : [];
    const columns = expanded.length
      ? expanded.map((c) => ({
        key: c.key, label: c.label, align: c.align,
        widthMm: c.width?.value,
        footerExpression: c.footerExpression,
        field: fieldOf(c.expression.ref ?? c.key),
      }))
      : value.dataset.fields.slice(0, 5).map((f) => ({
        key: f.key, label: f.label,
        align: f.type === "MONEY" || f.type === "NUMBER"
          ? "RIGHT" as const : "LEFT" as const,
        widthMm: undefined as number | undefined,
        footerExpression: undefined,
        field: f,
      }));
    const totalWidthMm = columns.reduce(
      (sum, c) => sum + (c.widthMm ?? 0), 0);
    const hasFooter = columns.some((c) => c.footerExpression);
    if (!columns.length) {
      return <div className="rd-pl-muted">{t('reportDesigner.panels.pageless.noFields' as never)}</div>;
    }
    const visibleIndices = real
      ? Array.from({ length: win.end - win.start },
        (_, i) => win.start + i)
      : sampleRows.slice(win.start, win.end);
    return (
      <div className="rd-pl-table-wrap" ref={tableWrapRef}>
        <table className={`rd-pl-table border-${style.borderPreset.toLowerCase()}`}
          aria-rowcount={totalRows}
          aria-busy={loadingMore || feedState.status === "loading"}
          style={{
            ["--rd-border" as string]:
              `${style.borderWidthPt}px ${style.borderStyle.toLowerCase()} ${style.borderColor}`,
          }}>
          {totalWidthMm > 0 && (
            <colgroup>
              {showStt && <col style={{ width: 56 }} />}
              {columns.map((c) => (
                <col key={c.key} style={{
                  width: `${((c.widthMm ?? 0) / totalWidthMm) * 100}%`,
                }} />
              ))}
            </colgroup>
          )}
          <thead>
            <tr>
              {showStt && (
                <th className="center" style={{
                  background: style.headerBackgroundColor,
                  color: style.headerColor,
                  fontWeight: style.headerBold ? 700 : 400,
                }}>{table?.rowNumber?.label ?? t('reportDesigner.panels.pageless.rowNumber' as never)}</th>
              )}
              {columns.map((c) => (
                <th key={c.key}
                  className={c.align === "RIGHT" ? "num" : undefined}
                  aria-sort={real && sort && sort.field === c.field?.key
                    ? sort.direction === "ASC"
                      ? "ascending" : "descending"
                    : undefined}
                  style={{
                    background: style.headerBackgroundColor,
                    color: style.headerColor,
                    fontWeight: style.headerBold ? 700 : 400,
                  }}>
                  {real && c.field ? (
                    <button type="button" className="rd-pl-sort"
                      aria-label={t('reportDesigner.panels.pageless.sortByField' as never, [c.label])}
                      onClick={() => toggleSort(c.field!.key)}>
                      {c.label}
                      {sort?.field === c.field.key && (
                        sort.direction === "ASC"
                          ? <ArrowUpOutlined aria-hidden />
                          : <ArrowDownOutlined aria-hidden />)}
                    </button>
                  ) : c.label}
                </th>
              ))}
            </tr>
          </thead>
          <tbody>
            {win.topSpacer > 0 && (
              <tr data-spacer aria-hidden>
                <td colSpan={columns.length + (showStt ? 1 : 0)}
                  className="rd-pl-spacer"
                  style={{ height: win.topSpacer }} />
              </tr>
            )}
            {visibleIndices.map((row, i) => {
              const loaded = !real || row < feedState.rows.length;
              return (
                <tr key={row} aria-rowindex={win.start + i + 1}
                  style={style.zebra ? {
                    background: row % 2 === 0
                      ? style.oddRowColor : style.evenRowColor,
                  } : undefined}>
                  {showStt && <td className="center">{row + 1}</td>}
                  {columns.map((c, colIndex) => (
                    <td key={c.key}
                      className={c.align === "RIGHT" ? "num" : undefined}>
                      {loaded
                        ? cellText(c.field, row)
                        : colIndex === 0 ? t('reportDesigner.panels.pageless.loadingRows' as never) : ""}
                    </td>
                  ))}
                </tr>
              );
            })}
            {win.bottomSpacer > 0 && (
              <tr data-spacer aria-hidden>
                <td colSpan={columns.length + (showStt ? 1 : 0)} className="rd-pl-spacer"
                  style={{ height: win.bottomSpacer }} />
              </tr>
            )}
            {totalRows === 0 && (
              <tr>
                <td colSpan={columns.length + (showStt ? 1 : 0)} className="rd-pl-empty-cell">
                  {t('reportDesigner.panels.pageless.noMatchingRows' as never)}
                </td>
              </tr>
            )}
          </tbody>
          {hasFooter && totalRows > 0 && (
            <tfoot>
              <tr>
                {showStt && <td aria-hidden />}
                {columns.map((c, i) => (
                  <td key={c.key}
                    className={c.align === "RIGHT" ? "num" : undefined}>
                    {c.footerExpression
                      ? real
                        ? formatPagelessTotal(
                          feedState.totals[c.key])
                        : pagelessFooterValue(value.dataset.fields,
                          c.footerExpression, sampleRows,
                          (f, row) => sampleValue(f, row))
                      : i === 0 ? t('reportDesigner.panels.pageless.grandTotal' as never) : ""}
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
    ? t('reportDesigner.panels.pageless.noFields' as never)
    : feedState.status === "loading"
      ? t('reportDesigner.panels.pageless.loadingReal' as never)
      : real
        ? t('reportDesigner.panels.pageless.realCount' as never, [num(totalRows)])
          + (feedState.rows.length < totalRows
            ? t('reportDesigner.panels.pageless.loadedCount' as never, [num(feedState.rows.length)]) : "")
          + (feedState.totalsTruncated
            ? t('reportDesigner.panels.pageless.totalsTruncated' as never) : "")
        : t('reportDesigner.panels.pageless.sampleCount' as never, [num(sampleRows.length), num(rowCount)]);

  return (
    <div className="rd-pageless" data-region="report.pageless">
      <div className="rd-pl-toolbar">
        <Input size="small" allowClear className="rd-pl-search"
          prefix={<SearchOutlined aria-hidden />}
          placeholder={canReal ? t('reportDesigner.panels.pageless.filterReal' as never) : t('reportDesigner.panels.pageless.filterSample' as never)}
          aria-label={canReal ? t('reportDesigner.panels.pageless.filterReal' as never) : t('reportDesigner.panels.pageless.filterSample' as never)}
          value={query} onChange={(e) => setQuery(e.target.value)} />
        <span className={`rd-pl-badge${real ? " real" : ""}`}>
          {real ? t('reportDesigner.panels.pageless.realData' as never) : t('reportDesigner.panels.pageless.sampleData' as never)}
        </span>
        <span className="rd-pl-count">{countLabel}</span>
        {feedState.notice && (
          <span className="rd-pl-notice" role="status">
            {"key" in feedState.notice
              ? t(`reportDesigner.panels.${feedState.notice.key}` as never)
              : feedState.notice.text}
          </span>
        )}
      </div>
      <div className="rd-pl-scroll" ref={scrollRef} onScroll={onScroll}
        tabIndex={0} role="region"
        aria-label={t('reportDesigner.panels.pageless.regionLabel' as never)}>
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
                return (
                  <div key={band.key} className="rd-pl-band">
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
