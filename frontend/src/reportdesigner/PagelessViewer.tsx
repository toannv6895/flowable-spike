import { useMemo, useState } from "react";
import { expandColumns } from "./columnLayout";
import { Input } from "antd";
import {
  BarcodeOutlined, PictureOutlined, QrcodeOutlined, SearchOutlined,
} from "@ant-design/icons";
import { derivePagelessSections, sampleValue } from "./designerModel";
import { ELEMENT_LABEL } from "./designerUi";
import {
  tableStyleOf,
  type DatasetField, type ReportBand, type ReportDefinition,
  type ReportElement,
} from "./reportTypes";

/** Pageless viewer, phase 1: the same banded definition rendered as one
 * continuous scroll (sections from `views.pageless`, derived when absent).
 * Bands are read, never mutated. Rows shown are deterministic samples
 * until the server exposes a row feed for this view; the filter below
 * exercises the runtime-filter behaviour on those samples. */

const SAMPLE_ROWS = 24;

export default function PagelessViewer({ value }: { value: ReportDefinition }) {
  const rowCount = SAMPLE_ROWS;
  const [query, setQuery] = useState("");
  const sections = value.views?.pageless?.sections?.length
    ? value.views.pageless.sections
    : derivePagelessSections(value);
  const bandByKey = useMemo(
    () => new Map(value.bands.map((b) => [b.key, b])),
    [value.bands]);

  const rows = useMemo(() => {
    const all = Array.from({ length: rowCount }, (_, i) => i);
    const q = query.trim().toLowerCase();
    if (!q) return all;
    return all.filter((i) => value.dataset.fields.some((f) =>
      sv(f, i).toLowerCase().includes(q)
      || f.label.toLowerCase().includes(q)));
  }, [rowCount, query, value.dataset.fields]);

  const sv = (field: DatasetField | undefined, row = 0) =>
    field ? sampleValue(field, row) : "—";
  const fieldOf = (key?: string) =>
    value.dataset.fields.find((f) => f.key === key);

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
            <span>{field?.label ?? "Trường"}</span>
            <strong>{sv(field, row)}</strong>
          </div>
        );
      }
      case "LINE":
        return <hr className="rd-pl-line" />;
      case "SHAPE":
        return <div className="rd-pl-shape" aria-hidden />;
      case "PAGE_NUMBER":
        return <div className="rd-pl-muted">Cuộn dài · không phân trang</div>;
      case "CHART":
        return (
          <div className="rd-pl-chart" role="img"
            aria-label={element.chart?.title ?? "Biểu đồ"}>
            {[45, 70, 55, 90, 65, 80].map((h, i) => (
              <span key={i} style={{ height: `${h}%` }} />
            ))}
          </div>
        );
      case "BARCODE":
        return (
          <div className="rd-pl-code" aria-label="Mã vạch">
            <BarcodeOutlined aria-hidden />
            <span className="rd-barcode" aria-hidden />
          </div>
        );
      case "QR_CODE":
        return (
          <div className="rd-pl-code rd-pl-qr" aria-label="Mã QR">
            <QrcodeOutlined aria-hidden />
          </div>
        );
      case "IMAGE":
        return (
          <div className="rd-pl-image">
            <PictureOutlined aria-hidden /> Ảnh
          </div>
        );
      case "DATE_TIME":
        return <div className="rd-pl-muted">05/12/2026 09:30</div>;
      case "CHECKBOX":
        return (
          <div className="rd-pl-field">
            <span>{element.checkbox?.label ?? "Ô chọn"}</span>
            <strong>{row % 2 ? "Không" : "Có"}</strong>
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
        field: fieldOf(c.expression.ref ?? c.key),
      }))
      : value.dataset.fields.slice(0, 5).map((f) => ({
        key: f.key, label: f.label,
        align: f.type === "MONEY" || f.type === "NUMBER"
          ? "RIGHT" as const : "LEFT" as const,
        field: f,
      }));
    if (!columns.length) {
      return <div className="rd-pl-muted">Chưa có trường dữ liệu</div>;
    }
    return (
      <div className="rd-pl-table-wrap">
        <table className={`rd-pl-table border-${style.borderPreset.toLowerCase()}`}
          style={{
            ["--rd-border" as string]:
              `${style.borderWidthPt}px ${style.borderStyle.toLowerCase()} ${style.borderColor}`,
          }}>
          <thead>
            <tr>
              {showStt && (
                <th className="center" style={{
                  background: style.headerBackgroundColor,
                  color: style.headerColor,
                  fontWeight: style.headerBold ? 700 : 400,
                }}>{table?.rowNumber?.label ?? "STT"}</th>
              )}
              {columns.map((c) => (
                <th key={c.key}
                  className={c.align === "RIGHT" ? "num" : undefined}
                  style={{
                    background: style.headerBackgroundColor,
                    color: style.headerColor,
                    fontWeight: style.headerBold ? 700 : 400,
                  }}>
                  {c.label}
                </th>
              ))}
            </tr>
          </thead>
          <tbody>
            {rows.map((row) => (
              <tr key={row} style={style.zebra ? {
                background: row % 2 === 0
                  ? style.oddRowColor : style.evenRowColor,
              } : undefined}>
                {showStt && <td className="center">{row + 1}</td>}
                {columns.map((c) => (
                  <td key={c.key}
                    className={c.align === "RIGHT" ? "num" : undefined}>
                    {sv(c.field, row)}
                  </td>
                ))}
              </tr>
            ))}
            {rows.length === 0 && (
              <tr>
                <td colSpan={columns.length + (showStt ? 1 : 0)} className="rd-pl-empty-cell">
                  Không có dòng khớp bộ lọc
                </td>
              </tr>
            )}
          </tbody>
        </table>
      </div>
    );
  };

  return (
    <div className="rd-pageless" data-region="report.pageless">
      <div className="rd-pl-toolbar">
        <Input size="small" allowClear className="rd-pl-search"
          prefix={<SearchOutlined aria-hidden />}
          placeholder="Lọc dòng mẫu" aria-label="Lọc dòng mẫu"
          value={query} onChange={(e) => setQuery(e.target.value)} />
        <span className="rd-pl-count">
          {rows.length}/{rowCount} dòng mẫu
        </span>
      </div>
      <div className="rd-pl-scroll">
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
