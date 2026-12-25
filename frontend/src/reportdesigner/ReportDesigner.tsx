import { lazy, Suspense, useEffect, useMemo, useRef, useState } from "react";
import {
  Button, Dropdown, Input, InputNumber, Segmented, Select, Switch, Tooltip,
} from "antd";
import {
  AlignCenterOutlined, AlignLeftOutlined, AlignRightOutlined,
  BarcodeOutlined, BarChartOutlined, BorderInnerOutlined, BorderOutlined,
  CalendarOutlined, CheckOutlined, CheckSquareOutlined, ClockCircleOutlined,
  DashboardOutlined, DatabaseOutlined, DeleteOutlined, DownloadOutlined,
  EditOutlined, EnvironmentOutlined, EyeOutlined, FileTextOutlined,
  FontSizeOutlined, HolderOutlined, LayoutOutlined, LineChartOutlined,
  LinkOutlined, LockOutlined, MinusOutlined, NumberOutlined,
  OrderedListOutlined, PictureOutlined, PlusOutlined, PrinterOutlined, QrcodeOutlined,
  RedoOutlined, SaveOutlined, ScissorOutlined, SearchOutlined,
  TableOutlined, UndoOutlined, WarningOutlined, ZoomInOutlined,
  ZoomOutOutlined,
} from "@ant-design/icons";
import {
  addElement, defaultElement, moveElement, removeElement,
  updateElement, validateLocal,
} from "./designerModel";
import {
  BARCODE_SYMBOLOGIES, CHART_TYPES, ELEMENT_LABELS, MATRIX_AGGREGATIONS,
  mm, PAGE_MM, printableWidthMm,
  type ChartType, type DatasetField, type ElementType, type ReportBand,
  type ReportDefinition, type ReportElement,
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

type PaletteItem = { type: ElementType; icon: React.ReactNode };

/** 23 element types in 5 groups; icon must read as the action at a glance. */
const PALETTE_GROUPS: { label: string; items: PaletteItem[] }[] = [
  {
    label: "Chữ",
    items: [
      { type: "TEXT", icon: <FontSizeOutlined aria-hidden /> },
      { type: "RICH_TEXT", icon: <AlignLeftOutlined aria-hidden /> },
      { type: "HYPERLINK", icon: <LinkOutlined aria-hidden /> },
      { type: "DATE_TIME", icon: <ClockCircleOutlined aria-hidden /> },
    ],
  },
  {
    label: "Dữ liệu",
    items: [
      { type: "FIELD", icon: <DatabaseOutlined aria-hidden /> },
      { type: "TABLE", icon: <TableOutlined aria-hidden /> },
      { type: "MATRIX", icon: <BorderInnerOutlined aria-hidden /> },
      { type: "IMAGE", icon: <PictureOutlined aria-hidden /> },
      { type: "CHECKBOX", icon: <CheckSquareOutlined aria-hidden /> },
      { type: "SIGNATURE", icon: <EditOutlined aria-hidden /> },
      { type: "SUBREPORT", icon: <FileTextOutlined aria-hidden /> },
    ],
  },
  {
    label: "Biểu đồ",
    items: [
      { type: "CHART", icon: <BarChartOutlined aria-hidden /> },
      { type: "SPARKLINE", icon: <LineChartOutlined aria-hidden /> },
      { type: "GAUGE", icon: <DashboardOutlined aria-hidden /> },
      { type: "MAP", icon: <EnvironmentOutlined aria-hidden /> },
    ],
  },
  {
    label: "Mã",
    items: [
      { type: "BARCODE", icon: <BarcodeOutlined aria-hidden /> },
      { type: "QR_CODE", icon: <QrcodeOutlined aria-hidden /> },
    ],
  },
  {
    label: "Trang",
    items: [
      { type: "LINE", icon: <MinusOutlined aria-hidden /> },
      { type: "SHAPE", icon: <BorderOutlined aria-hidden /> },
      { type: "CONTAINER", icon: <LayoutOutlined aria-hidden /> },
      { type: "PAGE_NUMBER", icon: <NumberOutlined aria-hidden /> },
      { type: "PAGE_BREAK", icon: <ScissorOutlined aria-hidden /> },
      { type: "TOC", icon: <OrderedListOutlined aria-hidden /> },
    ],
  },
];

const CHART_TYPE_LABEL: Record<ChartType, string> = {
  COLUMN: "Cột", BAR: "Thanh ngang", LINE: "Đường",
  AREA: "Vùng", PIE: "Tròn", DONUT: "Vành",
};

const AGGREGATION_LABEL: Record<string, string> = {
  SUM: "Tổng", COUNT: "Đếm", AVERAGE: "Trung bình",
  MIN: "Nhỏ nhất", MAX: "Lớn nhất",
};

const normalizeText = (value: string) => value
  .toLowerCase().normalize("NFD").replace(/[\u0300-\u036f]/g, "")
  .replace(/đ/g, "d");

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

/** Canvas mocks: shape only, drawn with SVG/CSS in ds tokens — the real
 * render is the server PDF, these just distinguish types while editing. */

const hashSeed = (value: string) => {
  let hash = 7;
  for (const ch of value) hash = (hash * 31 + ch.charCodeAt(0)) % 9973;
  return hash;
};

function BarcodeMock({ seed, showText, label }: {
  seed: string; showText: boolean; label: string;
}) {
  let state = hashSeed(seed);
  const bars: { x: number; w: number }[] = [];
  let x = 0;
  while (x < 116) {
    state = (state * 37 + 11) % 9973;
    const w = 1 + (state % 3);
    if (state % 4 !== 0) bars.push({ x, w });
    x += w + 1;
  }
  return (
    <span className="rd-mock rd-mock-code">
      <svg viewBox="0 0 120 40" preserveAspectRatio="none" aria-hidden>
        {bars.map((bar, i) => (
          <rect key={i} x={bar.x} y={0} width={bar.w} height={40} />
        ))}
      </svg>
      {showText && <small>{label}</small>}
    </span>
  );
}

function QrMock({ seed }: { seed: string }) {
  const size = 21;
  let state = hashSeed(seed);
  let path = "";
  const finder = (fx: number, fy: number) =>
    `M${fx} ${fy}h7v7h-7zM${fx + 1} ${fy + 1}h5v5h-5zM${fx + 2} ${fy + 2}h3v3h-3z`;
  for (let y = 0; y < size; y++) {
    for (let x = 0; x < size; x++) {
      state = (state * 41 + 17) % 9973;
      const inFinder = (x < 8 && y < 8) || (x > 12 && y < 8)
        || (x < 8 && y > 12);
      if (!inFinder && state % 2 === 0) path += `M${x} ${y}h1v1h-1z`;
    }
  }
  return (
    <span className="rd-mock rd-mock-qr">
      <svg viewBox={`0 0 ${size} ${size}`} aria-hidden>
        <path d={path} />
        <path fillRule="evenodd"
          d={`${finder(0, 0)}${finder(14, 0)}${finder(0, 14)}`} />
      </svg>
    </span>
  );
}

function ChartMock({ chartType, title }: {
  chartType: ChartType; title?: string;
}) {
  const values = [38, 62, 45, 80, 56, 92];
  const points = values.map((v, i) => `${8 + i * 21},${58 - v * 0.52}`).join(" ");
  return (
    <span className="rd-mock rd-mock-chart">
      {title && <strong>{title}</strong>}
      <svg viewBox="0 0 120 64"
        preserveAspectRatio={chartType === "PIE" || chartType === "DONUT"
          ? "xMidYMid meet" : "none"} aria-hidden>
        {(chartType === "COLUMN") && values.map((v, i) => (
          <rect key={i} className="rd-chart-bar"
            x={6 + i * 19} y={60 - v * 0.56} width={12} height={v * 0.56} />
        ))}
        {chartType === "BAR" && values.map((v, i) => (
          <rect key={i} className="rd-chart-bar"
            x={4} y={3 + i * 10} width={v * 1.16} height={6} />
        ))}
        {chartType === "AREA" && (
          <polygon className="rd-chart-area"
            points={`8,60 ${points} 113,60`} />
        )}
        {(chartType === "LINE" || chartType === "AREA") && (
          <polyline className="rd-chart-line" points={points} />
        )}
        {(chartType === "PIE" || chartType === "DONUT") && (
          <>
            <circle className="rd-chart-pie-a" cx={60} cy={32} r={24}
              strokeDasharray="68 83" />
            <circle className="rd-chart-pie-b" cx={60} cy={32} r={24}
              strokeDasharray="45 106" strokeDashoffset={-68} />
            <circle className="rd-chart-pie-c" cx={60} cy={32} r={24}
              strokeDasharray="38 113" strokeDashoffset={-113} />
          </>
        )}
        {chartType !== "PIE" && chartType !== "DONUT" && chartType !== "BAR" && (
          <line className="rd-chart-axis" x1={2} y1={60} x2={118} y2={60} />
        )}
      </svg>
    </span>
  );
}

function SparklineMock() {
  return (
    <span className="rd-mock rd-mock-spark">
      <svg viewBox="0 0 120 36" preserveAspectRatio="none" aria-hidden>
        <polyline className="rd-chart-line"
          points="2,28 20,20 38,24 56,12 74,17 92,7 118,11" />
      </svg>
    </span>
  );
}

function GaugeMock({ min, max }: { min: number; max: number }) {
  return (
    <span className="rd-mock rd-mock-gauge">
      <svg viewBox="0 0 120 72" aria-hidden>
        <path className="rd-gauge-track" d="M14 62 A48 48 0 0 1 106 62" />
        <path className="rd-gauge-value" d="M14 62 A48 48 0 0 1 84 24" />
        <line className="rd-gauge-needle" x1={60} y1={62} x2={82} y2={30} />
        <circle className="rd-gauge-hub" cx={60} cy={62} r={4} />
      </svg>
      <span className="rd-gauge-scale"><small>{min}</small><small>{max}</small></span>
    </span>
  );
}

function MapMock({ label }: { label: string }) {
  return (
    <span className="rd-mock rd-mock-map">
      <svg viewBox="0 0 120 72" preserveAspectRatio="none" aria-hidden>
        <path className="rd-map-road" d="M0 52 C30 40 55 58 82 34 L120 22" />
        <path className="rd-map-road" d="M18 72 C28 44 44 30 70 0" />
        <path className="rd-map-road rd-map-road-soft" d="M0 18 C40 26 78 12 120 40" />
      </svg>
      <EnvironmentOutlined aria-hidden className="rd-map-pin pin-a" />
      <EnvironmentOutlined aria-hidden className="rd-map-pin pin-b" />
      <EnvironmentOutlined aria-hidden className="rd-map-pin pin-c" />
      {label && <small className="rd-map-label">{label}</small>}
    </span>
  );
}

function SignatureMock({ label }: { label: string }) {
  return (
    <span className="rd-mock rd-mock-signature">
      <svg viewBox="0 0 120 36" preserveAspectRatio="none" aria-hidden>
        <path className="rd-signature-line"
          d="M8 26 C22 4 30 34 42 14 C52 0 58 30 72 16 C84 5 92 24 112 12" />
      </svg>
      <small>{label}</small>
    </span>
  );
}

function TocMock({ maxLevel }: { maxLevel: number }) {
  const rows = [
    { level: 1, page: 1 }, { level: 2, page: 2 }, { level: 2, page: 4 },
    { level: 1, page: 6 }, { level: 2, page: 7 }, { level: 3, page: 9 },
  ].filter((row) => row.level <= maxLevel);
  return (
    <span className="rd-mock rd-mock-toc">
      {rows.map((row, i) => (
        <span key={i} className="rd-toc-row"
          style={{ paddingLeft: (row.level - 1) * 14 }}>
          <span className="rd-toc-bar" style={{ width: `${52 - row.level * 8}%` }} />
          <span className="rd-toc-dots" />
          <small>{row.page}</small>
        </span>
      ))}
    </span>
  );
}

function MatrixMock({ rowLabel, colLabel }: {
  rowLabel: string; colLabel: string;
}) {
  return (
    <span className="rd-mock rd-mock-matrix">
      <span className="rd-matrix-row rd-matrix-head">
        <span>{rowLabel}</span><span>{colLabel}</span><span>…</span>
        <span>Tổng</span>
      </span>
      {[0, 1].map((row) => (
        <span key={row} className="rd-matrix-row">
          <span>{rowLabel} {row + 1}</span><span>…</span><span>…</span>
          <span>…</span>
        </span>
      ))}
    </span>
  );
}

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
  const [paletteQuery, setPaletteQuery] = useState("");
  const [leftTab, setLeftTab] = useState<"elements" | "data">("elements");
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

  const paletteGroups = PALETTE_GROUPS
    .map((group) => ({
      ...group,
      items: group.items.filter((item) => {
        const query = normalizeText(paletteQuery.trim());
        return !query
          || normalizeText(ELEMENT_LABELS[item.type]).includes(query)
          || normalizeText(item.type).includes(query)
          || normalizeText(group.label).includes(query);
      }),
    }))
    .filter((group) => group.items.length > 0);

  const fieldLabel = (key?: string) =>
    value.dataset.fields.find((f) => f.key === key)?.label ?? "";

  const elementLabel = (element: ReportElement): string => {
    switch (element.type) {
      case "TEXT":
      case "RICH_TEXT":
      case "HYPERLINK":
      case "SIGNATURE":
        return element.text || ELEMENT_LABELS[element.type];
      case "FIELD":
      case "IMAGE":
      case "DATE_TIME":
      case "BARCODE":
      case "QR_CODE":
      case "GAUGE":
        return fieldLabel(element.expression?.ref)
          || ELEMENT_LABELS[element.type];
      case "CHECKBOX":
        return element.checkbox?.label || ELEMENT_LABELS.CHECKBOX;
      case "CHART":
        return element.chart?.title || ELEMENT_LABELS.CHART;
      case "SUBREPORT":
        return element.subreport?.reportKey || ELEMENT_LABELS.SUBREPORT;
      default:
        return ELEMENT_LABELS[element.type];
    }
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
    switch (element.type) {
      case "LINE":
        return <span className="rd-line" />;
      case "PAGE_NUMBER":
        return <>Trang 1</>;
      case "PAGE_BREAK":
        return (
          <span className="rd-mock rd-mock-break">
            <span className="rd-break-line" />
            <span className="rd-break-chip">
              <ScissorOutlined aria-hidden /> Ngắt trang
            </span>
            <span className="rd-break-line" />
          </span>
        );
      case "FIELD":
        return (
          <span className="rd-field-chip">
            <DatabaseOutlined aria-hidden />
            {elementLabel(element)}
          </span>
        );
      case "TEXT":
        return <>{element.text}</>;
      case "RICH_TEXT":
        return <span className="rd-mock-rich">{element.text}</span>;
      case "HYPERLINK":
        return (
          <span className="rd-mock-link">
            <LinkOutlined aria-hidden /> {elementLabel(element)}
          </span>
        );
      case "DATE_TIME":
        return (
          <span className="rd-mock-datetime">
            <ClockCircleOutlined aria-hidden />
            {element.format?.includes("HH")
              ? "31/12/2026 14:30" : "31/12/2026"}
          </span>
        );
      case "IMAGE":
        return (
          <span className="rd-mock rd-mock-image">
            <PictureOutlined aria-hidden />
            <small>{elementLabel(element)}</small>
          </span>
        );
      case "SHAPE":
        return <span className="rd-mock rd-mock-shape" />;
      case "CONTAINER": {
        const children = element.container?.children ?? [];
        return (
          <span className="rd-mock rd-mock-container">
            <span className="rd-container-head">
              <LayoutOutlined aria-hidden /> Khung chứa
              <small>{children.length} phần tử</small>
            </span>
            {children.length > 0 && (
              <span className="rd-container-children">
                {children.map((child) => (
                  <span key={child.key} className="rd-field-chip">
                    {ELEMENT_LABELS[child.type]}
                  </span>
                ))}
              </span>
            )}
          </span>
        );
      }
      case "TABLE": {
        if (!element.table) return <>{elementLabel(element)}</>;
        const total = element.table.columns.reduce(
          (sum, c) => sum + c.width.value, 0) || 1;
        return (
          <span className="rd-table">
            <span className="rd-table-row rd-table-head">
              {element.table.columns.map((c) => (
                <span key={c.key}
                  style={{ width: `${(c.width.value / total) * 100}%` }}>
                  {c.label}
                </span>
              ))}
            </span>
            {[0, 1].map((row) => (
              <span key={row} className="rd-table-row">
                {element.table!.columns.map((c) => (
                  <span key={c.key}
                    style={{ width: `${(c.width.value / total) * 100}%` }}>
                    {sampleValue(c.key, row + 1)}
                  </span>
                ))}
              </span>
            ))}
          </span>
        );
      }
      case "MATRIX":
        return (
          <MatrixMock
            rowLabel={fieldLabel(element.matrix?.rowField) || "Hàng"}
            colLabel={fieldLabel(element.matrix?.colField) || "Cột"} />
        );
      case "CHART":
        return (
          <ChartMock chartType={element.chart?.chartType ?? "COLUMN"}
            title={element.chart?.title} />
        );
      case "SPARKLINE":
        return <SparklineMock />;
      case "GAUGE":
        return (
          <GaugeMock min={element.gauge?.min ?? 0}
            max={element.gauge?.max ?? 100} />
        );
      case "MAP":
        return <MapMock label={fieldLabel(element.map?.labelField)} />;
      case "BARCODE":
        return (
          <BarcodeMock seed={element.key}
            showText={element.barcode?.showText ?? true}
            label={elementLabel(element)} />
        );
      case "QR_CODE":
        return <QrMock seed={element.key} />;
      case "CHECKBOX":
        return (
          <span className="rd-mock-checkbox">
            <span className="rd-checkbox-box">
              <CheckOutlined aria-hidden />
            </span>
            {elementLabel(element)}
          </span>
        );
      case "SIGNATURE":
        return <SignatureMock label={elementLabel(element)} />;
      case "TOC":
        return <TocMock maxLevel={element.toc?.maxLevel ?? 3} />;
      case "SUBREPORT": {
        const params = element.subreport?.parameters.length ?? 0;
        return (
          <span className="rd-mock rd-mock-subreport">
            <FileTextOutlined aria-hidden />
            <span>{elementLabel(element)}</span>
            {params > 0 && <small>{params} tham số</small>}
          </span>
        );
      }
      default:
        return <>{elementLabel(element)}</>;
    }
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


  type Expr = NonNullable<ReportElement["expression"]>;

  const fieldOptions = (types?: DatasetField["type"][]) => {
    const preferred = types
      ? value.dataset.fields.filter((f) => types.includes(f.type)) : [];
    const list = preferred.length > 0 ? preferred : value.dataset.fields;
    return list.map((f) => ({ value: f.key, label: f.label }));
  };

  const propRow = (label: string, control: React.ReactNode) => (
    <label className="rd-row"><span>{label}</span>{control}</label>
  );

  const fieldSelectRow = (
    label: string, current: string | undefined,
    onChange: (key: string) => void, types?: DatasetField["type"][],
  ) => propRow(label, (
    <Select size="small" showSearch placeholder="Chọn trường"
      aria-label={label} value={current || undefined}
      options={fieldOptions(types)} onChange={onChange} />
  ));

  const exprFieldRow = (
    label: string, expr: Expr | undefined,
    onChange: (expr: Expr) => void, types?: DatasetField["type"][],
  ) => fieldSelectRow(label, expr?.ref,
    (ref) => onChange({ kind: "FIELD", ref }), types);

  const textRow = (
    label: string, current: string, placeholder: string,
    onChange: (text: string) => void, status?: "error",
  ) => propRow(label, (
    <Input size="small" value={current} placeholder={placeholder}
      aria-label={label} status={status}
      onChange={(e) => onChange(e.target.value)} />
  ));

  const numberRow = (
    label: string, current: number, onChange: (value: number) => void,
    min?: number, max?: number,
  ) => propRow(label, (
    <InputNumber size="small" value={current} min={min} max={max}
      aria-label={label} className="rd-number-full"
      onChange={(v) => onChange(v ?? min ?? 0)} />
  ));

  const selectRow = (
    label: string, current: string,
    options: { value: string; label: string }[],
    onChange: (value: string) => void,
  ) => propRow(label, (
    <Select size="small" aria-label={label} value={current}
      options={options} onChange={onChange} />
  ));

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
        {/* Palette / data */}
        {mode === "design" && (
          <aside className="rd-panel rd-palette" aria-label="Phần tử và dữ liệu">
            <div className="rd-left-tabs">
              <Segmented block size="small" value={leftTab}
                onChange={(v) => setLeftTab(v as "elements" | "data")}
                options={[
                  { value: "elements", label: "Phần tử" },
                  { value: "data", label: "Dữ liệu" },
                ]} />
            </div>
            {leftTab === "elements" ? (
              <>
                <div className="rd-palette-search">
                  <Input size="small" allowClear
                    prefix={<SearchOutlined aria-hidden />}
                    placeholder="Tìm phần tử" aria-label="Tìm phần tử"
                    value={paletteQuery}
                    onChange={(e) => setPaletteQuery(e.target.value)} />
                </div>
                <div className="rd-palette-scroll">
                  {paletteGroups.length === 0 ? (
                    <div className="rd-empty">
                      <SearchOutlined aria-hidden />
                      <span>Không tìm thấy phần tử</span>
                    </div>
                  ) : paletteGroups.map((group) => (
                    <div key={group.label} className="rd-palette-group">
                      <div className="rd-palette-group-head">{group.label}</div>
                      <div className="rd-palette-grid">
                        {group.items.map((item) => (
                          <button key={item.type} type="button"
                            draggable={!readOnly}
                            className="rd-tile" disabled={readOnly}
                            title={`Thêm ${ELEMENT_LABELS[item.type].toLowerCase()} vào dải đang chọn`}
                            onDragStart={(e) => e.dataTransfer.setData(
                              "text/report-element", item.type)}
                            onClick={() => activeBandKey
                              && addToBand(activeBandKey, item.type)}>
                            <span className="rd-tile-icon">{item.icon}</span>
                            <span className="rd-tile-label">
                              {ELEMENT_LABELS[item.type]}
                            </span>
                          </button>
                        ))}
                      </div>
                    </div>
                  ))}
                </div>
              </>
            ) : (
              <>
                <div className="rd-source">
                  {dataSources.length > 0 ? (
                    <Select size="small" showSearch className="rd-source-select"
                      aria-label="Nguồn dữ liệu"
                      placeholder="Chọn nguồn dữ liệu"
                      value={value.dataset.sourceKey || undefined}
                      options={dataSources.map((source) => ({
                        value: source.key, label: source.label,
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
                        dataset: {
                          ...value.dataset, sourceKey: e.target.value,
                        },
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
                    <div key={field.key} className="rd-field"
                      draggable={!readOnly}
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
              </>
            )}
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
                        {selected.type === "TEXT" && textRow(
                          "Nội dung", selected.text ?? "", "Nhãn chữ",
                          (text) => patchSelected({ text }))}
                        {selected.type === "RICH_TEXT" && propRow("Nội dung", (
                          <Input.TextArea size="small" rows={5}
                            value={selected.text ?? ""}
                            placeholder="Đoạn văn bản" aria-label="Nội dung"
                            onChange={(e) => patchSelected({
                              text: e.target.value,
                            })} />
                        ))}
                        {selected.type === "FIELD" && exprFieldRow(
                          "Trường", selected.expression,
                          (expression) => patchSelected({ expression }))}
                        {selected.type === "IMAGE" && exprFieldRow(
                          "Trường ảnh", selected.expression,
                          (expression) => patchSelected({ expression }),
                          ["IMAGE_REF"])}
                        {selected.type === "DATE_TIME" && (
                          <>
                            {exprFieldRow("Trường", selected.expression,
                              (expression) => patchSelected({ expression }),
                              ["DATETIME", "DATE"])}
                            {selectRow("Hiển thị", selected.format ?? "",
                              FORMAT_PRESETS,
                              (format) => patchSelected({
                                format: format || undefined,
                              }))}
                          </>
                        )}
                        {selected.type === "HYPERLINK" && (
                          <>
                            {textRow("Nhãn", selected.text ?? "",
                              "Xem chi tiết",
                              (text) => patchSelected({ text }))}
                            {textRow("Địa chỉ",
                              selected.hyperlink?.url ?? "",
                              "https://…",
                              (url) => patchSelected({ hyperlink: { url } }),
                              selected.hyperlink?.url
                                && !selected.hyperlink.url.startsWith("https://")
                                ? "error" : undefined)}
                          </>
                        )}
                        {selected.type === "CHECKBOX" && (
                          <>
                            {textRow("Nhãn", selected.checkbox?.label ?? "",
                              "Đã duyệt",
                              (label) => patchSelected({
                                checkbox: { label },
                              }))}
                            {exprFieldRow("Trường", selected.expression,
                              (expression) => patchSelected({ expression }),
                              ["BOOLEAN"])}
                          </>
                        )}
                        {selected.type === "SIGNATURE" && textRow(
                          "Người ký", selected.text ?? "", "Người ký",
                          (text) => patchSelected({ text }))}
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
                        {selected.type === "MATRIX" && selected.matrix && (
                          <>
                            {fieldSelectRow("Hàng", selected.matrix.rowField,
                              (rowField) => patchSelected({
                                matrix: { ...selected.matrix!, rowField },
                              }))}
                            {fieldSelectRow("Cột", selected.matrix.colField,
                              (colField) => patchSelected({
                                matrix: { ...selected.matrix!, colField },
                              }))}
                            {exprFieldRow("Giá trị",
                              selected.matrix.valueExpression,
                              (valueExpression) => patchSelected({
                                matrix: {
                                  ...selected.matrix!, valueExpression,
                                },
                              }), ["NUMBER", "MONEY"])}
                            {selectRow("Tổng hợp", selected.matrix.aggregation,
                              MATRIX_AGGREGATIONS.map((a) => ({
                                value: a, label: AGGREGATION_LABEL[a],
                              })),
                              (aggregation) => patchSelected({
                                matrix: {
                                  ...selected.matrix!,
                                  aggregation: aggregation as
                                    typeof selected.matrix.aggregation,
                                },
                              }))}
                          </>
                        )}
                        {selected.type === "CHART" && selected.chart && (
                          <>
                            {selectRow("Dạng", selected.chart.chartType,
                              CHART_TYPES.map((t) => ({
                                value: t, label: CHART_TYPE_LABEL[t],
                              })),
                              (chartType) => patchSelected({
                                chart: {
                                  ...selected.chart!,
                                  chartType: chartType as ChartType,
                                },
                              }))}
                            {textRow("Tiêu đề", selected.chart.title ?? "",
                              "Biểu đồ",
                              (title) => patchSelected({
                                chart: { ...selected.chart!, title },
                              }))}
                            {exprFieldRow("Nhóm",
                              selected.chart.categoryExpression,
                              (categoryExpression) => patchSelected({
                                chart: {
                                  ...selected.chart!, categoryExpression,
                                },
                              }))}
                            {exprFieldRow("Giá trị",
                              selected.chart.valueExpression,
                              (valueExpression) => patchSelected({
                                chart: {
                                  ...selected.chart!, valueExpression,
                                },
                              }), ["NUMBER", "MONEY"])}
                          </>
                        )}
                        {selected.type === "SPARKLINE" && selected.sparkline && (
                          <>
                            {exprFieldRow("Nhóm",
                              selected.sparkline.categoryExpression,
                              (categoryExpression) => patchSelected({
                                sparkline: {
                                  ...selected.sparkline!, categoryExpression,
                                },
                              }))}
                            {exprFieldRow("Giá trị",
                              selected.sparkline.valueExpression,
                              (valueExpression) => patchSelected({
                                sparkline: {
                                  ...selected.sparkline!, valueExpression,
                                },
                              }), ["NUMBER", "MONEY"])}
                          </>
                        )}
                        {selected.type === "GAUGE" && selected.gauge && (
                          <>
                            {exprFieldRow("Giá trị", selected.expression,
                              (expression) => patchSelected({ expression }),
                              ["NUMBER", "MONEY"])}
                            {numberRow("Nhỏ nhất", selected.gauge.min,
                              (min) => patchSelected({
                                gauge: { ...selected.gauge!, min },
                              }))}
                            {numberRow("Lớn nhất", selected.gauge.max,
                              (max) => patchSelected({
                                gauge: { ...selected.gauge!, max },
                              }))}
                          </>
                        )}
                        {selected.type === "MAP" && selected.map && (
                          <>
                            {fieldSelectRow("Vĩ độ",
                              selected.map.latitudeField,
                              (latitudeField) => patchSelected({
                                map: { ...selected.map!, latitudeField },
                              }), ["NUMBER"])}
                            {fieldSelectRow("Kinh độ",
                              selected.map.longitudeField,
                              (longitudeField) => patchSelected({
                                map: { ...selected.map!, longitudeField },
                              }), ["NUMBER"])}
                            {fieldSelectRow("Nhãn", selected.map.labelField,
                              (labelField) => patchSelected({
                                map: { ...selected.map!, labelField },
                              }))}
                          </>
                        )}
                        {selected.type === "BARCODE" && selected.barcode && (
                          <>
                            {selectRow("Chuẩn mã", selected.barcode.symbology,
                              BARCODE_SYMBOLOGIES.map((s) => ({
                                value: s, label: s,
                              })),
                              (symbology) => patchSelected({
                                barcode: {
                                  ...selected.barcode!,
                                  symbology: symbology as
                                    typeof selected.barcode.symbology,
                                },
                              }))}
                            {exprFieldRow("Trường", selected.expression,
                              (expression) => patchSelected({ expression }))}
                            {propRow("Hiện mã", (
                              <Switch size="small"
                                checked={selected.barcode.showText}
                                aria-label="Hiện mã"
                                onChange={(showText) => patchSelected({
                                  barcode: { ...selected.barcode!, showText },
                                })} />
                            ))}
                          </>
                        )}
                        {selected.type === "QR_CODE" && exprFieldRow(
                          "Trường", selected.expression,
                          (expression) => patchSelected({ expression }))}
                        {selected.type === "TOC" && selected.toc && numberRow(
                          "Cấp tối đa", selected.toc.maxLevel,
                          (maxLevel) => patchSelected({ toc: { maxLevel } }),
                          1, 6)}
                        {selected.type === "SUBREPORT" && selected.subreport && (
                          <>
                            {textRow("Báo cáo",
                              selected.subreport.reportKey, "Mã báo cáo con",
                              (reportKey) => patchSelected({
                                subreport: {
                                  ...selected.subreport!, reportKey,
                                },
                              }))}
                            <div className="rd-params">
                              {selected.subreport.parameters.map((param, i) => (
                                <div key={i} className="rd-param">
                                  <Input size="small" value={param.key}
                                    placeholder="Tham số"
                                    aria-label={`Tên tham số ${i + 1}`}
                                    onChange={(e) => {
                                      const parameters = selected.subreport!
                                        .parameters.map((p, j) => j === i
                                          ? { ...p, key: e.target.value } : p);
                                      patchSelected({
                                        subreport: {
                                          ...selected.subreport!, parameters,
                                        },
                                      });
                                    }} />
                                  <Select size="small" showSearch
                                    placeholder="Trường"
                                    aria-label={`Trường tham số ${i + 1}`}
                                    value={param.expression?.ref || undefined}
                                    options={fieldOptions()}
                                    onChange={(ref) => {
                                      const parameters = selected.subreport!
                                        .parameters.map((p, j) => j === i
                                          ? {
                                            ...p,
                                            expression: {
                                              kind: "FIELD" as const, ref,
                                            },
                                          } : p);
                                      patchSelected({
                                        subreport: {
                                          ...selected.subreport!, parameters,
                                        },
                                      });
                                    }} />
                                  <Tooltip title="Xoá tham số">
                                    <Button type="text" size="small" danger
                                      aria-label="Xoá tham số"
                                      icon={<DeleteOutlined aria-hidden />}
                                      onClick={() => patchSelected({
                                        subreport: {
                                          ...selected.subreport!,
                                          parameters: selected.subreport!
                                            .parameters.filter(
                                              (_, j) => j !== i),
                                        },
                                      })} />
                                  </Tooltip>
                                </div>
                              ))}
                              <Button size="small" type="dashed" block
                                icon={<PlusOutlined aria-hidden />}
                                onClick={() => patchSelected({
                                  subreport: {
                                    ...selected.subreport!,
                                    parameters: [
                                      ...selected.subreport!.parameters,
                                      { key: "" },
                                    ],
                                  },
                                })}>
                                Thêm tham số
                              </Button>
                            </div>
                          </>
                        )}
                        {selected.type === "CONTAINER" && (
                          (selected.container?.children.length ?? 0) === 0 ? (
                            <div className="rd-empty rd-empty-inline">
                              <LayoutOutlined aria-hidden />
                              <span>Chưa có phần tử trong khung</span>
                            </div>
                          ) : (
                            <div className="rd-child-list">
                              {selected.container!.children.map((child) => (
                                <div key={child.key} className="rd-child">
                                  <span>{ELEMENT_LABELS[child.type]}</span>
                                  <small>{elementLabel(child)}</small>
                                </div>
                              ))}
                            </div>
                          )
                        )}
                        {(selected.type === "LINE"
                          || selected.type === "SHAPE"
                          || selected.type === "PAGE_NUMBER"
                          || selected.type === "PAGE_BREAK") && (
                          <p className="rd-muted">
                            {ELEMENT_LABELS[selected.type]}
                          </p>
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
