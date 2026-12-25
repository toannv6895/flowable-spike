import { lazy, Suspense, useEffect, useMemo, useRef, useState } from "react";
import {
  Button, Dropdown, Input, InputNumber, Segmented, Select, Switch, Tooltip,
} from "antd";
import {
  AimOutlined, AlignCenterOutlined, AlignLeftOutlined, AlignRightOutlined,
  ApartmentOutlined, AppstoreOutlined, ArrowDownOutlined, ArrowUpOutlined,
  BarChartOutlined, BarcodeOutlined, BorderOutlined, CalendarOutlined,
  CheckOutlined, ColumnWidthOutlined, CopyOutlined, DatabaseOutlined,
  DeleteOutlined, DownOutlined, DownloadOutlined, ExpandOutlined,
  EyeOutlined, FontSizeOutlined, HighlightOutlined, HolderOutlined,
  LayoutOutlined, LockOutlined, MinusOutlined, NumberOutlined,
  PictureOutlined, PlusOutlined, PrinterOutlined, QrcodeOutlined,
  RedoOutlined, RightOutlined, SaveOutlined, SearchOutlined, TableOutlined,
  UndoOutlined, WarningOutlined, ZoomInOutlined, ZoomOutOutlined,
} from "@ant-design/icons";
import {
  addBand, addElement, clampZoom, defaultElement, duplicateElement,
  ensurePagelessView, fitZoom, moveBand, moveElement, removeElement,
  resizeBand, sampleValue, setPagelessEnabled, updateElement, validateLocal,
} from "./designerModel";
import {
  ELEMENT_CATALOG, ELEMENT_GROUPS, filterCatalog,
} from "./elementCatalog";
import PagelessViewer from "./PagelessViewer";
import {
  mm, pageSizeMm, printableWidthMm,
  type BandType, type ElementType, type ReportBand, type ReportDefinition,
  type ReportElement,
} from "./reportTypes";
import "./reportDesigner.css";

// Preview renders the server PDF through pdf.js (adopted react-pdf
// adapter) instead of an iframe: headless/embedded shells without a
// PDF plugin showed a blank page with no state.
const PdfViewerAdapter = lazy(
  () => import("../components/pdf/PdfViewerAdapter"));

/**
 * Report designer (desktop): palette/structure/data | band canvas |
 * properties, plus pageless scroll viewer and server-PDF preview.
 * Band identity is a pill inside the band (hover / selected / dragging)
 * plus the structure tree — no outer label column eating canvas width.
 * Edits the canonical schema only; dataset, RBAC and audit stay server-side.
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

const ELEMENT_ICON: Record<ElementType, React.ReactNode> = {
  TEXT: <FontSizeOutlined aria-hidden />,
  FIELD: <DatabaseOutlined aria-hidden />,
  TABLE: <TableOutlined aria-hidden />,
  LINE: <MinusOutlined aria-hidden />,
  SHAPE: <BorderOutlined aria-hidden />,
  CHART: <BarChartOutlined aria-hidden />,
  BARCODE: <BarcodeOutlined aria-hidden />,
  QR_CODE: <QrcodeOutlined aria-hidden />,
  IMAGE: <PictureOutlined aria-hidden />,
  PAGE_NUMBER: <NumberOutlined aria-hidden />,
  SIGNATURE: <HighlightOutlined aria-hidden />,
};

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
  /** No view permission: lock state, no definition content shown. */
  noPermission?: boolean;
  previewUrl?: string | null;
  previewLoading?: boolean;
  previewError?: string | null;
  dataSources?: { key: string; label: string }[];
  onDataSourceChange?: (sourceKey: string) => void;
};

type Selection = { bandKey: string; elementKey?: string } | null;
type Mode = "design" | "pageless" | "preview";
type PropTab = "content" | "layout" | "format";
type LeftTab = "elements" | "structure" | "data";

export default function ReportDesigner({
  value, onChange, onPreview, onPrint, onExport, onSave,
  dirty = false, saving = false, readOnly = false, noPermission = false,
  previewUrl = null, previewLoading = false, previewError = null,
  dataSources = [], onDataSourceChange,
}: ReportDesignerProps) {
  const [mode, setMode] = useState<Mode>("design");
  const [leftTab, setLeftTab] = useState<LeftTab>("elements");
  const [selection, setSelection] = useState<Selection>(null);
  const [propTab, setPropTab] = useState<PropTab>("content");
  const [zoom, setZoom] = useState(1);
  const [grid, setGrid] = useState(true);
  const [snap, setSnap] = useState(true);
  const [paletteQuery, setPaletteQuery] = useState("");
  const [fieldQuery, setFieldQuery] = useState("");
  const [collapsed, setCollapsed] = useState<Record<string, boolean>>({});
  const [treeCollapsed, setTreeCollapsed] = useState<Record<string, boolean>>({});
  const [dragBandKey, setDragBandKey] = useState<string | null>(null);
  const [dropBandKey, setDropBandKey] = useState<string | null>(null);
  const [exportFormat, setExportFormat] =
    useState<ReportExportFormat>("PDF");
  const [undoStack, setUndoStack] = useState<ReportDefinition[]>([]);
  const [redoStack, setRedoStack] = useState<ReportDefinition[]>([]);
  const canvasRef = useRef<HTMLElement | null>(null);
  const fittedRef = useRef(false);
  const dragRef = useRef<{
    bandKey: string; elementKey: string;
    startX: number; startY: number; origX: number; origY: number;
    before: ReportDefinition;
  } | null>(null);

  const issues = useMemo(() => validateLocal(value), [value]);
  const printable = printableWidthMm(value);
  const [sheetWmm, sheetHmm] = pageSizeMm(value);
  const pxPerMm = BASE_PX_PER_MM * zoom;
  const sheetW = sheetWmm * pxPerMm;
  const marginL = value.page.margins.left.value * pxPerMm;
  const marginR = value.page.margins.right.value * pxPerMm;
  const marginT = value.page.margins.top.value * pxPerMm;
  const marginB = value.page.margins.bottom.value * pxPerMm;

  // Band-fill: DETAIL grows to fill the printable height so the footer
  // anchors at the sheet bottom instead of floating under a white void.
  const printableHmm = sheetHmm
    - value.page.margins.top.value - value.page.margins.bottom.value;
  const otherBandsMm = value.bands
    .filter((b) => b.type !== "DETAIL")
    .reduce((s, b) => s + b.height.value, 0);
  const bandHeightPx = (band: ReportBand) => {
    if (band.type === "DETAIL") {
      const fill = printableHmm - otherBandsMm;
      return Math.max(band.height.value, fill) * pxPerMm;
    }
    return Math.max(28, band.height.value * pxPerMm);
  };
  const sheetH = marginT + marginB
    + value.bands.reduce((s, b) => s + bandHeightPx(b), 0);

  const selectedBand: ReportBand | undefined = selection
    ? value.bands.find((b) => b.key === selection.bandKey) : undefined;
  const selected: ReportElement | undefined = selection?.elementKey
    ? selectedBand?.elements.find((e) => e.key === selection.elementKey)
    : undefined;
  const activeBandKey = selection?.bandKey
    ?? value.bands.find((b) => b.type === "DETAIL")?.key
    ?? value.bands[0]?.key;
  const activeBand = value.bands.find((b) => b.key === activeBandKey);
  const elementCount = value.bands.reduce((n, b) => n + b.elements.length, 0);

  const emit = (next: ReportDefinition, history = true) => {
    if (readOnly || noPermission) return;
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

  const duplicateSelected = () => {
    if (!selection?.elementKey) return;
    const result = duplicateElement(
      value, selection.bandKey, selection.elementKey);
    if (!result) return;
    emit(result.def);
    setSelection({ bandKey: selection.bandKey, elementKey: result.key });
  };

  const alignSelected = (where: "left" | "center" | "right") => {
    if (!selected) return;
    const x = where === "left" ? 0
      : where === "right" ? printable - selected.width.value
        : (printable - selected.width.value) / 2;
    patchSelected({ x: mm(Math.round(x * 10) / 10) });
  };

  const moveSelectedBand = (dir: -1 | 1) => {
    if (!selectedBand) return;
    const at = value.bands.findIndex((b) => b.key === selectedBand.key);
    emit(moveBand(value, selectedBand.key, at + dir));
  };

  const fit = (fitMode: "page" | "width") => {
    const box = canvasRef.current?.getBoundingClientRect();
    if (!box) return;
    setZoom(fitZoom(box.width, box.height, sheetWmm, sheetHmm,
      BASE_PX_PER_MM, fitMode));
  };

  // Fit the whole page once on mount so footer anchoring is visible
  // without scrolling; the user can zoom/fit-width afterwards.
  useEffect(() => {
    if (fittedRef.current || mode !== "design") return;
    const box = canvasRef.current?.getBoundingClientRect();
    if (!box || box.width === 0) return;
    fittedRef.current = true;
    setZoom(fitZoom(box.width, box.height, sheetWmm, sheetHmm,
      BASE_PX_PER_MM, "page"));
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [mode]);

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
      if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === "d"
        && selected) {
        e.preventDefault();
        duplicateSelected();
      }
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  });

  const switchMode = (next: Mode) => {
    setMode(next);
    if (next === "preview") onPreview?.(value);
    if (next === "pageless" && !readOnly && !noPermission
      && !value.views?.pageless) {
      // Additive schema: bands untouched, paged render cannot drift.
      emit(ensurePagelessView(value));
    }
  };

  const fields = value.dataset.fields.filter((f) =>
    !fieldQuery
    || f.label.toLowerCase().includes(fieldQuery.toLowerCase())
    || f.key.toLowerCase().includes(fieldQuery.toLowerCase()));
  const palette = filterCatalog(paletteQuery);

  const elementLabel = (element: ReportElement): string => {
    if (element.type === "TEXT") return element.text ?? "Nhãn";
    if (element.type === "FIELD") {
      const field = value.dataset.fields.find(
        (f) => f.key === element.expression?.ref);
      return field?.label ?? "Trường dữ liệu";
    }
    const entry = ELEMENT_CATALOG.find((e) => e.type === element.type);
    if (element.type === "CHART") return element.chart?.title ?? "Biểu đồ";
    if (element.type === "SIGNATURE") return element.text ?? "Chữ ký";
    return entry?.label ?? element.type;
  };

  const renderElementBody = (element: ReportElement, ghostRow?: number) => {
    if (element.type === "LINE") return <span className="rd-line" />;
    if (element.type === "PAGE_NUMBER") return <>Trang 1</>;
    if (element.type === "FIELD") {
      const field = value.dataset.fields.find(
        (f) => f.key === element.expression?.ref);
      if (ghostRow !== undefined) return <>{sampleValue(field, ghostRow)}</>;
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
              {element.table!.columns.map((c) => {
                const field = value.dataset.fields.find(
                  (f) => f.key === (c.expression.ref ?? c.key));
                return (
                  <span key={c.key}
                    style={{ width: `${(c.width.value / total) * 100}%` }}>
                    {sampleValue(field, row)}
                  </span>
                );
              })}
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
    if (element.type === "SIGNATURE") {
      return (
        <span className="rd-signature">
          <span>{element.text ?? "Ký tên"}</span>
          <span className="rd-signature-line" aria-hidden />
        </span>
      );
    }
    return <>{elementLabel(element)}</>;
  };

  const iconBtn = (
    label: string, icon: React.ReactNode, onClick: () => void,
    opts: { disabled?: boolean; active?: boolean; danger?: boolean } = {},
  ) => (
    <Tooltip title={label}>
      <Button type="text" size="small" aria-label={label} title={label}
        danger={opts.danger}
        className={`rd-icon-btn${opts.active ? " active" : ""}`}
        icon={icon} disabled={opts.disabled || readOnly} onClick={onClick} />
    </Tooltip>
  );

  const fieldSelect = (
    current: string | undefined,
    onPick: (ref: string) => void,
    label: string,
  ) => (
    <Select size="small" showSearch aria-label={label}
      placeholder="Chọn trường" disabled={readOnly}
      value={current || undefined}
      options={value.dataset.fields.map((f) => ({
        value: f.key, label: f.label,
      }))}
      onChange={onPick} />
  );

  if (noPermission) {
    return (
      <div className="rd-root" data-region="report.designer">
        <div className="rd-toolbar">
          <div className="rd-toolbar-group rd-toolbar-title">
            <strong>{value.name}</strong>
          </div>
        </div>
        <div className="rd-no-permission" role="alert">
          <LockOutlined aria-hidden />
          <strong>Không có quyền xem báo cáo này</strong>
          <span>Liên hệ quản trị viên để được cấp quyền.</span>
        </div>
        <div className="rd-status">
          <span>Không có quyền</span>
        </div>
      </div>
    );
  }

  return (
    <div className="rd-root" data-region="report.designer">
      {/* Toolbar: identity | mode + contextual | view + actions */}
      <div className="rd-toolbar">
        <div className="rd-toolbar-group rd-toolbar-title">
          <strong title={value.name}>{value.name}</strong>
          <span className={`rd-save-state${dirty ? " dirty" : ""}`}>
            <span className="rd-dot" aria-hidden />
            {readOnly ? "Chỉ xem"
              : saving ? "Đang lưu" : dirty ? "Chưa lưu" : "Đã lưu"}
          </span>
        </div>
        <div className="rd-toolbar-group rd-toolbar-context">
          <Segmented size="small" value={mode}
            onChange={(v) => switchMode(v as Mode)}
            options={[
              { value: "design", label: "Thiết kế" },
              { value: "pageless", label: "Cuộn dài" },
              { value: "preview", label: "Xem trước" },
            ]} />
          {mode === "design" && selected && (
            <>
              <span className="rd-divider" aria-hidden />
              {iconBtn("Căn trái", <AlignLeftOutlined aria-hidden />,
                () => alignSelected("left"))}
              {iconBtn("Căn giữa", <AlignCenterOutlined aria-hidden />,
                () => alignSelected("center"))}
              {iconBtn("Căn phải", <AlignRightOutlined aria-hidden />,
                () => alignSelected("right"))}
              {iconBtn("Nhân bản", <CopyOutlined aria-hidden />,
                duplicateSelected)}
              {iconBtn("Xoá phần tử", <DeleteOutlined aria-hidden />,
                deleteSelected, { danger: true })}
            </>
          )}
          {mode === "design" && !selected && selectedBand && (
            <>
              <span className="rd-divider" aria-hidden />
              <span className="rd-context-label">
                {BAND_LABEL[selectedBand.type] ?? selectedBand.type}
              </span>
              {iconBtn("Đưa dải lên", <ArrowUpOutlined aria-hidden />,
                () => moveSelectedBand(-1))}
              {iconBtn("Đưa dải xuống", <ArrowDownOutlined aria-hidden />,
                () => moveSelectedBand(1))}
              {iconBtn("Giảm chiều cao dải", <MinusOutlined aria-hidden />,
                () => emit(resizeBand(value, selectedBand.key,
                  selectedBand.height.value - 2)))}
              {iconBtn("Tăng chiều cao dải", <PlusOutlined aria-hidden />,
                () => emit(resizeBand(value, selectedBand.key,
                  selectedBand.height.value + 2)))}
            </>
          )}
          {mode === "design" && (
            <>
              <span className="rd-divider" aria-hidden />
              {iconBtn("Hoàn tác", <UndoOutlined aria-hidden />, undo,
                { disabled: undoStack.length === 0 })}
              {iconBtn("Làm lại", <RedoOutlined aria-hidden />, redo,
                { disabled: redoStack.length === 0 })}
            </>
          )}
        </div>
        <div className="rd-toolbar-group">
          {mode === "design" && (
            <>
              {iconBtn("Lưới chấm", <LayoutOutlined aria-hidden />,
                () => setGrid((v) => !v), { active: grid })}
              {iconBtn("Bắt điểm 1 mm", <AimOutlined aria-hidden />,
                () => setSnap((v) => !v), { active: snap })}
              <span className="rd-divider" aria-hidden />
              {iconBtn("Thu nhỏ", <ZoomOutOutlined aria-hidden />,
                () => setZoom((z) => clampZoom(z - 0.1)))}
              <button type="button" className="rd-zoom" title="Vừa trang"
                onClick={() => fit("page")}>
                {Math.round(zoom * 100)}%
              </button>
              {iconBtn("Phóng to", <ZoomInOutlined aria-hidden />,
                () => setZoom((z) => clampZoom(z + 0.1)))}
              {iconBtn("Vừa trang", <ExpandOutlined aria-hidden />,
                () => fit("page"))}
              {iconBtn("Vừa chiều rộng",
                <ColumnWidthOutlined aria-hidden />, () => fit("width"))}
              <span className="rd-divider" aria-hidden />
            </>
          )}
          {onPrint && (
            <Button size="small" icon={<PrinterOutlined aria-hidden />}
              onClick={() => onPrint(value)}>
              In
            </Button>
          )}
          {onExport && (
            <Dropdown menu={{
              items: (["PDF", "XLSX", "DOCX"] as ReportExportFormat[])
                .map((f) => ({
                  key: f,
                  label: f === "PDF" ? "PDF" : f === "XLSX" ? "Excel" : "Word",
                  onClick: () => onExport(value, f),
                })),
            }}>
              <Button size="small" icon={<DownloadOutlined aria-hidden />}>
                Xuất
              </Button>
            </Dropdown>
          )}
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

      {readOnly && (
        <div className="rd-readonly-strip" role="note">
          <LockOutlined aria-hidden /> Chỉ xem — không sửa được định nghĩa
        </div>
      )}

      <div className={`rd-workspace${mode !== "design" ? " preview" : ""}`}>
        {/* Left: elements | structure | data */}
        {mode === "design" && (
          <aside className="rd-panel rd-left" aria-label="Bảng trái">
            <div className="rd-left-tabs" role="tablist"
              aria-label="Bảng trái">
              {([
                ["elements", "Phần tử", <AppstoreOutlined aria-hidden />],
                ["structure", "Cấu trúc", <ApartmentOutlined aria-hidden />],
                ["data", "Dữ liệu", <DatabaseOutlined aria-hidden />],
              ] as [LeftTab, string, React.ReactNode][]).map(
                ([key, label, icon]) => (
                  <button key={key} type="button" role="tab"
                    aria-selected={leftTab === key}
                    className={leftTab === key ? "active" : ""}
                    onClick={() => setLeftTab(key)}>
                    {icon}<span>{label}</span>
                  </button>
                ))}
            </div>

            {leftTab === "elements" && (
              <>
                <div className="rd-left-search">
                  <Input size="small" allowClear
                    prefix={<SearchOutlined aria-hidden />}
                    placeholder="Tìm phần tử" aria-label="Tìm phần tử"
                    value={paletteQuery}
                    onChange={(e) => setPaletteQuery(e.target.value)} />
                </div>
                <div className="rd-left-scroll">
                  {palette.length === 0 && (
                    <div className="rd-empty rd-empty-inline">
                      <SearchOutlined aria-hidden />
                      <span>Không có phần tử khớp</span>
                    </div>
                  )}
                  {ELEMENT_GROUPS.map((group) => {
                    const items = palette.filter((e) => e.group === group.key);
                    if (!items.length) return null;
                    const isCollapsed = !paletteQuery && collapsed[group.key];
                    return (
                      <div key={group.key} className="rd-palette-group">
                        <button type="button" className="rd-group-head"
                          aria-expanded={!isCollapsed}
                          onClick={() => setCollapsed((s) => ({
                            ...s, [group.key]: !s[group.key],
                          }))}>
                          {isCollapsed
                            ? <RightOutlined aria-hidden />
                            : <DownOutlined aria-hidden />}
                          <span>{group.label}</span>
                          <small>{items.length}</small>
                        </button>
                        {!isCollapsed && (
                          <div className="rd-palette-grid">
                            {items.map((item) => (
                              <button key={item.type} type="button"
                                draggable={!readOnly}
                                className="rd-tile" disabled={readOnly}
                                title={`Thêm ${item.label.toLowerCase()} vào dải ${BAND_LABEL[activeBand?.type ?? ""] ?? ""}`}
                                onDragStart={(e) => e.dataTransfer.setData(
                                  "text/report-element", item.type)}
                                onClick={() => activeBandKey
                                  && addToBand(activeBandKey, item.type)}>
                                <span className="rd-tile-icon">
                                  {ELEMENT_ICON[item.type]}
                                </span>
                                <span>{item.label}</span>
                              </button>
                            ))}
                          </div>
                        )}
                      </div>
                    );
                  })}
                </div>
                <div className="rd-left-foot">
                  Thêm vào dải{" "}
                  <strong>
                    {BAND_LABEL[activeBand?.type ?? ""] ?? "—"}
                  </strong>
                </div>
              </>
            )}

            {leftTab === "structure" && (
              <>
                <div className="rd-left-scroll rd-tree" role="tree"
                  aria-label="Cấu trúc báo cáo">
                  {value.bands.map((band) => {
                    const isBandSelected = selection?.bandKey === band.key
                      && !selection.elementKey;
                    const isCollapsed = treeCollapsed[band.key];
                    return (
                      <div key={band.key} className="rd-tree-band">
                        <div role="treeitem" aria-selected={isBandSelected}
                          className={`rd-tree-row band${isBandSelected ? " selected" : ""}`}
                          onClick={() => setSelection({ bandKey: band.key })}>
                          <button type="button" className="rd-tree-toggle"
                            aria-label={isCollapsed ? "Mở dải" : "Gập dải"}
                            onClick={(e) => {
                              e.stopPropagation();
                              setTreeCollapsed((s) => ({
                                ...s, [band.key]: !s[band.key],
                              }));
                            }}>
                            {isCollapsed
                              ? <RightOutlined aria-hidden />
                              : <DownOutlined aria-hidden />}
                          </button>
                          <span className="rd-tree-name">
                            {BAND_LABEL[band.type] ?? band.type}
                          </span>
                          <small>{band.height.value} mm</small>
                          <span className="rd-tree-count">
                            {band.elements.length}
                          </span>
                        </div>
                        {!isCollapsed && band.elements.map((element) => {
                          const isSelected = selection?.bandKey === band.key
                            && selection.elementKey === element.key;
                          return (
                            <div key={element.key} role="treeitem"
                              aria-selected={isSelected}
                              className={`rd-tree-row element${isSelected ? " selected" : ""}`}
                              onClick={() => setSelection({
                                bandKey: band.key,
                                elementKey: element.key,
                              })}>
                              <span className="rd-tree-icon">
                                {ELEMENT_ICON[element.type]}
                              </span>
                              <span className="rd-tree-name">
                                {elementLabel(element)}
                              </span>
                            </div>
                          );
                        })}
                        {!isCollapsed && band.elements.length === 0 && (
                          <div className="rd-tree-empty">Trống</div>
                        )}
                      </div>
                    );
                  })}
                  <div className="rd-summary rd-tree-summary">
                    <strong>{value.bands.length} dải · {elementCount} phần tử</strong>
                    <span>{issues.length === 0 ? "Không có lỗi kiểm tra" : `${issues.length} lỗi cần sửa`}</span>
                  </div>
                </div>
                <div className="rd-left-foot">
                  <Dropdown disabled={readOnly} menu={{
                    items: (Object.keys(BAND_LABEL) as BandType[])
                      .filter((t) => t !== "DETAIL")
                      .map((t) => ({
                        key: t, label: BAND_LABEL[t],
                        onClick: () => emit(addBand(value, t)),
                      })),
                  }}>
                    <Button size="small" block disabled={readOnly}
                      icon={<PlusOutlined aria-hidden />}>
                      Thêm dải
                    </Button>
                  </Dropdown>
                </div>
              </>
            )}

            {leftTab === "data" && (
              <>
                <div className="rd-source">
                  {dataSources.length > 0 ? (
                    <Select size="small" showSearch className="rd-source-select"
                      aria-label="Nguồn dữ liệu" disabled={readOnly}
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
                      placeholder="Mã nguồn dữ liệu" disabled={readOnly}
                      value={value.dataset.sourceKey}
                      onChange={(e) => emit({
                        ...value,
                        dataset: { ...value.dataset, sourceKey: e.target.value },
                      }, false)} />
                  )}
                </div>
                <div className="rd-left-search">
                  <Input size="small" allowClear
                    prefix={<SearchOutlined aria-hidden />}
                    placeholder="Tìm trường" aria-label="Tìm trường"
                    value={fieldQuery}
                    onChange={(e) => setFieldQuery(e.target.value)} />
                </div>
                <div className="rd-left-scroll rd-fields">
                  {fields.length === 0 ? (
                    <div className="rd-empty">
                      <DatabaseOutlined aria-hidden />
                      <span>Chưa có trường dữ liệu</span>
                    </div>
                  ) : fields.map((field) => (
                    <div key={field.key} className="rd-field"
                      draggable={!readOnly}
                      title="Kéo vào dải trên trang, hoặc nhấp đúp để thêm"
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
                <div className="rd-left-foot">
                  {value.dataset.fields.length} trường · tối đa{" "}
                  {value.dataset.maxRows.toLocaleString("vi-VN")} dòng
                </div>
              </>
            )}
          </aside>
        )}

        {/* Canvas / pageless / preview */}
        <section className="rd-canvas" aria-label="Trang báo cáo"
          ref={canvasRef}
          onPointerDown={(e) => {
            if (e.target === e.currentTarget) setSelection(null);
          }}>
          {mode === "pageless" ? (
            <PagelessViewer value={value} />
          ) : mode === "preview" ? (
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
            <div className="rd-sheet-wrap" style={{ width: sheetW + 22 }}>
              <div className="rd-ruler-x" style={{ width: sheetW }}
                aria-hidden>
                {Array.from({ length: Math.floor(sheetWmm / 10) + 1 },
                  (_, i) => (
                    <span key={i}
                      className={i % 5 === 0 ? "major" : "minor"}
                      style={{ left: i * 10 * pxPerMm }}>
                      {i % 5 === 0 ? i * 10 : ""}
                    </span>
                  ))}
              </div>
              <div className="rd-sheet-row">
                <div className="rd-ruler-y" style={{ height: sheetH }}
                  aria-hidden>
                  {Array.from({ length: Math.floor(sheetHmm / 10) + 1 },
                    (_, i) => (
                      <span key={i}
                        className={i % 5 === 0 ? "major" : "minor"}
                        style={{ top: i * 10 * pxPerMm }}>
                        {i % 5 === 0 ? i * 10 : ""}
                      </span>
                    ))}
                </div>
                <div className="rd-sheet"
                  style={{ width: sheetW, height: sheetH }}>
                  <div className="rd-printable"
                    style={{
                      marginLeft: marginL, marginRight: marginR,
                      marginTop: marginT, marginBottom: marginB,
                      backgroundSize: grid
                        ? `${10 * pxPerMm}px ${10 * pxPerMm}px` : undefined,
                    }}
                    data-grid={grid || undefined}>
                    {value.bands.map((band) => {
                      const isBandSelected = selection?.bandKey === band.key
                        && !selection.elementKey;
                      const bandH = bandHeightPx(band);
                      const ghostRows = band.type === "DETAIL"
                        ? Math.min(10, Math.max(0,
                          Math.floor(bandH / Math.max(30,
                            band.height.value * pxPerMm)) - 1))
                        : 0;
                      return (
                        <div key={band.key} data-band={band.key}
                          className={`rd-band${isBandSelected ? " selected" : ""}${band.type === "PAGE_FOOTER" ? " footer" : ""}${band.type === "DETAIL" ? " detail" : ""}${dropBandKey === band.key && dragBandKey !== band.key ? " drop" : ""}`}
                          style={{ height: bandH }}
                          onPointerDown={() =>
                            setSelection({ bandKey: band.key })}
                          onDragOver={(e) => {
                            e.preventDefault();
                            if (dragBandKey) setDropBandKey(band.key);
                          }}
                          onDragLeave={() => setDropBandKey(null)}
                          onDrop={(e) => {
                            setDropBandKey(null);
                            if (dragBandKey) {
                              const to = value.bands
                                .findIndex((b) => b.key === band.key);
                              emit(moveBand(value, dragBandKey, to));
                              setDragBandKey(null);
                              return;
                            }
                            const fieldKey = e.dataTransfer.getData(
                              "text/report-field");
                            const type = e.dataTransfer.getData(
                              "text/report-element") as ElementType;
                            if (fieldKey) addToBand(band.key, "FIELD", fieldKey);
                            else if (type) addToBand(band.key, type);
                          }}>
                          <button type="button"
                            className={`rd-band-pill${isBandSelected ? " selected" : ""}`}
                            draggable={!readOnly
                              && band.type !== "TITLE"
                              && band.type !== "PAGE_FOOTER"}
                            title={`${BAND_LABEL[band.type] ?? band.type} · ${band.height.value} mm — kéo để đổi thứ tự dải`}
                            aria-label={`Dải ${BAND_LABEL[band.type] ?? band.type}, ${band.height.value} mm`}
                            onDragStart={(e) => {
                              setDragBandKey(band.key);
                              e.dataTransfer.setData(
                                "text/report-band", band.key);
                            }}
                            onDragEnd={() => {
                              setDragBandKey(null);
                              setDropBandKey(null);
                            }}
                            onClick={() =>
                              setSelection({ bandKey: band.key })}>
                            <HolderOutlined aria-hidden />
                            <span>{BAND_LABEL[band.type] ?? band.type}</span>
                            <small>{band.height.value} mm</small>
                          </button>
                          {band.elements.length === 0 && (
                            <span className="rd-band-empty" aria-hidden>
                              Kéo phần tử vào đây
                            </span>
                          )}
                          {ghostRows > 0 && band.elements
                            .filter((e) => e.type === "FIELD"
                              || e.type === "TEXT")
                            .flatMap((element) =>
                              Array.from({ length: ghostRows }, (_, i) => (
                                <span key={`${element.key}-ghost-${i}`}
                                  className="rd-ghost" aria-hidden
                                  style={{
                                    left: element.x.value * pxPerMm,
                                    top: element.y.value * pxPerMm
                                      + (i + 1) * Math.max(30,
                                        band.height.value * pxPerMm),
                                    width: element.width.value * pxPerMm,
                                  }}>
                                  {renderElementBody(element, i + 1)}
                                </span>
                              )))}
                          {band.type === "DETAIL" && band.elements
                            .filter((e) => e.type === "TABLE" && e.table)
                            .map((element) => {
                              const top = (element.y.value
                                + element.height.value) * pxPerMm;
                              const rows = Math.max(0, Math.min(40,
                                Math.floor((bandH - top) / 22)));
                              const total = element.table!.columns
                                .reduce((sum, c) => sum + c.width.value, 0) || 1;
                              return (
                                <span key={`${element.key}-ghost-table`}
                                  className="rd-ghost-table" aria-hidden
                                  style={{
                                    left: element.x.value * pxPerMm,
                                    top,
                                    width: element.width.value * pxPerMm,
                                  }}>
                                  {Array.from({ length: rows }, (_, row) => (
                                    <span key={row} className="rd-ghost-row"
                                      style={{ opacity: Math.max(.18, .8 - row * .03) }}>
                                      {element.table!.columns.map((c) => {
                                        const field = value.dataset.fields
                                          .find((f) => f.key
                                            === (c.expression.ref ?? c.key));
                                        return (
                                          <span key={c.key}
                                            style={{
                                              width: `${(c.width.value / total) * 100}%`,
                                              textAlign: c.align === "RIGHT"
                                                ? "right" : "left",
                                            }}>
                                            {sampleValue(field, row + 2)}
                                          </span>
                                        );
                                      })}
                                    </span>
                                  ))}
                                </span>
                              );
                            })}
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
            </div>
          )}
        </section>

        {/* Properties / export / pageless settings */}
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
                <div className="rd-summary">
                  <span>Nguồn dữ liệu</span>
                  <strong>{value.dataset.sourceKey || "Chưa chọn"}</strong>
                  <span>
                    {value.bands.length} dải · {elementCount} phần tử ·{" "}
                    {value.dataset.fields.length} trường
                  </span>
                </div>
              </div>
              <div className="rd-prop-foot">
                {issues.length === 0
                  ? <span className="rd-ok">
                      <CheckOutlined aria-hidden /> Không có lỗi kiểm tra
                    </span>
                  : <span className="rd-issues">
                      <WarningOutlined aria-hidden /> {issues.length} lỗi cần sửa
                    </span>}
              </div>
            </>
          ) : mode === "pageless" ? (
            <>
              <div className="rd-panel-head">Cuộn dài</div>
              <div className="rd-prop-body">
                <label className="rd-row">
                  <span>Bật cho báo cáo</span>
                  <Switch size="small" disabled={readOnly}
                    checked={value.views?.pageless?.enabled ?? false}
                    onChange={(checked) =>
                      emit(setPagelessEnabled(value, checked))} />
                </label>
                <div className="rd-section-list">
                  {(value.views?.pageless?.sections ?? []).map((s) => (
                    <div key={s.key} className="rd-section-row">
                      <span>{s.title ?? "Phần cuối"}</span>
                      <small>{s.bandKeys.length} dải</small>
                    </div>
                  ))}
                </div>
                <p className="rd-muted">
                  Cùng định nghĩa dải với bản in; cuộn dài chỉ đổi cách xem.
                </p>
                <div className="rd-summary rd-prop-summary-card">
                  <span>Nguồn dữ liệu</span>
                  <strong>{value.dataset.sourceKey || "Chưa chọn"}</strong>
                  <span>{value.dataset.fields.length} trường · tối đa {value.dataset.maxRows.toLocaleString("vi-VN")} dòng</span>
                </div>
              </div>
              <div className="rd-prop-foot">
                <span>
                  {value.bands.length} dải · {elementCount} phần tử
                </span>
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
                        {(selected.type === "TEXT"
                          || selected.type === "SIGNATURE") && (
                          <label className="rd-row">
                            <span>Nội dung</span>
                            <Input size="small" value={selected.text ?? ""}
                              placeholder="Nhãn chữ" disabled={readOnly}
                              onChange={(e) => patchSelected({
                                text: e.target.value,
                              })} />
                          </label>
                        )}
                        {(selected.type === "FIELD"
                          || selected.type === "BARCODE"
                          || selected.type === "QR_CODE"
                          || selected.type === "IMAGE") && (
                          <label className="rd-row">
                            <span>Trường</span>
                            {fieldSelect(selected.expression?.ref,
                              (ref) => patchSelected({
                                expression: { kind: "FIELD", ref },
                              }), "Trường dữ liệu")}
                          </label>
                        )}
                        {selected.type === "CHART" && selected.chart && (
                          <>
                            <label className="rd-row">
                              <span>Dạng</span>
                              <Segmented size="small"
                                value={selected.chart.chartType}
                                disabled={readOnly}
                                onChange={(chartType) => patchSelected({
                                  chart: {
                                    ...selected.chart!,
                                    chartType: chartType as
                                      "BAR" | "LINE" | "PIE",
                                  },
                                })}
                                options={[
                                  { value: "BAR", label: "Cột" },
                                  { value: "LINE", label: "Đường" },
                                  { value: "PIE", label: "Tròn" },
                                ]} />
                            </label>
                            <label className="rd-row">
                              <span>Tiêu đề</span>
                              <Input size="small" disabled={readOnly}
                                value={selected.chart.title ?? ""}
                                onChange={(e) => patchSelected({
                                  chart: {
                                    ...selected.chart!,
                                    title: e.target.value,
                                  },
                                })} />
                            </label>
                            <label className="rd-row">
                              <span>Nhóm</span>
                              {fieldSelect(
                                selected.chart.categoryExpression.ref,
                                (ref) => patchSelected({
                                  chart: {
                                    ...selected.chart!,
                                    categoryExpression:
                                      { kind: "FIELD", ref },
                                  },
                                }), "Trường nhóm biểu đồ")}
                            </label>
                            <label className="rd-row">
                              <span>Giá trị</span>
                              {fieldSelect(
                                selected.chart.valueExpression.ref,
                                (ref) => patchSelected({
                                  chart: {
                                    ...selected.chart!,
                                    valueExpression: { kind: "FIELD", ref },
                                  },
                                }), "Trường giá trị biểu đồ")}
                            </label>
                          </>
                        )}
                        {selected.type === "TABLE" && selected.table && (
                          <>
                            <label className="rd-row">
                              <span>Lặp đầu bảng</span>
                              <Switch size="small" disabled={readOnly}
                                checked={selected.table.repeatHeader}
                                onChange={(repeatHeader) => patchSelected({
                                  table: { ...selected.table!, repeatHeader },
                                })} />
                            </label>
                            <div className="rd-columns">
                              {selected.table.columns.map((col, i) => (
                                <div key={col.key} className="rd-column">
                                  <Input size="small" value={col.label}
                                    disabled={readOnly}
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
                                    disabled={readOnly}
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
                                    disabled={readOnly}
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
                          </>
                        )}
                        {(selected.type === "LINE"
                          || selected.type === "SHAPE"
                          || selected.type === "PAGE_NUMBER") && (
                          <p className="rd-muted">
                            {elementLabel(selected)} · chỉnh vị trí ở Bố cục
                          </p>
                        )}
                      </>
                    )}
                    {propTab === "layout" && (
                      <>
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
                                  value={val} disabled={readOnly}
                                  onChange={(v) => set(v ?? 0)} />
                              </label>
                            ))}
                        </div>
                        <div className="rd-align-row">
                          <Button size="small" disabled={readOnly}
                            icon={<AlignLeftOutlined aria-hidden />}
                            onClick={() => alignSelected("left")}>
                            Trái
                          </Button>
                          <Button size="small" disabled={readOnly}
                            icon={<AlignCenterOutlined aria-hidden />}
                            onClick={() => alignSelected("center")}>
                            Giữa
                          </Button>
                          <Button size="small" disabled={readOnly}
                            icon={<AlignRightOutlined aria-hidden />}
                            onClick={() => alignSelected("right")}>
                            Phải
                          </Button>
                        </div>
                      </>
                    )}
                    {propTab === "format" && (
                      <label className="rd-row">
                        <span>Hiển thị</span>
                        <Select size="small" value={selected.format ?? ""}
                          disabled={readOnly} options={FORMAT_PRESETS}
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
                        disabled={readOnly}
                        onChange={(v) => emit(resizeBand(
                          value, selectedBand.key, v ?? 4))} />
                    </label>
                    <div className="rd-align-row">
                      <Button size="small" disabled={readOnly}
                        icon={<ArrowUpOutlined aria-hidden />}
                        onClick={() => moveSelectedBand(-1)}>
                        Lên
                      </Button>
                      <Button size="small" disabled={readOnly}
                        icon={<ArrowDownOutlined aria-hidden />}
                        onClick={() => moveSelectedBand(1)}>
                        Xuống
                      </Button>
                    </div>
                    <div className="rd-band-list">
                      {selectedBand.elements.map((element) => (
                        <button key={element.key} type="button"
                          onClick={() => setSelection({
                            bandKey: selectedBand.key,
                            elementKey: element.key,
                          })}>
                          <span className="rd-tree-icon">
                            {ELEMENT_ICON[element.type]}
                          </span>
                          <span>{elementLabel(element)}</span>
                        </button>
                      ))}
                      {selectedBand.elements.length === 0 && (
                        <p className="rd-muted">Dải chưa có phần tử</p>
                      )}
                    </div>
                  </>
                ) : (
                  <>
                    {propTab === "content" && (
                      <>
                        <div className="rd-summary">
                          <span>Nguồn dữ liệu</span>
                          <strong>{value.dataset.sourceKey || "Chưa chọn"}</strong>
                          <span>
                            {value.bands.length} dải · {elementCount} phần tử
                            {" · "}{value.dataset.fields.length} trường
                          </span>
                        </div>
                        <label className="rd-row">
                          <span>Khổ giấy</span>
                          <Select size="small" value={value.page.size}
                            disabled={readOnly}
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
                          <Segmented size="small" disabled={readOnly}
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
                            value={value.dataset.maxRows} disabled={readOnly}
                            formatter={(v) => `${v}`.replace(/\B(?=(\d{3})+(?!\d))/g, ".")}
                            onChange={(v) => emit({
                              ...value,
                              dataset: {
                                ...value.dataset, maxRows: v ?? 10000,
                              },
                            })} />
                        </label>
                        <label className="rd-row">
                          <span>Cuộn dài</span>
                          <Switch size="small" disabled={readOnly}
                            checked={value.views?.pageless?.enabled ?? false}
                            onChange={(checked) =>
                              emit(setPagelessEnabled(value, checked))} />
                        </label>
                        <div className="rd-band-list">
                          {value.bands.map((band) => (
                            <button key={band.key} type="button"
                              onClick={() =>
                                setSelection({ bandKey: band.key })}>
                              <span>{BAND_LABEL[band.type] ?? band.type}</span>
                              <small>
                                {band.elements.length} phần tử · {band.height.value} mm
                              </small>
                            </button>
                          ))}
                        </div>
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
                                  disabled={readOnly}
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
                <div className="rd-summary rd-prop-summary-card">
                  <span>{value.page.size} {value.page.orientation === "PORTRAIT" ? "dọc" : "ngang"} · vùng in {Math.round(printable)} mm</span>
                  <strong>{value.bands.length} dải · {elementCount} phần tử · {value.dataset.fields.length} trường</strong>
                  <span>{issues.length === 0 ? "Không có lỗi kiểm tra" : issues.map((i) => i.message).join(" · ")}</span>
                </div>
              </div>
              <div className="rd-prop-foot">
                <span>
                  {value.bands.length} dải · {elementCount} phần tử
                </span>
                {issues.length === 0
                  ? <span className="rd-ok">
                      <CheckOutlined aria-hidden /> Ổn
                    </span>
                  : <span className="rd-issues"
                      title={issues.map((i) => i.message).join("\n")}>
                      <WarningOutlined aria-hidden /> {issues.length} lỗi
                    </span>}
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
