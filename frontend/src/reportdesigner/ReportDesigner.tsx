import { lazy, Suspense, useEffect, useMemo, useRef, useState } from "react";
import {
  Button, Dropdown, Input, InputNumber, Segmented, Select, Tooltip,
} from "antd";
import {
  AlignCenterOutlined, AlignLeftOutlined, AlignRightOutlined,
  BorderOutlined, CalendarOutlined, CheckOutlined, DatabaseOutlined,
  DeleteOutlined, DownloadOutlined, EyeOutlined, FontSizeOutlined,
  HolderOutlined, LockOutlined, MinusOutlined, NumberOutlined,
  PrinterOutlined,
  BarChartOutlined, BarcodeOutlined, PictureOutlined, QrcodeOutlined,
  RedoOutlined, SaveOutlined, SearchOutlined, TableOutlined,
  UndoOutlined, WarningOutlined, ZoomInOutlined, ZoomOutOutlined,
} from "@ant-design/icons";
import {
  addElement, defaultElement, moveElement, removeElement,
  updateElement, validateLocal,
} from "./designerModel";
import {
  mm, PAGE_MM, printableWidthMm,
  type ElementType, type ReportBand, type ReportDefinition,
  type ReportElement,
} from "./reportTypes";
import "./reportDesigner.css";

// Preview renders the server PDF through pdf.js (adopted react-pdf
// adapter) instead of an iframe: headless/embedded shells without a
// PDF plugin showed a blank page with no state.
const PdfViewerAdapter = lazy(
  () => import("../components/pdf/PdfViewerAdapter"));

/**
 * Report designer (desktop): palette | A4 band canvas | properties,
 * preview is the server-rendered PDF. Edits the canonical schema only;
 * dataset resolution, RBAC and audit stay server-side. Dashboard
 * (Tổng quan) is a separate interactive surface, not this designer.
 */

const BASE_PX_PER_MM = 3.43; // 100% = A4 sheet 720px wide

const BAND_LABEL: Record<string, string> = {
  TITLE: "Tiêu đề",
  PAGE_HEADER: "Đầu trang",
  GROUP_HEADER: "Đầu nhóm",
  DETAIL: "Chi tiết",
  GROUP_FOOTER: "Cuối nhóm",
  SUMMARY: "Tổng kết",
  PAGE_FOOTER: "Chân trang",
  NO_DATA: "Không có dữ liệu",
};

const PALETTE: { type: ElementType; label: string; icon: React.ReactNode }[] = [
  { type: "TEXT", label: "Nhãn chữ", icon: <FontSizeOutlined aria-hidden /> },
  { type: "FIELD", label: "Trường", icon: <DatabaseOutlined aria-hidden /> },
  { type: "TABLE", label: "Bảng", icon: <TableOutlined aria-hidden /> },
  { type: "LINE", label: "Đường kẻ", icon: <MinusOutlined aria-hidden /> },
  { type: "PAGE_NUMBER", label: "Số trang", icon: <NumberOutlined aria-hidden /> },
  { type: "CHART", label: "Biểu đồ", icon: <BarChartOutlined aria-hidden /> },
  { type: "BARCODE", label: "Mã vạch", icon: <BarcodeOutlined aria-hidden /> },
  { type: "QR_CODE", label: "Mã QR", icon: <QrcodeOutlined aria-hidden /> },
  { type: "IMAGE", label: "Ảnh", icon: <PictureOutlined aria-hidden /> },
  { type: "SHAPE", label: "Khung", icon: <BorderOutlined aria-hidden /> },
];

const FIELD_TYPE_LABEL: Record<string, string> = {
  STRING: "Chữ", NUMBER: "Số", MONEY: "Tiền", BOOLEAN: "Đúng/Sai",
  DATE: "Ngày", DATETIME: "Ngày giờ", IMAGE_REF: "Ảnh",
};

const FORMAT_PRESETS = [
  { value: "", label: "Mặc định" },
  { value: "#,##0", label: "1.234.567" },
  { value: "#,##0.00", label: "1.234.567,00" },
  { value: "dd/MM/yyyy", label: "31/12/2026" },
  { value: "dd/MM/yyyy HH:mm", label: "31/12/2026 14:30" },
];

export type ReportExportFormat = "PDF" | "XLSX" | "DOCX";

export type ReportDesignerProps = {
  value: ReportDefinition;
  onChange: (next: ReportDefinition) => void;
  onPreview?: (def: ReportDefinition) => void;
  onPrint?: (def: ReportDefinition) => void;
  onExport?: (def: ReportDefinition, format: ReportExportFormat) => void;
  onSave?: (def: ReportDefinition) => void;
  dirty?: boolean;
  saving?: boolean;
  readOnly?: boolean;
  previewUrl?: string | null;
  previewLoading?: boolean;
  previewError?: string | null;
  dataSources?: { key: string; label: string }[];
  onDataSourceChange?: (sourceKey: string) => void;
};

type Selection = { bandKey: string; elementKey?: string } | null;
type Mode = "design" | "preview";
type PropTab = "content" | "layout" | "format";

export default function ReportDesigner({
  value, onChange, onPreview, onPrint, onExport, onSave,
  dirty = false, saving = false, readOnly = false,
  previewUrl = null, previewLoading = false, previewError = null,
  dataSources = [], onDataSourceChange,
}: ReportDesignerProps) {
  const [mode, setMode] = useState<Mode>("design");
  const [selection, setSelection] = useState<Selection>(null);
  const [propTab, setPropTab] = useState<PropTab>("content");
  const [zoom, setZoom] = useState(1);
  const [grid, setGrid] = useState(true);
  const [snap, setSnap] = useState(true);
  const [fieldQuery, setFieldQuery] = useState("");
  const [exportFormat, setExportFormat] =
    useState<ReportExportFormat>("PDF");
  const [undoStack, setUndoStack] = useState<ReportDefinition[]>([]);
  const [redoStack, setRedoStack] = useState<ReportDefinition[]>([]);
  const dragRef = useRef<{
    bandKey: string; elementKey: string;
    startX: number; startY: number; origX: number; origY: number;
    before: ReportDefinition;
  } | null>(null);

  const issues = useMemo(() => validateLocal(value), [value]);
  const printable = printableWidthMm(value);
  const [pageWmm, pageHmm] = PAGE_MM[value.page.size] ?? PAGE_MM.A4;
  const sheetWmm = value.page.orientation === "LANDSCAPE" ? pageHmm : pageWmm;
  const pxPerMm = BASE_PX_PER_MM * zoom;
  const sheetW = sheetWmm * pxPerMm;
  const marginL = value.page.margins.left.value * pxPerMm;
  const marginR = value.page.margins.right.value * pxPerMm;

  const selectedBand: ReportBand | undefined = selection
    ? value.bands.find((b) => b.key === selection.bandKey) : undefined;
  const selected: ReportElement | undefined = selection?.elementKey
    ? selectedBand?.elements.find((e) => e.key === selection.elementKey)
    : undefined;
  const activeBandKey = selection?.bandKey
    ?? value.bands.find((b) => b.type === "DETAIL")?.key
    ?? value.bands[0]?.key;

  const emit = (next: ReportDefinition, history = true) => {
    if (readOnly) return;
    if (history) {
      setUndoStack((s) => [...s.slice(-49), value]);
      setRedoStack([]);
    }
    onChange(next);
  };

  const undo = () => {
    const prev = undoStack[undoStack.length - 1];
    if (!prev) return;
    setUndoStack((s) => s.slice(0, -1));
    setRedoStack((s) => [...s, value]);
    onChange(prev);
  };
  const redo = () => {
    const next = redoStack[redoStack.length - 1];
    if (!next) return;
    setRedoStack((s) => s.slice(0, -1));
    setUndoStack((s) => [...s, value]);
    onChange(next);
  };

  const addToBand = (bandKey: string, type: ElementType,
    fieldKey?: string) => {
    const element = defaultElement(
      type, value, fieldKey ?? value.dataset.fields[0]?.key);
    emit(addElement(value, bandKey, element));
    setSelection({ bandKey, elementKey: element.key });
    setPropTab("content");
  };

  const patchSelected = (patch: Partial<ReportElement>) => {
    if (!selection?.elementKey) return;
    emit(updateElement(value, selection.bandKey, selection.elementKey, patch));
  };

  const deleteSelected = () => {
    if (!selection?.elementKey) return;
    emit(removeElement(value, selection.bandKey, selection.elementKey));
    setSelection({ bandKey: selection.bandKey });
  };

  const alignSelected = (where: "left" | "center" | "right") => {
    if (!selected) return;
    const x = where === "left" ? 0
      : where === "right" ? printable - selected.width.value
        : (printable - selected.width.value) / 2;
    patchSelected({ x: mm(Math.round(x * 10) / 10) });
  };

  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      const target = e.target as HTMLElement;
      if (target.tagName === "INPUT" || target.tagName === "TEXTAREA"
        || target.isContentEditable) return;
      if ((e.key === "Delete" || e.key === "Backspace") && selected) {
        e.preventDefault();
        deleteSelected();
      }
      if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === "z") {
        e.preventDefault();
        if (e.shiftKey) redo(); else undo();
      }
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  });

  const switchMode = (next: Mode) => {
    setMode(next);
    if (next === "preview") onPreview?.(value);
  };

  const fields = value.dataset.fields.filter((f) =>
    !fieldQuery
    || f.label.toLowerCase().includes(fieldQuery.toLowerCase())
    || f.key.toLowerCase().includes(fieldQuery.toLowerCase()));

  const elementLabel = (element: ReportElement): string => {
    if (element.type === "TEXT") return element.text ?? "Nhãn";
    if (element.type === "FIELD") {
      const field = value.dataset.fields.find(
        (f) => f.key === element.expression?.ref);
      return field?.label ?? "Trường dữ liệu";
    }
    if (element.type === "TABLE") return "Bảng dữ liệu";
    if (element.type === "PAGE_NUMBER") return "Số trang";
    if (element.type === "LINE") return "Đường kẻ";
    if (element.type === "CHART") return element.chart?.title ?? "Biểu đồ";
    if (element.type === "BARCODE") return "Mã vạch";
    if (element.type === "QR_CODE") return "Mã QR";
    if (element.type === "IMAGE") return "Ảnh";
    if (element.type === "SHAPE") return "Khung";
    if (element.type === "SIGNATURE") return element.text ?? "Ký tên";
    return element.type;
  };

  const sampleValue = (fieldKey: string, seed = 1): string => {
    const field = value.dataset.fields.find((f) => f.key === fieldKey);
    switch (field?.type) {
      case "MONEY": return seed === 1 ? "1.250.000" : "2.480.000";
      case "NUMBER": return seed === 1 ? "12" : "8";
      case "DATE": return "31/12/2026";
      case "DATETIME": return "31/12/2026 14:30";
      case "BOOLEAN": return "Có";
      default: return seed === 1 ? "Mẫu một" : "Mẫu hai";
    }
  };

  const renderElementBody = (element: ReportElement) => {
    if (element.type === "LINE") return <span className="rd-line" />;
    if (element.type === "PAGE_NUMBER") return <>Trang 1</>;
    if (element.type === "FIELD") {
      return (
        <span className="rd-field-chip">
          <DatabaseOutlined aria-hidden />
          {elementLabel(element)}
        </span>
      );
    }
    if (element.type === "TABLE" && element.table) {
      const total = element.table.columns.reduce(
        (s, c) => s + c.width.value, 0) || 1;
      return (
        <span className="rd-table">
          <span className="rd-table-row rd-table-head">
            {element.table.columns.map((c) => (
              <span key={c.key} style={{ width: `${(c.width.value / total) * 100}%` }}>
                {c.label}
              </span>
            ))}
          </span>
          {[0, 1].map((row) => (
            <span key={row} className="rd-table-row">
              {element.table!.columns.map((c) => (
                <span key={c.key}
                  style={{ width: `${(c.width.value / total) * 100}%` }}>
                  {row === 0 ? sampleValue(c.key) : sampleValue(c.key, 2)}
                </span>
              ))}
            </span>
          ))}
        </span>
      );
    }
    if (element.type === "CHART") {
      return (
        <span className="rd-chart" aria-hidden>
          {[45, 70, 55, 90, 65].map((h, i) => (
            <span key={i} style={{ height: `${h}%` }} />
          ))}
        </span>
      );
    }
    if (element.type === "BARCODE") {
      return <span className="rd-barcode" aria-hidden />;
    }
    if (element.type === "QR_CODE") {
      return <span className="rd-qr" aria-hidden><QrcodeOutlined /></span>;
    }
    if (element.type === "IMAGE") {
      return (
        <span className="rd-image" aria-hidden>
          <PictureOutlined /> Ảnh
        </span>
      );
    }
    return <>{elementLabel(element)}</>;
  };

  const iconBtn = (
    label: string, icon: React.ReactNode, onClick: () => void,
    opts: { disabled?: boolean; active?: boolean } = {},
  ) => (
    <Tooltip title={label}>
      <Button type="text" size="small" aria-label={label} title={label}
        className={`rd-icon-btn${opts.active ? " active" : ""}`}
        icon={icon} disabled={opts.disabled || readOnly} onClick={onClick} />
    </Tooltip>
  );

  return (
    <div className="rd-root" data-region="report.designer">
      {/* Toolbar */}
      <div className="rd-toolbar">
        <div className="rd-toolbar-group rd-toolbar-title">
          <strong title={value.name}>{value.name}</strong>
          <span className={`rd-save-state${dirty ? " dirty" : ""}`}>
            <span className="rd-dot" aria-hidden />
            {saving ? "Đang lưu" : dirty ? "Chưa lưu" : "Đã lưu"}
          </span>
        </div>
        <div className="rd-toolbar-group">
          <Segmented size="small" value={mode}
            onChange={(v) => switchMode(v as Mode)}
            options={[
              { value: "design", label: "Thiết kế" },
              { value: "preview", label: "Xem trước" },
            ]} />
          <span className="rd-divider" aria-hidden />
          {iconBtn("Hoàn tác", <UndoOutlined aria-hidden />, undo,
            { disabled: undoStack.length === 0 })}
          {iconBtn("Làm lại", <RedoOutlined aria-hidden />, redo,
            { disabled: redoStack.length === 0 })}
          <span className="rd-divider" aria-hidden />
          {iconBtn("Căn trái", <AlignLeftOutlined aria-hidden />,
            () => alignSelected("left"), { disabled: !selected })}
          {iconBtn("Căn giữa", <AlignCenterOutlined aria-hidden />,
            () => alignSelected("center"), { disabled: !selected })}
          {iconBtn("Căn phải", <AlignRightOutlined aria-hidden />,
            () => alignSelected("right"), { disabled: !selected })}
          <span className="rd-divider" aria-hidden />
          {iconBtn("Lưới", <BorderOutlined aria-hidden />,
            () => setGrid((v) => !v), { active: grid })}
          {iconBtn("Bắt điểm 1 mm", <HolderOutlined aria-hidden />,
            () => setSnap((v) => !v), { active: snap })}
        </div>
        <div className="rd-toolbar-group">
          {iconBtn("Thu nhỏ", <ZoomOutOutlined aria-hidden />,
            () => setZoom((z) => Math.max(0.6, Math.round((z - 0.1) * 10) / 10)))}
          <button type="button" className="rd-zoom" title="Vừa trang"
            onClick={() => setZoom(1)}>
            {Math.round(zoom * 100)}%
          </button>
          {iconBtn("Phóng to", <ZoomInOutlined aria-hidden />,
            () => setZoom((z) => Math.min(1.6, Math.round((z + 0.1) * 10) / 10)))}
          {onPrint && (
            <Button size="small" icon={<PrinterOutlined aria-hidden />}
              onClick={() => onPrint(value)}>
              In
            </Button>
          )}
          <Dropdown menu={{
            items: (["PDF", "XLSX", "DOCX"] as ReportExportFormat[])
              .map((f) => ({
                key: f,
                label: f === "PDF" ? "PDF" : f === "XLSX" ? "Excel" : "Word",
                onClick: () => onExport?.(value, f),
              })),
          }}>
            <Button size="small" icon={<DownloadOutlined aria-hidden />}>
              Xuất
            </Button>
          </Dropdown>
          {onSave && (
            <Button size="small" type="primary" loading={saving}
              disabled={!dirty || readOnly}
              icon={dirty
                ? <SaveOutlined aria-hidden />
                : <CheckOutlined aria-hidden />}
              onClick={() => onSave(value)}>
              Lưu
            </Button>
          )}
        </div>
      </div>

      <div className={`rd-workspace${mode === "preview" ? " preview" : ""}`}>
        {/* Palette */}
        {mode === "design" && (
          <aside className="rd-panel rd-palette" aria-label="Phần tử">
            <div className="rd-panel-head">Phần tử</div>
            <div className="rd-palette-grid">
              {PALETTE.map((item) => (
                <button key={item.type} type="button" draggable={!readOnly}
                  className="rd-tile" disabled={readOnly}
                  title={`Thêm ${item.label.toLowerCase()} vào dải đang chọn`}
                  onDragStart={(e) => e.dataTransfer.setData(
                    "text/report-element", item.type)}
                  onClick={() => activeBandKey
                    && addToBand(activeBandKey, item.type)}>
                  <span className="rd-tile-icon">{item.icon}</span>
                  <span>{item.label}</span>
                </button>
              ))}
            </div>
            <div className="rd-panel-head rd-panel-head-sub">Dữ liệu</div>
            <div className="rd-source">
              {dataSources.length > 0 ? (
                <Select size="small" showSearch className="rd-source-select"
                  aria-label="Nguồn dữ liệu"
                  placeholder="Chọn nguồn dữ liệu"
                  value={value.dataset.sourceKey || undefined}
                  options={dataSources.map((s) => ({
                    value: s.key, label: s.label,
                  }))}
                  onChange={(key) => {
                    emit({
                      ...value,
                      dataset: { ...value.dataset, sourceKey: key },
                    });
                    onDataSourceChange?.(key);
                  }} />
              ) : (
                <Input size="small" aria-label="Nguồn dữ liệu"
                  placeholder="Mã nguồn dữ liệu"
                  value={value.dataset.sourceKey}
                  onChange={(e) => emit({
                    ...value,
                    dataset: { ...value.dataset, sourceKey: e.target.value },
                  }, false)} />
              )}
            </div>
            {value.dataset.fields.length > 8 && (
              <div className="rd-field-search">
                <Input size="small" allowClear
                  prefix={<SearchOutlined aria-hidden />}
                  placeholder="Tìm trường" aria-label="Tìm trường"
                  value={fieldQuery}
                  onChange={(e) => setFieldQuery(e.target.value)} />
              </div>
            )}
            <div className="rd-fields">
              {fields.length === 0 ? (
                <div className="rd-empty">
                  <DatabaseOutlined aria-hidden />
                  <span>Chưa có trường dữ liệu</span>
                </div>
              ) : fields.map((field) => (
                <div key={field.key} className="rd-field" draggable={!readOnly}
                  title="Kéo vào dải trên trang"
                  onDragStart={(e) => e.dataTransfer.setData(
                    "text/report-field", field.key)}
                  onDoubleClick={() => activeBandKey
                    && addToBand(activeBandKey, "FIELD", field.key)}>
                  <HolderOutlined aria-hidden className="rd-grip" />
                  {field.type === "DATE" || field.type === "DATETIME"
                    ? <CalendarOutlined aria-hidden />
                    : <DatabaseOutlined aria-hidden />}
                  <span className="rd-field-name">{field.label}</span>
                  {field.sensitive && (
                    <LockOutlined aria-label="Trường nhạy cảm"
                      className="rd-sensitive" />
                  )}
                  <span className="rd-field-type">
                    {FIELD_TYPE_LABEL[field.type] ?? field.type}
                  </span>
                </div>
              ))}
            </div>
          </aside>
        )}

        {/* Canvas / preview */}
        <section className="rd-canvas" aria-label="Trang báo cáo"
          onPointerDown={(e) => {
            if (e.target === e.currentTarget) setSelection(null);
          }}>
          {mode === "preview" ? (
            <div className="rd-preview">
              {previewLoading ? (
                <div className="rd-preview-skeleton" aria-label="Đang tạo bản xem trước" />
              ) : previewError ? (
                <div className="rd-empty rd-preview-empty" role="alert">
                  <WarningOutlined aria-hidden />
                  <span>{previewError}</span>
                  <Button size="small" type="primary"
                    onClick={() => onPreview?.(value)}>
                    Thử lại
                  </Button>
                </div>
              ) : previewUrl ? (
                <div className="rd-preview-frame">
                  <Suspense fallback={
                    <div className="rd-preview-skeleton"
                      aria-label="Đang tạo bản xem trước" />}>
                    <PdfViewerAdapter src={previewUrl} height={640}
                      toolbar initialPage={1}
                      label="Xem trước báo cáo" />
                  </Suspense>
                </div>
              ) : (
                <div className="rd-empty rd-preview-empty">
                  <EyeOutlined aria-hidden />
                  <span>Chưa có bản xem trước</span>
                  <Button size="small" type="primary"
                    onClick={() => onPreview?.(value)}>
                    Xem trước
                  </Button>
                </div>
              )}
            </div>
          ) : (
            <div className="rd-sheet-wrap"
              style={{ width: sheetW + 96 }}>
              <div className="rd-ruler" style={{ width: sheetW, marginLeft: 88 }}
                aria-hidden>
                {Array.from({ length: Math.floor(sheetWmm / 50) + 1 },
                  (_, i) => (
                    <span key={i} style={{ left: i * 50 * pxPerMm }}>
                      {i * 50}
                    </span>
                  ))}
              </div>
              <div className="rd-sheet" style={{ width: sheetW }}>
                <div className="rd-printable"
                  style={{
                    marginLeft: marginL, marginRight: marginR,
                    backgroundSize: grid
                      ? `${10 * pxPerMm}px ${10 * pxPerMm}px` : undefined,
                  }}
                  data-grid={grid || undefined}>
                  {value.bands.map((band) => {
                    const isBandSelected = selection?.bandKey === band.key
                      && !selection.elementKey;
                    const bandH = Math.max(40, band.height.value * pxPerMm);
                    return (
                      <div key={band.key} data-band={band.key}
                        className={`rd-band${isBandSelected ? " selected" : ""}${band.type === "PAGE_FOOTER" ? " footer" : ""}`}
                        style={{ height: bandH }}
                        onPointerDown={() =>
                          setSelection({ bandKey: band.key })}
                        onDragOver={(e) => e.preventDefault()}
                        onDrop={(e) => {
                          const fieldKey = e.dataTransfer.getData(
                            "text/report-field");
                          const type = e.dataTransfer.getData(
                            "text/report-element") as ElementType;
                          if (fieldKey) addToBand(band.key, "FIELD", fieldKey);
                          else if (type) addToBand(band.key, type);
                        }}>
                        <button type="button" className="rd-band-label"
                          title={`${BAND_LABEL[band.type] ?? band.type} · ${band.height.value} mm`}
                          onClick={() => setSelection({ bandKey: band.key })}>
                          <span>{BAND_LABEL[band.type] ?? band.type}</span>
                          <small>{band.height.value} mm</small>
                        </button>
                        {band.elements.length === 0 && (
                          <span className="rd-band-empty" aria-hidden>
                            Kéo phần tử vào đây
                          </span>
                        )}
                        {band.elements.map((element) => {
                          const isSelected = selection?.bandKey === band.key
                            && selection.elementKey === element.key;
                          return (
                            <div key={element.key} data-element={element.key}
                              role="button" tabIndex={0}
                              aria-label={elementLabel(element)}
                              className={`rd-element type-${element.type.toLowerCase()}${isSelected ? " selected" : ""}`}
                              style={{
                                left: element.x.value * pxPerMm,
                                top: element.y.value * pxPerMm,
                                width: element.width.value * pxPerMm,
                                height: Math.max(18,
                                  element.height.value * pxPerMm),
                              }}
                              onPointerDown={(e) => {
                                e.stopPropagation();
                                setSelection({
                                  bandKey: band.key,
                                  elementKey: element.key,
                                });
                                if (readOnly) return;
                                dragRef.current = {
                                  bandKey: band.key,
                                  elementKey: element.key,
                                  startX: e.clientX, startY: e.clientY,
                                  origX: element.x.value,
                                  origY: element.y.value,
                                  before: value,
                                };
                                (e.currentTarget as HTMLElement)
                                  .setPointerCapture(e.pointerId);
                              }}
                              onPointerMove={(e) => {
                                const drag = dragRef.current;
                                if (!drag
                                  || drag.elementKey !== element.key) return;
                                let x = drag.origX
                                  + (e.clientX - drag.startX) / pxPerMm;
                                let y = drag.origY
                                  + (e.clientY - drag.startY) / pxPerMm;
                                if (snap) {
                                  x = Math.round(x);
                                  y = Math.round(y);
                                }
                                onChange(moveElement(
                                  value, drag.bandKey, drag.elementKey, x, y));
                              }}
                              onPointerUp={() => {
                                if (dragRef.current) {
                                  setUndoStack((s) => [
                                    ...s.slice(-49), dragRef.current!.before,
                                  ]);
                                  setRedoStack([]);
                                  dragRef.current = null;
                                }
                              }}>
                              {renderElementBody(element)}
                              {isSelected && (
                                <>
                                  <span className="rd-handle nw" aria-hidden />
                                  <span className="rd-handle ne" aria-hidden />
                                  <span className="rd-handle sw" aria-hidden />
                                  <span className="rd-handle se" aria-hidden />
                                </>
                              )}
                            </div>
                          );
                        })}
                      </div>
                    );
                  })}
                </div>
              </div>
            </div>
          )}
        </section>

        {/* Properties / export */}
        <aside className="rd-panel rd-properties" aria-label="Thuộc tính">
          {mode === "preview" ? (
            <>
              <div className="rd-panel-head">Xuất báo cáo</div>
              <div className="rd-prop-body">
                <Segmented block value={exportFormat}
                  onChange={(v) => setExportFormat(v as ReportExportFormat)}
                  options={[
                    { value: "PDF", label: "PDF" },
                    { value: "XLSX", label: "Excel" },
                    { value: "DOCX", label: "Word" },
                  ]} />
                <Button type="primary" block
                  icon={<DownloadOutlined aria-hidden />}
                  onClick={() => onExport?.(value, exportFormat)}>
                  Xuất {exportFormat === "PDF" ? "PDF"
                    : exportFormat === "XLSX" ? "Excel" : "Word"}
                </Button>
              </div>
            </>
          ) : (
            <>
              <div className="rd-panel-head rd-prop-head">
                <span>
                  {selected ? elementLabel(selected)
                    : selectedBand
                      ? BAND_LABEL[selectedBand.type] ?? selectedBand.type
                      : "Trang báo cáo"}
                </span>
                {selected && (
                  <Tooltip title="Xoá phần tử">
                    <Button type="text" size="small" danger
                      aria-label="Xoá phần tử" title="Xoá phần tử"
                      icon={<DeleteOutlined aria-hidden />}
                      disabled={readOnly} onClick={deleteSelected} />
                  </Tooltip>
                )}
              </div>
              <div className="rd-prop-tabs" role="tablist"
                aria-label="Nhóm thuộc tính">
                {([
                  ["content", "Nội dung"],
                  ["layout", "Bố cục"],
                  ["format", "Định dạng"],
                ] as [PropTab, string][]).map(([key, label]) => (
                  <button key={key} type="button" role="tab"
                    aria-selected={propTab === key}
                    className={propTab === key ? "active" : ""}
                    onClick={() => setPropTab(key)}>
                    {label}
                  </button>
                ))}
              </div>
              <div className="rd-prop-body">
                {selected ? (
                  <>
                    {propTab === "content" && (
                      <>
                        {selected.type === "TEXT" && (
                          <label className="rd-row">
                            <span>Nội dung</span>
                            <Input size="small" value={selected.text ?? ""}
                              placeholder="Nhãn chữ"
                              onChange={(e) => patchSelected({
                                text: e.target.value,
                              })} />
                          </label>
                        )}
                        {selected.type === "FIELD" && (
                          <label className="rd-row">
                            <span>Trường</span>
                            <Select size="small" showSearch
                              placeholder="Chọn trường"
                              value={selected.expression?.ref || undefined}
                              options={value.dataset.fields.map((f) => ({
                                value: f.key, label: f.label,
                              }))}
                              onChange={(ref) => patchSelected({
                                expression: { kind: "FIELD", ref },
                              })} />
                          </label>
                        )}
                        {selected.type === "TABLE" && selected.table && (
                          <div className="rd-columns">
                            {selected.table.columns.map((col, i) => (
                              <div key={col.key} className="rd-column">
                                <Input size="small" value={col.label}
                                  aria-label={`Tên cột ${i + 1}`}
                                  onChange={(e) => {
                                    const columns = selected.table!.columns
                                      .map((c, j) => j === i
                                        ? { ...c, label: e.target.value } : c);
                                    patchSelected({
                                      table: { ...selected.table!, columns },
                                    });
                                  }} />
                                <InputNumber size="small" min={5}
                                  value={col.width.value}
                                  aria-label={`Rộng cột ${i + 1} (mm)`}
                                  addonAfter="mm"
                                  onChange={(v) => {
                                    const columns = selected.table!.columns
                                      .map((c, j) => j === i
                                        ? { ...c, width: mm(v ?? 5) } : c);
                                    patchSelected({
                                      table: { ...selected.table!, columns },
                                    });
                                  }} />
                                <Select size="small" value={col.align ?? "LEFT"}
                                  aria-label={`Căn cột ${i + 1}`}
                                  options={[
                                    { value: "LEFT", label: "Trái" },
                                    { value: "CENTER", label: "Giữa" },
                                    { value: "RIGHT", label: "Phải" },
                                  ]}
                                  onChange={(align) => {
                                    const columns = selected.table!.columns
                                      .map((c, j) => j === i
                                        ? { ...c, align } : c);
                                    patchSelected({
                                      table: { ...selected.table!, columns },
                                    });
                                  }} />
                              </div>
                            ))}
                          </div>
                        )}
                        {selected.type !== "TEXT"
                          && selected.type !== "FIELD"
                          && selected.type !== "TABLE" && (
                          <p className="rd-muted">{elementLabel(selected)}</p>
                        )}
                      </>
                    )}
                    {propTab === "layout" && (
                      <div className="rd-grid2">
                        {([
                          ["X", selected.x.value,
                            (v: number) => patchSelected({ x: mm(v) })],
                          ["Y", selected.y.value,
                            (v: number) => patchSelected({ y: mm(v) })],
                          ["Rộng", selected.width.value,
                            (v: number) => patchSelected({ width: mm(v) })],
                          ["Cao", selected.height.value,
                            (v: number) => patchSelected({ height: mm(v) })],
                        ] as [string, number, (v: number) => void][])
                          .map(([label, val, set]) => (
                            <label key={label} className="rd-row rd-row-col">
                              <span>{label} (mm)</span>
                              <InputNumber size="small" min={0} step={1}
                                value={val}
                                onChange={(v) => set(v ?? 0)} />
                            </label>
                          ))}
                      </div>
                    )}
                    {propTab === "format" && (
                      <label className="rd-row">
                        <span>Hiển thị</span>
                        <Select size="small" value={selected.format ?? ""}
                          options={FORMAT_PRESETS}
                          onChange={(format) => patchSelected({
                            format: format || undefined,
                          })} />
                      </label>
                    )}
                  </>
                ) : selectedBand ? (
                  <>
                    <label className="rd-row">
                      <span>Chiều cao</span>
                      <InputNumber size="small" min={4} step={1}
                        value={selectedBand.height.value} addonAfter="mm"
                        onChange={(v) => emit({
                          ...value,
                          bands: value.bands.map((b) =>
                            b.key === selectedBand.key
                              ? { ...b, height: mm(v ?? 4) } : b),
                        })} />
                    </label>
                    <p className="rd-muted">
                      {selectedBand.elements.length} phần tử trong dải
                    </p>
                  </>
                ) : (
                  <>
                    {propTab === "content" && (
                      <>
                        <div className="rd-summary">
                          <span>Nguồn dữ liệu</span>
                          <strong>{value.dataset.sourceKey || "Chưa chọn"}</strong>
                          <span>{value.bands.length} dải · {value.bands.reduce(
                            (n, b) => n + b.elements.length, 0)} phần tử · {value.dataset.fields.length} trường</span>
                          <span>{issues.length === 0
                            ? "Không có lỗi kiểm tra"
                            : `${issues.length} lỗi cần sửa`}</span>
                        </div>
                        <label className="rd-row">
                          <span>Khổ giấy</span>
                          <Select size="small" value={value.page.size}
                            options={["A4", "A5", "LETTER"].map((s) => ({
                              value: s, label: s === "LETTER" ? "Letter" : s,
                            }))}
                            onChange={(size) => emit({
                              ...value,
                              page: { ...value.page, size },
                            })} />
                        </label>
                        <label className="rd-row">
                          <span>Hướng</span>
                          <Segmented size="small"
                            value={value.page.orientation}
                            onChange={(orientation) => emit({
                              ...value,
                              page: {
                                ...value.page,
                                orientation: orientation as
                                  "PORTRAIT" | "LANDSCAPE",
                              },
                            })}
                            options={[
                              { value: "PORTRAIT", label: "Dọc" },
                              { value: "LANDSCAPE", label: "Ngang" },
                            ]} />
                        </label>
                        <label className="rd-row">
                          <span>Tối đa dòng</span>
                          <InputNumber size="small" min={1} max={100000}
                            value={value.dataset.maxRows}
                            formatter={(v) => `${v}`.replace(/\B(?=(\d{3})+(?!\d))/g, ".")}
                            onChange={(v) => emit({
                              ...value,
                              dataset: {
                                ...value.dataset, maxRows: v ?? 10000,
                              },
                            })} />
                        </label>
                      </>
                    )}
                    {propTab === "layout" && (
                      <>
                        <div className="rd-grid2">
                          {(["top", "right", "bottom", "left"] as const)
                            .map((side) => (
                              <label key={side} className="rd-row rd-row-col">
                                <span>
                                  Lề {{ top: "trên", right: "phải",
                                    bottom: "dưới", left: "trái" }[side]} (mm)
                                </span>
                                <InputNumber size="small" min={0} max={50}
                                  value={value.page.margins[side].value}
                                  onChange={(v) => emit({
                                    ...value,
                                    page: {
                                      ...value.page,
                                      margins: {
                                        ...value.page.margins,
                                        [side]: mm(v ?? 0),
                                      },
                                    },
                                  })} />
                              </label>
                            ))}
                        </div>
                        <div className="rd-band-list">
                          {value.bands.map((band) => (
                            <button key={band.key} type="button"
                              onClick={() =>
                                setSelection({ bandKey: band.key })}>
                              <span>{BAND_LABEL[band.type] ?? band.type}</span>
                              <small>{band.height.value} mm</small>
                            </button>
                          ))}
                        </div>
                      </>
                    )}
                    {propTab === "format" && (
                      <p className="rd-muted">
                        {value.page.size} · vùng in {Math.round(printable)} mm
                      </p>
                    )}
                  </>
                )}
              </div>
            </>
          )}
        </aside>
      </div>

      {/* Status bar */}
      <div className="rd-status">
        <span className="rd-status-left">
          {selectedBand
            ? BAND_LABEL[selectedBand.type] ?? selectedBand.type
            : "Trang"}
          {selected ? ` › ${elementLabel(selected)}` : ""}
        </span>
        <span className="rd-status-mid">
          {selected
            ? `X ${selected.x.value} · Y ${selected.y.value} · `
              + `${selected.width.value}×${selected.height.value} mm`
            : ""}
          {issues.length > 0 && (
            <span className="rd-issues"
              title={issues.map((i) => i.message).join("\n")}>
              <WarningOutlined aria-hidden /> {issues.length}
            </span>
          )}
        </span>
        <span className="rd-status-right">
          {value.page.size} {value.page.orientation === "PORTRAIT"
            ? "dọc" : "ngang"} · Vùng in {Math.round(printable)} mm
          {" · "}{Math.round(zoom * 100)}%
        </span>
      </div>
    </div>
  );
}
