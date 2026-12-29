import { useEffect, useRef, useState } from "react";
import { Button, Input, Spin, Tooltip } from "antd";
import {
  EyeOutlined, LeftOutlined, ReloadOutlined, RightOutlined,
  SearchOutlined, WarningOutlined, ZoomInOutlined, ZoomOutOutlined,
} from "@ant-design/icons";
import { Document, Page, pdfjs } from "react-pdf";
import "react-pdf/dist/Page/AnnotationLayer.css";
import "react-pdf/dist/Page/TextLayer.css";
import { t, useLocale } from "../i18n";
import { thumbWindow } from "./previewThumbs";

/**
 * Real PDF preview (server-rendered, same renderer as export) through
 * the pinned react-pdf/pdfjs already in the bundle; this module is
 * lazy-loaded by the designer so the PDF engine stays out of the
 * design-time bundle. Worker is self-hosted from the pinned package.
 */
pdfjs.GlobalWorkerOptions.workerSrc = new URL(
  "pdfjs-dist/build/pdf.worker.min.mjs", import.meta.url,
).toString();

type PdfDoc = {
  numPages: number;
  getPage: (n: number) => Promise<{
    getTextContent: () => Promise<{ items: { str?: string }[] }>;
  }>;
};

const ZOOMS = [0.6, 0.8, 1, 1.25, 1.5, 2];

export default function PreviewPane({
  url, loading, error, onRetry, columnHeaders,
}: {
  url: string | null;
  loading: boolean;
  error: string | null;
  onRetry: () => void;
  /** R12 minor (qa-r7): the PDF text layer fragments wide-table
   * headers into per-line spans (and innerText skips it), so the
   * preview DOM carried no readable header text although the PDF
   * is complete. The designer passes the authored column labels;
   * they render as a screen-reader list beside the page. */
  columnHeaders?: string[];
}) {
  useLocale();
  const [numPages, setNumPages] = useState(0);
  const [page, setPage] = useState(1);
  const [zoomIndex, setZoomIndex] = useState(2);
  const [query, setQuery] = useState("");
  const [matches, setMatches] = useState<number[]>([]);
  const [failed, setFailed] = useState(false);
  const [boxWidth, setBoxWidth] = useState(0);
  const docRef = useRef<PdfDoc | null>(null);
  const boxRef = useRef<HTMLDivElement>(null);
  const thumbsRef = useRef<HTMLDivElement>(null);
  const [thumbScroll, setThumbScroll] = useState(
    { top: 0, viewport: 0 });

  useEffect(() => {
    setNumPages(0);
    // S11: keep the reader position across preview refreshes;
    // onLoadSuccess clamps to the new page count.
    setMatches([]);
    setFailed(false);
    docRef.current = null;
  }, [url]);

  useEffect(() => {
    const box = boxRef.current;
    if (!box) return undefined;
    const observer = new ResizeObserver(() => setBoxWidth(box.clientWidth));
    observer.observe(box);
    return () => observer.disconnect();
  }, []);

  const search = async (text: string) => {
    setQuery(text);
    const doc = docRef.current;
    if (!doc || text.trim().length < 2) {
      setMatches([]);
      return;
    }
    const needle = text.trim().toLowerCase();
    const found: number[] = [];
    for (let n = 1; n <= doc.numPages; n += 1) {
      const pdfPage = await doc.getPage(n);
      const content = await pdfPage.getTextContent();
      const haystack = content.items.map((i) => i.str ?? "").join(" ")
        .toLowerCase();
      if (haystack.includes(needle)) found.push(n);
    }
    setMatches(found);
    if (found.length > 0) setPage(found[0]);
  };

  const zoom = ZOOMS[zoomIndex];
  const pageWidth = boxWidth > 0
    ? Math.max(320, Math.floor((boxWidth - 48) * zoom)) : undefined;

  if (loading) {
    return (
      <div className="rd-preview">
        <div className="rd-preview-skeleton" aria-label={t('reportPanels.previewCreating')}>
          <Spin size="large" />
          <span>{t('reportPanels.previewCreating')}</span>
        </div>
      </div>
    );
  }
  if (error || failed) {
    return (
      <div className="rd-preview">
        <div className="rd-empty rd-preview-empty" role="alert">
          <WarningOutlined aria-hidden />
          <span>{error ?? t('reportPanels.previewOpenFailed')}</span>
          <Button size="small" type="primary"
            icon={<ReloadOutlined aria-hidden />} onClick={onRetry}>
            {t('reportPanels.previewRetry')}
          </Button>
        </div>
      </div>
    );
  }
  if (!url) {
    return (
      <div className="rd-preview">
        <div className="rd-empty rd-preview-empty">
          <EyeOutlined aria-hidden />
          <span>{t('reportPanels.previewNone')}</span>
          <Button size="small" type="primary" onClick={onRetry}>
            {t('reportPanels.previewAction')}
          </Button>
        </div>
      </div>
    );
  }

  const iconBtn = (label: string, icon: React.ReactNode,
    onClick: () => void, disabled = false) => (
    <Tooltip title={label}>
      <Button type="text" size="small" aria-label={label} title={label}
        className="rd-icon-btn" icon={icon} disabled={disabled}
        onClick={onClick} />
    </Tooltip>
  );

  return (
    <div className="rd-preview-wrap">
      {!!columnHeaders?.length && (
        <div className="rd-sr-only" role="note"
          aria-label={t('reportTable.columns')}>
          {columnHeaders.map((header, i) => (
            <span key={`${i}-${header}`} title={header}
              aria-label={header} data-header-label={header}>
              {header}
            </span>
          ))}
        </div>
      )}
      <div className="rd-preview-bar">
        {iconBtn(t('reportPanels.previewPrevPage'), <LeftOutlined aria-hidden />,
          () => setPage((p) => Math.max(1, p - 1)), page <= 1)}
        <span className="rd-preview-page" aria-live="polite">
          {numPages ? `${page} / ${numPages}` : "…"}
        </span>
        {iconBtn(t('reportPanels.previewNextPage'), <RightOutlined aria-hidden />,
          () => setPage((p) => Math.min(numPages, p + 1)),
          page >= numPages)}
        <span className="rd-divider" aria-hidden />
        {iconBtn(t('reportPanels.previewZoomOut'), <ZoomOutOutlined aria-hidden />,
          () => setZoomIndex((i) => Math.max(0, i - 1)), zoomIndex === 0)}
        <button type="button" className="rd-zoom" title={t('reportPanels.previewFitWidth')}
          onClick={() => setZoomIndex(2)}>
          {Math.round(zoom * 100)}%
        </button>
        {iconBtn(t('reportPanels.previewZoomIn'), <ZoomInOutlined aria-hidden />,
          () => setZoomIndex((i) => Math.min(ZOOMS.length - 1, i + 1)),
          zoomIndex === ZOOMS.length - 1)}
        <span className="rd-divider" aria-hidden />
        <Input size="small" allowClear className="rd-preview-search"
          prefix={<SearchOutlined aria-hidden />}
          placeholder={t('reportPanels.previewSearch')} aria-label={t('reportPanels.previewSearch')}
          value={query} onChange={(e) => void search(e.target.value)} />
        {query.trim().length >= 2 && (
          <span className="rd-preview-matches" aria-live="polite">
            {matches.length ? t('reportPanels.previewMatchPages', [matches.length])
              : t('reportPanels.previewNoMatch')}
          </span>
        )}
        <span className="rd-grow" />
        {iconBtn(t('reportPanels.previewReload'), <ReloadOutlined aria-hidden />,
          onRetry)}
      </div>
      <Document file={url} suspense={false}
        loading={<div className="rd-preview"><Spin size="large" /></div>}
        error={(
          <div className="rd-preview">
            <div className="rd-empty rd-preview-empty" role="alert">
              <WarningOutlined aria-hidden />
              <span>{t('reportPanels.previewOpenFailed')}</span>
            </div>
          </div>
        )}
        onLoadSuccess={(doc) => {
          docRef.current = doc as unknown as PdfDoc;
          setNumPages(doc.numPages);
          setPage((p) => Math.min(Math.max(1, p), doc.numPages));
        }}
        onLoadError={() => setFailed(true)}>
        <div className="rd-preview-body">
          {numPages > 1 && (() => {
            // S11 virtualized thumbnails: only the window
            // around scroll/current page mounts a pdf canvas.
            const win = thumbWindow(numPages, page,
              thumbScroll.top, thumbScroll.viewport);
            const pages = Array.from(
              { length: Math.max(0, win.end - win.start + 1) },
              (_, i) => win.start + i);
            return (
            <div className="rd-thumbs" ref={thumbsRef}
              aria-label={t('reportPanels.previewPages')}
              data-thumb-window={`${win.start}-${win.end}`}
              onScroll={(e) => setThumbScroll({
                top: e.currentTarget.scrollTop,
                viewport: e.currentTarget.clientHeight,
              })}>
              {win.topSpacer > 0 && (
                <div aria-hidden style={{
                  height: win.topSpacer, flex: "none" }} />
              )}
              {pages.map((n) => (
                <button key={n} type="button"
                  className={`rd-thumb${n === page ? " active" : ""}`}
                  aria-label={t('reportPanels.previewPageN', [n])} aria-current={n === page}
                  onClick={() => setPage(n)}>
                  <Page pageNumber={n} width={92} suspense={false}
                    renderAnnotationLayer={false} renderTextLayer={false} />
                  <span>{n}</span>
                </button>
              ))}
              {win.bottomSpacer > 0 && (
                <div aria-hidden style={{
                  height: win.bottomSpacer, flex: "none" }} />
              )}
            </div>
            );
          })()}
          <div className="rd-preview-scroll" ref={boxRef}>
            {numPages > 0 && (
              <div className="rd-preview-sheet">
                <Page pageNumber={page} width={pageWidth} suspense={false}
                  renderAnnotationLayer={false} renderTextLayer
                  customTextRenderer={query.trim().length >= 2
                    ? ({ str }) => {
                      const needle = query.trim();
                      const index = str.toLowerCase()
                        .indexOf(needle.toLowerCase());
                      if (index < 0) return str;
                      return `${str.slice(0, index)}<mark>`
                        + `${str.slice(index, index + needle.length)}</mark>`
                        + str.slice(index + needle.length);
                    } : undefined} />
              </div>
            )}
          </div>
        </div>
      </Document>
    </div>
  );
}
