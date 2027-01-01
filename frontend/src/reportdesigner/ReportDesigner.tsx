import {
  Component, Suspense, lazy, useCallback, useEffect, useMemo,
  useRef, useState, type ReactNode,
} from "react";
import {
  AutoComplete,
  Button, Checkbox, DatePicker, Drawer, Dropdown, Input, InputNumber, Modal, Segmented,
  Select, Switch, Tooltip,
} from "antd";
import {
  AlignCenterOutlined, AlignLeftOutlined, AlignRightOutlined,
  ArrowDownOutlined, ArrowRightOutlined, ArrowUpOutlined,
  AreaChartOutlined, BorderOuterOutlined, CheckSquareOutlined,
  DashboardOutlined, EnvironmentOutlined, FileTextOutlined,
  LinkOutlined, OrderedListOutlined, PrinterOutlined,
  ApartmentOutlined, AppstoreOutlined, BarcodeOutlined, BoldOutlined,
  BorderOutlined, CalculatorOutlined, CalendarOutlined, CheckOutlined,
  CloseCircleOutlined, CodeOutlined, ColumnHeightOutlined, ColumnWidthOutlined, CopyOutlined, DownOutlined, LeftOutlined, RightOutlined, DatabaseOutlined, DeleteOutlined, HistoryOutlined,
  DownloadOutlined, EditOutlined, EyeOutlined, FontSizeOutlined, HeatMapOutlined,
  DeleteColumnOutlined, FunctionOutlined, HolderOutlined, InsertRowLeftOutlined,
  InsertRowRightOutlined, ItalicOutlined, LayoutOutlined, StrikethroughOutlined,
  UnderlineOutlined,
  LineChartOutlined, LockOutlined, MinusOutlined, MoreOutlined, NumberOutlined,
  PictureOutlined, PlusOutlined, QrcodeOutlined,
  InfoCircleOutlined, PlayCircleOutlined, QuestionCircleOutlined,
  RedoOutlined, SendOutlined,
  SaveOutlined, ScissorOutlined, SearchOutlined,
  SnippetsOutlined, TableOutlined, UndoOutlined, UploadOutlined, VerticalAlignBottomOutlined,
  VerticalAlignMiddleOutlined, VerticalAlignTopOutlined, WarningOutlined,
  AccountBookOutlined, DashboardOutlined as DashboardIcon,
  GroupOutlined, TeamOutlined, UngroupOutlined,
  WalletOutlined,
  ZoomInOutlined, ZoomOutOutlined,
} from "@ant-design/icons";
import {
  AGGREGATE_LABEL, TEMPLATE_LABEL, addBand, addElement, addPaletteElement, addTotal,
  allDatasetFields,
  bandFlowRows,
  applyTemplate, businessFieldLabel, defaultElement,
  duplicateElements, elementDisplayName,
  elementStyle, expressionLabel, fieldLabel, moveElements,
  moveBand, normalizeSearch, patchElementStyle,
  parseSampleJson, placementBandKey, placementNotice,
  previewExpression, removeBand,
  setPagelessEnabled,
  removeElements, removeTotal, resetElementStyle, resizeElement,
  fitContentToPage, resizeTablesForPage,
  amountWordsTotalColumns, amountWordsTotalExpression,
  effectiveGroupPageBreakPolicy, normalizedFooterExpression,
  patchVariable, sampleValue, withColumnExpression,
  CHART_SERIES_COLORS, draftBlockingIssues, isIndexLikeField,
  evalSampleRow, isQuantityLikeField,
  SYSTEM_FIELD_KEYS,
  nextZoomStep,
  subtotalLabelText, footerLabelSpan, hasTableFooter,
  paddingMmToPt, paddingPtToMm, withHeaderCellStyle,
  withHeaderFontSize,
  setDynamicColumn, setGroupDisplayMode, setGroups,
  setStaticImage, snapRect,
  uniqueKey, uniqueKeyFrom, updateBand, updateElement, withChartType,
  chartHasAxisSection, fontSizeOverrideChanged,
  validateLocal, type Aggregate, type ElementRef, type Guide,
  type LocalIssue, type ResizeHandle, type TemplateKey,
} from "./designerModel";
import {
  AGGREGATION_LABEL, BAND_ADDABLE, BAND_LABEL, CHART_TYPE_LABEL,
  ELEMENT_LABEL, EXPORT_LABEL,
  FIELD_TYPE_LABEL, FORMAT_PRESETS, PARAM_TYPE_LABEL,
  type ReportExportFormat,
} from "./designerUi";
import dayjs from "dayjs";
import { ExpressionBuilder } from "./ExpressionBuilder";
import {
  TABLE_STYLE_GALLERY, alignElements, applyTableStyleGallery,
  datasetTableElement, distributeElements, dropFieldOnElement,
  outlineTreeKey,
} from "./designerUx";
import { useModalFocusTrap } from "./modalFocusTrap";
import {
  applyPermissionDraft, emptyPermissionDraft,
  permissionDraftFrom, permissionSummary,
  PERMISSION_LABEL_KEYS, type PermissionDraft,
} from "./permissionSummary";
import type {
  ReportPermissionAction,
} from "./reportTypes";
import {
  elementIssueSeverity, groupElements, mmToPt, ptToMm,
  reorderElement, snapMoveBox, snapResizeDelta, ungroupElement,
} from "./canvasOps";
import {
  hyperlinkUrlIssue,
} from "./reportTypes";
import { TableWizard } from "./TableWizard";
import { TableSemanticsPanel } from "./TableSemanticsPanel";
import PagelessViewer from "./PagelessViewer";
import {
  aggregateDecimal, formatDecimalPattern, patternScale,
} from "./decimal";
import {
  applyParameterChange, initialParameterValues,
  isParameterMissing, parameterSubmitValues,
  visibleParameterOptions,
} from "./parameterLogic";
import { StyleBookmarkPanel } from "./StyleBookmarkPanel";
import {
  REPORT_LIMITS, barcodeLiteralMaxLength, canAdd, canAddDatasetFilter,
  canAddSecondary, canRemove, clampContainerChildGeometry, clampFormat,
  clampGaugeMax, clampGaugeMin, clampLength, containerChildGeometryMax,
  detailFieldSeed, excludeUsedOptions, firstFieldKeyOfTypes,
  groupBandAvailable, isValidParameterDefault, mergeBag,
} from "./reportLimits";
import { PropRowGate, PropSection } from "./PropSection";
import {
  chartAxisScaleChanged, chartAxisTitleChanged,
  chartDataLabelsChanged, chartGridlinesChanged,
  chartLegendPositionChanged, chartLegendShowChanged,
  chartShowLegendDefault, groupDisplayChanged, styleKeyChanged,
  switchChanged,
} from "./propChanged";
import {
  TEXT_BEARING_TYPES, displaySectionApplies, frameSectionApplies,
  isSystemField, propSearchMatches, styleBookmarkApplies,
  type PropMode,
} from "./propertiesRegistry";
import SourcePanel from "./SourcePanel";
import { definitionSourceText } from "./sourcePanelLogic";
import {
  ReportBarcode, ReportImage, ReportQrCode,
} from "./ReportMedia";
import {
  buildGroupRowPlan, displayModeOf, nestedConfigOf,
} from "./groupDisplay";
import {
  addComputedTableColumn, addTableColumn, deleteTableColumn,
  moveTableColumn, repairTableReferences,
  nativeSubDatasetView, nativeSubDatasetViews, tableOutline,
  type TableOpResult,
} from "./tableOps";
import { parseRichText } from "./elementRender";
import {
  DONG_SIGN, DONG_SUFFIX, SEARCH_KEYWORDS,
} from "./messages/searchKeywords";
import type { PagelessFeedFn } from "./pagelessWindow";
import {
  ELEMENT_GROUPS, filterCatalog,
} from "./elementCatalog";
import {
  BARCODE_SYMBOLOGIES, BARCODE_SYMBOLOGY_LABELS, CHART_TYPES,
  CROSSTAB_AGGREGATIONS,
  FILTER_OPERATORS, MATRIX_AGGREGATIONS,
  REPORT_FONT_FAMILIES, REPORT_PERMISSION_ACTIONS,
  VARIABLE_CALCULATIONS, VARIABLE_EVALUATION_TIMES,
  VARIABLE_SCOPES,
  mm, pageSizeMm, printableHeightMm, printableWidthMm,
  reportFontCss, rotationCss, tableBorderCss, tableCellCss,
  commonHeaderCell, sectionHeadingCss, summaryRowCss,
  tableStyleOf,
  type ElementType, type Expression, type ReportBand,
  type ColumnGroup, type ReportDefinition, type ReportElement,
  type ReportParameter, type ReportVariable,
  type TableBorderPreset, type TableProps, type TableStyleProps, type TableWrapMode,
} from "./reportTypes";
import {
  addColumnGroup, cellClassOf, columnContentMinMm,
  contentProfileFromRows, effectiveAlign, fitFontSizePt, groupRowCells,
  isFormattedValueColumn, layoutPercents,
  moveColumnGroup, removeColumnGroup, setColumnWidth,
  solveTableLayout, updateColumnGroup,
} from "./columnLayout";
import { t, useLocale } from "../i18n";
import { OVERFLOW_POLICIES } from "./reportTypes";
import {
  guillocheSheetStyle, isGuillochePage, pageBackgroundColor,
} from "./reportPageBackground";
import { ScrollCue } from "../components/ui";
import {
  LEFT_PANEL_DEFAULT_WIDTH, LEFT_PANEL_MIN_WIDTH,
  LEFT_PANEL_STORAGE_KEY, clampLeftPanelWidth,
  leftPanelMaxWidth, leftPanelWidthForKey,
  parseStoredLeftPanelWidth,
} from "./leftPanel";
import "./reportDesigner.css";

const PreviewPane = lazy(() => import("./PreviewPane"));

/** Paired F1/F3: a lazy-chunk/worker failure in the PDF preview
 * (useCallback null, worker 403) used to blank the whole designer.
 * Contain it: preview shows a retryable notice, design/pageless
 * and the toolbar stay alive. */
class PreviewErrorBoundary extends Component<
  { fallback: ReactNode; children: ReactNode },
  { failed: boolean }> {
  state = { failed: false };
  static getDerivedStateFromError() { return { failed: true }; }
  componentDidCatch() { /* contained: fallback carries retry */ }
  render() {
    return this.state.failed ? this.props.fallback
      : this.props.children;
  }
}

/**
 * Report designer (desktop): contextual toolbar, left rail
 * Phần tử/Dữ liệu/Cấu trúc/Mẫu, band canvas (pill dải, không cột
 * nhãn ngoài rìa) with ruler/margin/grid/snap, pageless scroll view,
 * right Thuộc tính Cơ bản/Nâng cao with fx + reset, Error List
 * click-to-fix, status bar. Preview is the server-rendered PDF.
 * Edits the canonical schema only; dataset resolution, RBAC and audit
 * stay server-side. Dashboard (Tổng quan) is a separate surface.
 */

const BASE_PX_PER_MM = 3.2;
export type { ReportExportFormat };

export type ReportDesignerProps = {
  value: ReportDefinition;
  onChange: (next: ReportDefinition) => void;
  onPreview?: (def: ReportDefinition,
    parameters: Record<string, unknown>) => void;
  /** Design-time sample preview (rows labelled sample, watermarked);
   * never used for print/export. */
  onSamplePreview?: (def: ReportDefinition,
    rows: Record<string, unknown>[]) => void;
  onExport?: (def: ReportDefinition, format: ReportExportFormat,
    parameters: Record<string, unknown>) => void | Promise<void>;
  onPrint?: (def: ReportDefinition,
    parameters: Record<string, unknown>) => void | Promise<void>;
  onSave?: (def: ReportDefinition) => void;
  onPublish?: (def: ReportDefinition) => void;
  dirty?: boolean;
  saving?: boolean;
  readOnly?: boolean;
  permissionDenied?: boolean;
  previewUrl?: string | null;
  /** Server X-Report-Mode: "sample" when preview fell back to
   * synthetic rows (no EXPORT grant / sample rows); labelled in UI. */
  previewMode?: string | null;
  previewLoading?: boolean;
  previewError?: string | null;
  dataSources?: { key: string; label: string }[];
  onDataSourceChange?: (sourceKey: string) => void;
  /** R7 BLIND-01: fresh-tenant CTA to create a record type /
   *  data source; absent hides the CTA (never a dead end). */
  onCreateDataSource?: () => void;
  /** R7 BLIND-05: autosave draft scope tenant+user+report;
   *  absent disables local draft autosave. Sample rows are
   *  never part of the stored definition. */
  draftKey?: string;
  /** PARITY28-B: catalog fields for an added table's own
   * source, without changing the report dataset. */
  onLoadTableSourceFields?: (sourceKey: string)
    => Promise<import("./reportTypes").DatasetField[]>;
  /** Server row feed cho Pageless (du lieu that theo trang
   * cursor); khong co thi viewer chi du lieu mau co nhan. */
  pagelessFeed?: PagelessFeedFn;
  subreportOptions?: { key: string; label: string;
    parameters?: { key: string; label: string }[] }[];
  subreportOptionsLoading?: boolean;
  /** Lazy parameter load for a picked subreport whose definition
   *  has not been read yet (QAD-D4 progressive picker). */
  onLoadSubreportParameters?: (reportKey: string) =>
    Promise<{ key: string; label: string }[]>;
  /** Tenant admin: may edit the per-report ACL. The server
   *  refuses ACL replacement for anyone else, so the section
   *  renders read-only instead of collecting a doomed edit. */
  canManageReportAcl?: boolean;
  /** Version history from the report store (server RBAC/audit);
   *  absent hides the history button. Read-only: no restore here. */
  onLoadVersions?: () => Promise<{ version: number; status: string }[]>;
  /** Generated JasperReports JRXML for the current definition. */
  onLoadJrxml?: (def: ReportDefinition) => Promise<{
    jrxml: string; losses: string[] }>;
  /** Admin JRXML import preview only; the designer shows
   *  inventory/loss/findings and applies on explicit confirm. */
  onImportJrxml?: (jrxml: string) => Promise<{
    definition: ReportDefinition | null;
    inventory: Record<string, unknown>;
    losses: string[]; findings: string[];
  }>;
  /** Source tab (PARITY28-D D4): validate/apply definition
   *  source server-side; absent hides the Source tab. */
  onValidateSource?: (text: string) => Promise<{
    valid: boolean;
    errors: { code: string; path: string; message: string;
      line: number; column: number }[];
    contentHash: string | null;
  }>;
  onApplySource?: (text: string, currentHash: string | null,
    confirmOverwrite: boolean) => Promise<{
    definition: ReportDefinition;
    contentHash: string;
    notes: string[];
  }>;
  /** Identity for shared-style/tenant-font panels (lane D);
   *  absent hides those server-backed sections. */
  identity?: import("../api/types").Identity;
};

type Mode = "design" | "pageless" | "preview";
type LeftTab = "add" | "data" | "structure" | "templates" | "source";

const ELEMENT_ICON: Record<ElementType, React.ReactNode> = {
  TEXT: <FontSizeOutlined aria-hidden />,
  RICH_TEXT: <FileTextOutlined aria-hidden />,
  SIGNATURE: <EditOutlined aria-hidden />,
  HYPERLINK: <LinkOutlined aria-hidden />,
  DATE_TIME: <CalendarOutlined aria-hidden />,
  FIELD: <DatabaseOutlined aria-hidden />,
  TABLE: <TableOutlined aria-hidden />,
  MATRIX: <AppstoreOutlined aria-hidden />,
  CROSSTAB: <HeatMapOutlined aria-hidden />,
  SPI: <HeatMapOutlined aria-hidden />,
  CHECKBOX: <CheckSquareOutlined aria-hidden />,
  CHART: <LineChartOutlined aria-hidden />,
  SPARKLINE: <AreaChartOutlined aria-hidden />,
  GAUGE: <DashboardOutlined aria-hidden />,
  MAP: <EnvironmentOutlined aria-hidden />,
  BARCODE: <BarcodeOutlined aria-hidden />,
  QR_CODE: <QrcodeOutlined aria-hidden />,
  IMAGE: <PictureOutlined aria-hidden />,
  LINE: <MinusOutlined aria-hidden />,
  SHAPE: <BorderOutlined aria-hidden />,
  CONTAINER: <BorderOuterOutlined aria-hidden />,
  PAGE_NUMBER: <NumberOutlined aria-hidden />,
  PAGE_BREAK: <ScissorOutlined aria-hidden />,
  TOC: <OrderedListOutlined aria-hidden />,
  SUBREPORT: <SnippetsOutlined aria-hidden />,
};

const HANDLES: ResizeHandle[] = ["nw", "n", "ne", "e", "se", "s", "sw", "w"];

/** Stable JSON (sorted keys) for autosave base comparison. */
function canonicalJson(value: unknown): string {
  if (value === null || typeof value !== "object") {
    return JSON.stringify(value) ?? "null";
  }
  if (Array.isArray(value)) {
    return `[${value.map(canonicalJson).join(",")}]`;
  }
  const entries = Object.entries(value as Record<string, unknown>)
    .filter(([, v]) => v !== undefined)
    .sort(([a], [b]) => (a < b ? -1 : a > b ? 1 : 0));
  return `{${entries.map(([k, v]) =>
    `${JSON.stringify(k)}:${canonicalJson(v)}`).join(",")}}`;
}

function footerSample(def: ReportDefinition, column: {
  key?: string; label: string; expression?: Expression;
  footerExpression?: Expression;
  groupFooterExpression?: Expression;
  format?: string;
}, sampleRows?: Record<string, unknown>[] | null): string {
  // PAIRED28-C3 F2: total over the column detail expression
  // (computed column included), not the raw field sharing the key.
  const expr = normalizedFooterExpression(
    column as Parameters<typeof normalizedFooterExpression>[0])
    ?? column.groupFooterExpression ?? column.footerExpression;
  if (!expr?.function) return "";
  // R7 BLIND-03: no entered sample rows -> no invented grand
  // total on canvas (the old invented ghost total).
  if (!sampleRows?.length) return "\u2014";
  const argField = expr.args?.[0]?.kind === "FIELD"
    ? expr.args[0].ref : undefined;
  // T3 L32: null/invalid sample cells are excluded, never
  // fabricated as 0 (COUNT/AVERAGE/MIN included), matching
  // Pageless dash-on-null and Jasper blank/null-excluded
  // totals. aggregateDecimal is the one null-safe oracle.
  const rawValues = argField
    ? sampleRows.map((row) => row[argField] as
        string | number | null | undefined)
    : (() => {
        const inner = expr.args?.[0];
        return inner ? sampleRows.map((row) =>
          evalSampleRow(def, inner, row) as
            string | number | null | undefined) : [];
      })();
  if (!rawValues.length) return "\u2014";
  const total = aggregateDecimal(
    rawValues, expr.function as never,
    expr.function === "SUM" ? patternScale(column.format) : null);
  if (total === null) return "\u2014";
  return column.format
    ? formatDecimalPattern(total, column.format) ?? total
    : new Intl.NumberFormat(def.locale,
        { maximumFractionDigits: 2 }).format(Number(total));
}

export default function ReportDesigner({
  value, onChange, onPreview, onSamplePreview, onExport, onPrint, onSave,
  onPublish, onLoadJrxml, onImportJrxml,
  onValidateSource, onApplySource,
  dirty = false, saving = false, readOnly = false,
  permissionDenied = false,
  previewUrl = null, previewLoading = false, previewError = null,
  previewMode = null,
  dataSources = [], onDataSourceChange, onCreateDataSource,
  draftKey, pagelessFeed,
  onLoadTableSourceFields,
  subreportOptions = [], subreportOptionsLoading = false,
  onLoadSubreportParameters,
  canManageReportAcl = false, onLoadVersions, identity,
}: ReportDesignerProps) {
  useLocale();
  const locked = readOnly || permissionDenied;
  const [mode, setMode] = useState<Mode>("design");
  const [leftTab, setLeftTab] = useState<LeftTab>("add");
  // Source tab mount state (integrator): panel remounts per
  // nonce with the definition at open time; currentHash is
  // the server hash of that definition (H-9 overwrite guard).
  const [sourceNonce, setSourceNonce] = useState(0);
  const [sourceHash, setSourceHash] = useState<string | null>(null);
  const sourceBaseRef = useRef<ReportDefinition | null>(null);
  const sourceAppliedRef = useRef<ReportDefinition | null>(null);
  const [leftWidth, setLeftWidth] = useState(() => {
    try {
      return parseStoredLeftPanelWidth(
        localStorage.getItem(LEFT_PANEL_STORAGE_KEY));
    } catch {
      return LEFT_PANEL_DEFAULT_WIDTH;
    }
  });
  const [workspaceWidth, setWorkspaceWidth] = useState(0);
  const [resizingLeft, setResizingLeft] = useState(false);
  const workspaceRef = useRef<HTMLDivElement>(null);
  const leftDragRef = useRef<{ startX: number; startWidth: number }
    | null>(null);
  const leftMaxWidth = leftPanelMaxWidth(workspaceWidth);
  const effectiveLeftWidth = clampLeftPanelWidth(
    leftWidth, leftMaxWidth);
  useEffect(() => {
    try {
      localStorage.setItem(LEFT_PANEL_STORAGE_KEY, String(leftWidth));
    } catch { /* storage blocked: width still applies this session */ }
  }, [leftWidth]);
  useEffect(() => {
    const el = workspaceRef.current;
    if (!el || typeof ResizeObserver === "undefined") return undefined;
    const observer = new ResizeObserver(() =>
      setWorkspaceWidth(el.clientWidth));
    observer.observe(el);
    setWorkspaceWidth(el.clientWidth);
    return () => observer.disconnect();
  }, []);
  const [selection, setSelection] = useState<ElementRef[]>([]);
  // Container child clicked on canvas: selection stays the
  // container (children are not addressable elements), the
  // properties panel highlights + focuses that child's row.
  const [containerChild, setContainerChild] = useState<{
    elementKey: string; childKey: string;
  } | null>(null);
  const [bandKey, setBandKey] = useState<string | null>(null);
  // F C5: band chosen by clicking its pill is explicit; tile
  // clicks must honour it instead of implicit placement.
  const [bandExplicit, setBandExplicit] = useState(false);
  const [zoom, setZoom] = useState(1);
  const [unit, setUnit] = useState<"mm" | "pt">("mm");
  const [grid, setGrid] = useState(true);
  const [snap, setSnap] = useState(true);
  const [rulers, setRulers] = useState(true);
  const [guides, setGuides] = useState<Guide[]>([]);
  const [marquee, setMarquee] = useState<{
    x: number; y: number; width: number; height: number;
  } | null>(null);
  const [collapsed, setCollapsed] = useState<Set<string>>(new Set());
  const [collapsedGroups, setCollapsedGroups] =
    useState<Set<string>>(new Set());
  const [dropBandKey, setDropBandKey] = useState<string | null>(null);
  const [dropElementKey, setDropElementKey] = useState<string | null>(null);
  const [dropStatus, setDropStatus] = useState("");
  const [designerNotice, setDesignerNotice] = useState<
    { text: string; issues?: boolean } | null>(null);
  const [versionsOpen, setVersionsOpen] = useState(false);
  const [versions, setVersions] = useState<
    { version: number; status: string }[] | null>(null);
  const [versionsError, setVersionsError] = useState(false);
  const [editing, setEditing] = useState<{
    bandKey: string; elementKey: string; text: string;
  } | null>(null);
  const [fieldQuery, setFieldQuery] = useState("");
  const [addQuery, setAddQuery] = useState("");
  const [structureQuery, setStructureQuery] = useState("");
  // Outline tree collapse (S16 a11y): band/element keys the
  // user folded with ArrowLeft; search overrides collapse so
  // matches are never hidden.
  const [collapsedOutline, setCollapsedOutline] =
    useState<ReadonlySet<string>>(new Set());
  const [propQuery, setPropQuery] = useState("");
  // R6: Basic/Advanced toggle beside search (Active), Basic
  // sections open (Bold); order never changes between modes.
  const [propMode, setPropMode] = useState<PropMode>("basic");
  const propSelectionKey = selection.length > 1
    ? `multi:${selection.map((r) => r.elementKey).join(",")}`
    : selection[0]
      ? `el:${selection[0].bandKey}:${selection[0].elementKey}`
      : bandKey ? `band:${bandKey}` : "report";
  const propSelectionRef = useRef(propSelectionKey);
  useEffect(() => {
    if (propSelectionRef.current !== propSelectionKey) {
      propSelectionRef.current = propSelectionKey;
      setPropQuery("");
    }
  }, [propSelectionKey]);
  const [exportFormat, setExportFormat] =
    useState<ReportExportFormat>("PDF");
  const [exportOpen, setExportOpen] = useState(false);
  const [exportBusy, setExportBusy] = useState(false);
  const [pendingSource, setPendingSource] = useState<string | null>(null);
  const [jrxmlConfirm, setJrxmlConfirm] = useState(false);
  const [jrxmlOpen, setJrxmlOpen] = useState(false);
  const [jrxmlText, setJrxmlText] = useState("");
  const [jrxmlNotes, setJrxmlNotes] = useState<string[]>([]);
  const [jrxmlBusy, setJrxmlBusy] = useState(false);
  const [jrxmlPreview, setJrxmlPreview] = useState<{
    definition: ReportDefinition | null;
    inventory: Record<string, unknown>;
    losses: string[]; findings: string[];
  } | null>(null);
  const [jrxmlApplied, setJrxmlApplied] = useState(false);
  const [sampleText, setSampleText] = useState("");
  const [sampleRows, setSampleRows] =
    useState<Record<string, unknown>[] | null>(null);
  const [sampleError, setSampleError] = useState<string | null>(null);
  const [undoStack, setUndoStack] = useState<ReportDefinition[]>([]);
  const [redoStack, setRedoStack] = useState<ReportDefinition[]>([]);
  const [showErrors, setShowErrors] = useState(false);
  const [wizardOpen, setWizardOpen] = useState(false);
  const [tableLevel, setTableLevel] = useState<
    "table" | "column" | "headerFooter">("table");
  const [tableColumnKey, setTableColumnKey] = useState<string | null>(
    null);
  useLocale();
  const [totalOpen, setTotalOpen] = useState(false);
  const [shortcutsOpen, setShortcutsOpen] = useState(false);
  const [jumpOpen, setJumpOpen] = useState(false);
  const [tableMenu, setTableMenu] = useState<{
    x: number; y: number; bandKey: string; elementKey: string;
  } | null>(null);
  const [jumpQuery, setJumpQuery] = useState("");
  const [templatePending, setTemplatePending] =
    useState<TemplateKey | null>(null);
  const [paramDraft, setParamDraft] = useState<ReportParameter | null>(null);
  const [variableDraft, setVariableDraft] =
    useState<ReportVariable | null>(null);
  // Draft phân quyền trong dialog (phương án B): sửa trên
  // draft, Lưu mới emit, Huỷ/Escape bỏ draft không đổi gì.
  const [permissionDraft, setPermissionDraft] =
    useState<PermissionDraft | null>(null);
  const permissionButtonRef =
    useRef<HTMLButtonElement>(null);
  const [exprTarget, setExprTarget] = useState<{
    title: string; initial?: Expression | null; allowAggregate?: boolean;
    allowCountIf?: boolean;
    apply: (expr: Expression | undefined) => void;
  } | null>(null);
  const [paramValues, setParamValues] = useState<Record<string, unknown>>(
    () => initialParameterValues(value.parameters ?? []));
  const clipboardRef = useRef<ReportElement[]>([]);
  const outlineDragRef = useRef<ElementRef | null>(null);
  const additivePointerRef = useRef<{
    elementKey: string; at: number;
  } | null>(null);
  const coalesceRef = useRef<{ key: string; at: number } | null>(null);
  const canvasRef = useRef<HTMLElement>(null);
  const rootRef = useRef<HTMLDivElement>(null);
  const dragRef = useRef<{
    kind: "move" | "resize" | "band" | "marquee";
    before: ReportDefinition;
    startX: number; startY: number;
    refs?: ElementRef[]; handle?: ResizeHandle; bandKey?: string;
    origHeight?: number; moved?: boolean;
    marqueeStart?: { x: number; y: number };
  } | null>(null);

  const issues = useMemo(() => validateLocal(value, sampleRows),
    [value, sampleRows]);
  // R7 BLIND-05 autosave draft (tenant+user+report via draftKey):
  // definition only, sample rows never stored. Restore only
  // against the same saved base and only when not locked, so a
  // permission change or a newer saved version is never silently
  // overwritten; the restored draft is dirty until explicit save.
  const [autosavedAt, setAutosavedAt] = useState<string | null>(
    null);
  const cleanBaseRef = useRef<string | null>(null);
  const draftRestoredRef = useRef(false);
  const flushDraft = useCallback(() => {
    if (!draftKey || locked || !dirty) return;
    try {
      localStorage.setItem(draftKey, JSON.stringify({
        savedAt: Date.now(),
        baseJson: cleanBaseRef.current,
        definition: value,
      }));
      setAutosavedAt(new Date().toLocaleTimeString([], {
        hour: "2-digit", minute: "2-digit" }));
    } catch { /* storage full/blocked: beforeunload still guards */ }
  }, [draftKey, locked, dirty, value]);
  // R8 BLIND-05 root cause: this clean-state effect is declared
  // before the restore effect, so on reload it deleted the
  // autosaved draft before restore could read it (work lost,
  // label wrongly said saved). Never clean up until the restore
  // attempt for this mount has run; after an explicit save
  // (dirty -> clean, restore already attempted) cleanup resumes.
  useEffect(() => {
    if (!dirty) {
      cleanBaseRef.current = canonicalJson(value);
      setAutosavedAt(null);
      if (draftKey && draftRestoredRef.current) {
        try { localStorage.removeItem(draftKey); } catch { /* noop */ }
      }
    }
  }, [dirty, value, draftKey]);
  useEffect(() => {
    if (!draftKey || locked || draftRestoredRef.current) return;
    draftRestoredRef.current = true;
    try {
      const raw = localStorage.getItem(draftKey);
      if (!raw) return;
      const draft = JSON.parse(raw) as {
        savedAt?: number;
        baseJson?: string | null;
        definition?: ReportDefinition;
      };
      // Canonical compare: key order from a server round-trip
      // must not make a same-base draft look stale.
      let baseMatches = false;
      try {
        baseMatches = !!draft.baseJson
          && canonicalJson(JSON.parse(draft.baseJson))
            === canonicalJson(value);
      } catch { baseMatches = false; }
      if (!draft.definition || !baseMatches
          || canonicalJson(draft.definition)
            === canonicalJson(value)) {
        // Truly stale (newer saved base elsewhere) or no-op:
        // drop it so it cannot resurrect over a newer save.
        try { localStorage.removeItem(draftKey); } catch { /* noop */ }
        return;
      }
      cleanBaseRef.current = draft.baseJson ?? null;
      if (draft.savedAt) {
        setAutosavedAt(new Date(draft.savedAt)
          .toLocaleTimeString([], {
            hour: "2-digit", minute: "2-digit" }));
      }
      onChange(draft.definition);
      setDesignerNotice({ text: t('reportDesigner.draftRestored') });
    } catch { /* corrupt draft ignored, saved version stands */ }
    // Mount-only restore against the loaded saved definition.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [draftKey, locked]);
  useEffect(() => {
    if (!dirty || locked) return undefined;
    const timer = setTimeout(flushDraft, 800);
    return () => clearTimeout(timer);
  }, [dirty, locked, flushDraft]);
  useEffect(() => {
    if (!dirty || saving) return undefined;
    const onBeforeUnload = (event: BeforeUnloadEvent) => {
      flushDraft();
      event.preventDefault();
      event.returnValue = "";
    };
    window.addEventListener("beforeunload", onBeforeUnload);
    return () => window.removeEventListener(
      "beforeunload", onBeforeUnload);
  }, [dirty, saving, flushDraft]);
  const errorCount = issues.filter((i) => i.severity === "error").length;
  const printable = printableWidthMm(value);
  const [sheetWmm, sheetHmm] = pageSizeMm(value);
  const pxPerMm = BASE_PX_PER_MM * zoom;
  const sheetW = sheetWmm * pxPerMm;
  const marginL = value.page.margins.left.value * pxPerMm;
  const marginR = value.page.margins.right.value * pxPerMm;
  const marginT = value.page.margins.top.value * pxPerMm;
  const marginB = value.page.margins.bottom.value * pxPerMm;

  const primaryRef = selection[selection.length - 1];
  const primaryBand = primaryRef
    ? value.bands.find((b) => b.key === primaryRef.bandKey) : undefined;
  const primary = primaryRef
    ? primaryBand?.elements.find((e) => e.key === primaryRef.elementKey)
    : undefined;
  const selectedBand = !primary
    ? value.bands.find((b) => b.key === bandKey) : undefined;
  const activeBandKey = primaryRef?.bandKey ?? bandKey
    ?? value.bands.find((b) => b.type === "DETAIL")?.key
    ?? value.bands[0]?.key;

  const emit = useCallback((next: ReportDefinition, history = true,
    coalesceKey?: string) => {
    if (locked) return;
    if (history) {
      // Typing in properties emits per keystroke; coalesce a burst
      // on the same field into one undo step (parity A3).
      const now = Date.now();
      const coalesced = !!coalesceKey
        && coalesceRef.current?.key === coalesceKey
        && now - coalesceRef.current.at < 1000;
      coalesceRef.current = coalesceKey
        ? { key: coalesceKey, at: now } : null;
      if (!coalesced) {
        setUndoStack((s) => [...s.slice(-99), value]);
        setRedoStack([]);
      }
    }
    onChange(next);
  }, [locked, onChange, value]);

  const undo = useCallback(() => {
    const prev = undoStack[undoStack.length - 1];
    if (!prev || locked) return;
    setUndoStack((s) => s.slice(0, -1));
    setRedoStack((s) => [...s, value]);
    onChange(prev);
  }, [undoStack, value, onChange, locked]);
  const redo = useCallback(() => {
    const next = redoStack[redoStack.length - 1];
    if (!next || locked) return;
    setRedoStack((s) => s.slice(0, -1));
    setUndoStack((s) => [...s, value]);
    onChange(next);
  }, [redoStack, value, onChange, locked]);

  // Fetch the open definition's hash when Source opens. An
  // invalid open definition gets a sentinel hash so applying
  // different source still needs overwrite confirmation.
  useEffect(() => {
    if (leftTab !== "source" || !onValidateSource) return;
    let cancelled = false;
    sourceBaseRef.current = value;
    setSourceHash(null);
    onValidateSource(definitionSourceText(value))
      .then((result) => {
        if (!cancelled) {
          setSourceHash(result.contentHash
            ?? `invalid:${sourceNonce}`);
        }
      })
      .catch(() => {
        if (!cancelled) setSourceHash(`invalid:${sourceNonce}`);
      });
    return () => { cancelled = true; };
    // value is the definition at open (nonce); canvas edits
    // while Source is open remount via the effect below.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [leftTab, sourceNonce]);

  // Definition changed outside Source (canvas drag, undo):
  // remount the panel on the fresh definition instead of
  // letting stale source text overwrite that edit silently.
  useEffect(() => {
    if (leftTab !== "source") return;
    if (sourceBaseRef.current && value !== sourceBaseRef.current
        && value !== sourceAppliedRef.current) {
      sourceBaseRef.current = value;
      setSourceNonce((n) => n + 1);
    }
  }, [value, leftTab]);

  const selectElement = (ref: ElementRef, additive: boolean) => {
    setBandKey(ref.bandKey);
    setSelection((current) => {
      if (!additive) return [ref];
      const exists = current.some((r) => r.bandKey === ref.bandKey
        && r.elementKey === ref.elementKey);
      return exists
        ? current.filter((r) => !(r.bandKey === ref.bandKey
          && r.elementKey === ref.elementKey))
        : [...current, ref];
    });
  };

  const addToBand = (targetBand: string, type: ElementType,
    fieldKey?: string, opts?: { implicit?: boolean }) => {
    // T1: TABLE creation is one drag/click to a blank table
    // (defaultElement TABLE = buildBlankTableElement), never
    // source-gated and never wizard-gated. The wizard remains
    // the bind/edit path: table panel columns-and-groups,
    // double-click / Enter on the table, command palette.
    let element = defaultElement(
      type, value, fieldKey ?? value.dataset.fields[0]?.key);
    // UX28-01: subreport picker at creation — first published
    // report (never self) with its parameters, instead of an
    // empty key that blocked save. No options keeps the valid
    // placeholder key from defaultElement, noticed below.
    const subreportPick = type === "SUBREPORT"
      ? subreportOptions.find((o) => o.key !== value.key)
      : undefined;
    if (subreportPick) {
      element = { ...element, subreport: {
        reportKey: subreportPick.key,
        parameters: (subreportPick.parameters ?? []).map((param) => ({
          key: param.key,
          expression: { kind: "LITERAL" as const, value: "" },
        })),
      } };
    }
    // Aggregate elements (chart/matrix/...) belong in
    // Title/Summary; addElement redirects, selection follows.
    // S11: the redirect and an unbound default binding are
    // announced, never silent (QA1 P0-1/P0-2).
    const notice = placementNotice(value, targetBand, type, opts);
    const placedBand = notice.toBandKey;
    const nextDef = addPaletteElement(value, targetBand, element, opts);
    emit(nextDef);
    setSelection([{ bandKey: placedBand, elementKey: element.key }]);
    setBandKey(placedBand);
    const unbound = ["BARCODE", "QR_CODE", "CHECKBOX",
      "GAUGE"].includes(type)
      && element.expression?.kind === "LITERAL";
    const imagePlaceholder = type === "IMAGE" && !element.expression;
    // Q5-QA2-02: warn when the whole page overflows, not only
    // when one band alone exceeds a page (notice was ~1 tile late).
    const bandOverflow = nextDef.bands.reduce(
      (sum, b) => sum + b.height.value, 0)
      > printableHeightMm(value);
    const baseMessage = subreportPick
      ? t('reportDesigner.subreportPickedNotice',
          [subreportPick.label])
      : type === "SUBREPORT"
      ? t('reportDesigner.subreportPlaceholderNotice')
      : type === "MAP" && element.map?.regionField
      ? t('reportDesigner.mapRegionNotice')
      : imagePlaceholder
      ? t('reportDesigner.imagePlaceholderNotice')
      : notice.once
      ? t('reportDesigner.placementOnce', [
          ELEMENT_LABEL[type],
          notice.toBandType
            ? BAND_LABEL[notice.toBandType as never] : placedBand,
        ])
      : notice.redirected
      ? t('reportDesigner.placementRedirected', [
          ELEMENT_LABEL[type],
          notice.toBandType
            ? BAND_LABEL[notice.toBandType as never] : placedBand,
          notice.fromBandType
            ? BAND_LABEL[notice.fromBandType as never] : targetBand,
        ])
      : unbound
        ? t('reportDesigner.bindingUnbound', [ELEMENT_LABEL[type]])
        : null;
    const message = bandOverflow
      ? [baseMessage, t('reportDesigner.bandOverflowNotice')]
          .filter(Boolean).join(" ")
      : baseMessage;
    setDesignerNotice(message ? { text: message } : null);
    setDropStatus(message ?? "");
  };

  const patchPrimary = (patch: Partial<ReportElement>,
    coalesceKey?: string) => {
    if (!primaryRef) return;
    emit(updateElement(value, primaryRef.bandKey,
      primaryRef.elementKey, patch), true, coalesceKey);
  };

  const deleteSelection = useCallback(() => {
    if (selection.length === 0) return;
    emit(removeElements(value, selection));
    setSelection([]);
  }, [emit, selection, value]);

  const duplicateSelection = useCallback(() => {
    if (selection.length === 0) return;
    const { def: next, refs } = duplicateElements(value, selection);
    emit(next);
    setSelection(refs);
  }, [emit, selection, value]);

  const copySelection = useCallback((cut: boolean) => {
    clipboardRef.current = selection.flatMap((ref) => {
      const element = value.bands.find((b) => b.key === ref.bandKey)
        ?.elements.find((e) => e.key === ref.elementKey);
      return element
        ? [JSON.parse(JSON.stringify(element)) as ReportElement] : [];
    });
    if (cut) deleteSelection();
  }, [selection, value, deleteSelection]);

  const pasteClipboard = useCallback(() => {
    if (!activeBandKey || clipboardRef.current.length === 0) return;
    let next = value;
    const refs: ElementRef[] = [];
    for (const item of clipboardRef.current) {
      const copy: ReportElement = JSON.parse(JSON.stringify(item));
      copy.key = `${item.type.toLowerCase()}_${Date.now().toString(36)}`
        + `${refs.length}`;
      copy.x = mm(Math.min(item.x.value + 4,
        Math.max(0, printable - item.width.value)));
      refs.push({
        bandKey: placementBandKey(next, activeBandKey, copy.type),
        elementKey: copy.key });
      next = addElement(next, activeBandKey, copy);
    }
    emit(next);
    setSelection(refs);
    const redirected = clipboardRef.current
      .map((item) => placementNotice(value, activeBandKey,
        item.type))
      .find((n) => n.redirected);
    if (redirected) {
      const message = t('reportDesigner.placementRedirected', [
        ELEMENT_LABEL[clipboardRef.current[0].type],
        redirected.toBandType
          ? BAND_LABEL[redirected.toBandType as never]
          : redirected.toBandKey,
        redirected.fromBandType
          ? BAND_LABEL[redirected.fromBandType as never]
          : activeBandKey,
      ]);
      setDesignerNotice(message ? { text: message } : null);
      setDropStatus(message);
    }
  }, [activeBandKey, emit, printable, value]);

  const alignSelection = (where: "left" | "center" | "right"
    | "top" | "middle" | "bottom") => {
    if (selection.length === 0) return;
    emit(alignElements(value, selection, where, printable));
  };

  const distributeSelection = (axis: "x" | "y" = "x") => {
    if (selection.length < 3) return;
    emit(distributeElements(value, selection, axis));
  };

  const zOrder = (front: boolean) => {
    if (!primaryRef) return;
    const band = value.bands.find((b) => b.key === primaryRef.bandKey);
    if (!band) return;
    const element = band.elements.find(
      (e) => e.key === primaryRef.elementKey);
    if (!element) return;
    const rest = band.elements.filter((e) => e.key !== element.key);
    emit(updateBand(value, band.key, {
      elements: front ? [...rest, element] : [element, ...rest],
    }));
  };

  const groupSelection = () => {
    const result = groupElements(value, selection);
    if (!result.ok) {
      setDesignerNotice({ text: t(result.reason === "type"
        ? 'reportDesigner.groupTypeRefused'
        : result.reason === "band"
          ? 'reportDesigner.groupBandRefused'
          : 'reportDesigner.groupSelectionRefused') });
      return;
    }
    emit(result.def);
    setSelection(result.refs);
    setBandKey(result.refs[0].bandKey);
  };

  const ungroupSelection = () => {
    if (!primaryRef) return;
    const result = ungroupElement(value, primaryRef);
    if (!result.ok) return;
    emit(result.def);
    setSelection(result.refs);
    setBandKey(result.refs[0]?.bandKey ?? null);
  };

  // R7 BLIND-01/02 lifecycle gate: saving a DRAFT is allowed
  // before a source exists (and with wide-table layout still
  // open); publish/print/export stay fail-closed on every hard
  // error. The notice always names the first reason, sanitized,
  // never a silent dead click.
  const strictIssues = issues.filter(
    (i) => i.severity === "error");
  const blockedByErrors = (
    action: "save" | "publish" | "export" | "print" = "save",
  ): boolean => {
    const blocking = action === "save"
      ? draftBlockingIssues(value) : strictIssues;
    if (blocking.length === 0) return false;
    focusIssue(blocking[0]);
    setDesignerNotice({ issues: true, text: t(
      action === "export"
        ? 'reportDesigner.exportBlockedReason'
        : action === "publish"
          ? 'reportDesigner.publishBlockedReason'
          : 'reportDesigner.saveBlockedReason',
      [blocking[0].message, blocking.length]) });
    return true;
  };

  // R11 minor (qa-r10): remember a zoom that auto-fit chose so
  // widening the viewport again can restore 100%; any manual
  // zoom clears the marker and is respected (R10 contract).
  const autoFitZoomRef = useRef<number | null>(null);
  const fitZoom = useCallback((auto = false) => {
    const width = canvasRef.current?.clientWidth ?? 860;
    const fit = (width - 72) / (sheetWmm * BASE_PX_PER_MM);
    const next = Math.max(0.5,
      Math.min(1.6, Math.round(fit * 20) / 20));
    autoFitZoomRef.current = auto ? next : null;
    setZoom(next);
  }, [sheetWmm]);
  const manualZoom = useCallback((
    next: number | ((z: number) => number)) => {
    autoFitZoomRef.current = null;
    setZoom(next);
  }, []);

  // R10 zoom 1093 (1366@125%): entering a <=1100px viewport
  // auto-fits the sheet to the canvas width once, so the
  // properties panel never covers the right columns and no
  // horizontal scroll is needed. Manual zoom afterwards is
  // respected until the viewport leaves and re-enters narrow,
  // or the page size/orientation changes while narrow.
  const narrowFitRef = useRef<number | null>(null);
  useEffect(() => {
    const check = () => {
      if (window.innerWidth > 1100) {
        narrowFitRef.current = null;
        // R11: auto-fit zoom must not stick on a wide screen
        // (75% sheet floating in 1600px); restore 100%. A
        // manual zoom cleared the marker, so it stands.
        if (autoFitZoomRef.current !== null) {
          autoFitZoomRef.current = null;
          setZoom(1);
        }
        return;
      }
      if (!canvasRef.current) return;
      if (narrowFitRef.current === sheetWmm) return;
      narrowFitRef.current = sheetWmm;
      fitZoom(true);
    };
    check();
    window.addEventListener("resize", check);
    return () => window.removeEventListener("resize", check);
  }, [fitZoom, sheetWmm, mode]);

  const switchMode = (next: Mode) => {
    setMode(next);
    if (next === "preview") onPreview?.(value,
        parameterSubmitValues(value.parameters ?? [], paramValues));
    // Viewing Pageless must not dirty the definition (QA28-G-3):
    // the viewer derives sections when views.pageless is absent,
    // so no emit here. Enabling the view in its panel is the
    // explicit edit that may dirty.
  };

  const focusIssue = (issue: LocalIssue) => {
    if (issue.bandKey && issue.elementKey) {
      setSelection([{
        bandKey: issue.bandKey, elementKey: issue.elementKey,
      }]);
      setBandKey(issue.bandKey);
      document.querySelector(
        `[data-element="${issue.elementKey}"]`)
        ?.scrollIntoView({ block: "center", behavior: "smooth" });
    } else if (issue.bandKey) {
      setSelection([]);
      setBandKey(issue.bandKey);
    } else if (issue.property === "dataset"
      || issue.property === "parameters") {
      setLeftTab("data");
    } else if (issue.property === "groups") {
      setSelection([]);
      setBandKey(null);
    }
  };

  // R7 global search: Ctrl+K inside the visible designer opens
  // the designer finder, never the app-shell quick search.
  // Capture phase + stopPropagation wins over the shell handler;
  // a hidden tab's designer stays out of the way.
  useEffect(() => {
    const onKeyCapture = (e: KeyboardEvent) => {
      if (!(e.ctrlKey || e.metaKey)
          || e.key.toLowerCase() !== "k") return;
      if (!rootRef.current?.getClientRects().length) return;
      e.preventDefault();
      e.stopPropagation();
      setJumpOpen(true);
    };
    window.addEventListener("keydown", onKeyCapture, true);
    return () => window.removeEventListener(
      "keydown", onKeyCapture, true);
  }, []);

  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      const target = e.target as HTMLElement;
      const typing = target.tagName === "INPUT"
        || target.tagName === "TEXTAREA" || target.isContentEditable;
      // QA a11y 2026-12-25: phim tat canvas khong duoc ban khi focus
      // dang o control/modal — Backspace tren nut Xuat tung xoa phan
      // tu dang chon, mui ten trong properties tung di chuyen canvas.
      const inModal = !!target.closest?.(
        ".ant-modal, .ant-dropdown, .ant-select-dropdown,"
        + " .ant-picker-dropdown, [role='dialog'], [role='menu'],"
        + " [role='listbox']");
      const interactive = inModal
        || ["BUTTON", "SELECT", "A"].includes(target.tagName)
        || !!target.closest?.(
          "[role='button'], [role='tab'], [role='treeitem'],"
          + " [role='option'], [role='menuitem'], [role='checkbox'],"
          + " [role='radio'], [role='switch'], [role='slider'],"
          + " [role='spinbutton'], [role='combobox']");
      const onCanvasElement = !!target.closest?.(".rd-element");
      const mod = e.ctrlKey || e.metaKey;
      if (typing) return;
      if (e.key === "?" && !mod && !interactive) {
        setShortcutsOpen(true);
        return;
      }
      if (mod && e.key.toLowerCase() === "z") {
        e.preventDefault();
        if (e.shiftKey) redo(); else undo();
      } else if (mod && e.key.toLowerCase() === "y") {
        e.preventDefault(); redo();
      } else if (mod && e.key.toLowerCase() === "s") {
        e.preventDefault();
        if (dirty && !saving && !locked && !blockedByErrors()) {
          onSave?.(value);
        }
      } else if (mod && e.key.toLowerCase() === "p") {
        e.preventDefault(); switchMode("preview");
      } else if (mod && e.key === "0") {
        e.preventDefault(); fitZoom();
      } else if (mod && (e.key === "=" || e.key === "+")) {
        e.preventDefault();
        manualZoom((z) => nextZoomStep(z, 1));
      } else if (mod && e.key === "-") {
        e.preventDefault();
        manualZoom((z) => nextZoomStep(z, -1));
      } else if (mod && e.key.toLowerCase() === "g"
        && (!interactive || onCanvasElement)) {
        e.preventDefault();
        if (e.shiftKey) ungroupSelection(); else groupSelection();
      } else if (mod && e.key.toLowerCase() === "c"
        && (!interactive || onCanvasElement)) {
        copySelection(false);
      } else if (mod && e.key.toLowerCase() === "x"
        && (!interactive || onCanvasElement)) {
        copySelection(true);
      } else if (mod && e.key.toLowerCase() === "v"
        && (!interactive || onCanvasElement)) {
        pasteClipboard();
      } else if (mod && e.key.toLowerCase() === "d"
        && (!interactive || onCanvasElement)) {
        e.preventDefault(); duplicateSelection();
      } else if (mod && e.key.toLowerCase() === "a"
        && (!interactive || onCanvasElement)) {
        e.preventDefault();
        const band = value.bands.find((b) => b.key === activeBandKey);
        setSelection((band?.elements ?? []).map((el) => ({
          bandKey: band!.key, elementKey: el.key,
        })));
      } else if ((e.key === "Delete" || e.key === "Backspace")
        && selection.length > 0
        && (!interactive || onCanvasElement)) {
        e.preventDefault(); deleteSelection();
      } else if (e.key === "Escape" && !inModal) {
        if (editing) setEditing(null);
        else if (selection.length > 0) setSelection([]);
        else setBandKey(null);
      } else if (e.key === "F2" && primary && primaryRef
        && (primary.type === "TEXT" || primary.type === "SIGNATURE")) {
        e.preventDefault();
        setEditing({
          bandKey: primaryRef.bandKey, elementKey: primaryRef.elementKey,
          text: primary.text ?? "",
        });
      } else if (e.key.startsWith("Arrow") && selection.length > 0
        && !locked && (!interactive || onCanvasElement)) {
        e.preventDefault();
        const step = e.altKey ? 0.1 : 1;
        const dx = e.key === "ArrowLeft" ? -step
          : e.key === "ArrowRight" ? step : 0;
        const dy = e.key === "ArrowUp" ? -step
          : e.key === "ArrowDown" ? step : 0;
        if (e.shiftKey && primary && primaryRef) {
          emit(resizeElement(value, primaryRef.bandKey,
            primaryRef.elementKey, "se", dx, dy));
        } else {
          emit(moveElements(value, selection, dx, dy));
        }
      }
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  });

  useEffect(() => {
    if (leftTab !== "structure" || !primaryRef) return;
    document.querySelector(
      `[data-outline-id="el:${primaryRef.bandKey}:`
      + `${primaryRef.elementKey}"]`)
      ?.scrollIntoView({ block: "nearest" });
  }, [leftTab, primaryRef?.bandKey, primaryRef?.elementKey]);

  useModalFocusTrap(exportOpen || templatePending != null
    || permissionDraft != null ||
    paramDraft != null || variableDraft != null || jumpOpen || shortcutsOpen || totalOpen);

  const fieldDisplayLabel = (field: { key: string; label: string }) =>
    isSystemField(field.key)
      ? t(`reportDesigner.systemField.${field.key}` as never)
      : businessFieldLabel(field.label);
  const fieldMatches = (f: { key: string; label: string }) =>
    !fieldQuery
    || normalizeSearch(`${fieldDisplayLabel(f)} ${f.key}`)
      .includes(normalizeSearch(fieldQuery));
  const fields = value.dataset.fields.filter(
    (f) => !isSystemField(f.key) && fieldMatches(f));
  const systemFields = value.dataset.fields.filter(
    (f) => isSystemField(f.key) && fieldMatches(f));

  const renderElementBody = (element: ReportElement) => {
    const style = elementStyle(value, element);
    if (editing?.elementKey === element.key) {
      return (
        <Input size="small" autoFocus className="rd-inline-edit"
          aria-label={t('reportDesigner.editContent')} value={editing.text}
          onChange={(e) => setEditing({ ...editing, text: e.target.value })}
          onBlur={() => {
            emit(updateElement(value, editing.bandKey, editing.elementKey,
              { text: editing.text }));
            setEditing(null);
          }}
          onKeyDown={(e) => {
            if (e.key === "Enter") (e.target as HTMLInputElement).blur();
            if (e.key === "Escape") setEditing(null);
            e.stopPropagation();
          }} />
      );
    }
    switch (element.type) {
      case "LINE":
        return element.direction === "VERTICAL"
          ? <span className="rd-line-v" aria-hidden />
          : <span className="rd-line" aria-hidden />;
      case "SHAPE":
        return <span aria-hidden className={"rd-mock-shape shape-"
          + (element.shapeKind ?? "RECTANGLE").toLowerCase()} />;
      case "PAGE_NUMBER": return <span>{element.pageNumber?.mode === "CURRENT_TOTAL" ? t('reportDesigner.pageNumberSampleTotal') : t('reportDesigner.pageNumberSample')}</span>;
      case "IMAGE": {
        const param = element.expression?.kind === "PARAMETER"
          ? (value.parameters ?? []).find(
              (p) => p.key === element.expression?.ref)
          : undefined;
        const literal = element.expression?.kind === "LITERAL"
          ? element.expression.value : undefined;
        return (
          <span className={`rd-image-fit fit-${(element.image?.fit
            ?? "CONTAIN").toLowerCase()}`}
            role="img"
            aria-label={element.image?.altText
              || t('reportDesigner.imagePlaceholder')}
            title={element.image?.altText || undefined}>
          <ReportImage value={param?.defaultValue ?? literal}
            sizing={element.image?.sizing}
            alignH={element.image?.alignH}
            alignV={element.image?.alignV}
            altText={element.image?.altText}
            label={element.image?.altText
              || t('reportDesigner.imagePlaceholder')}
            fallback={(
          <span className="rd-placeholder">
            <PictureOutlined aria-hidden /> {t('reportDesigner.imagePlaceholder')}
          </span>
            )} />
          </span>
        );
      }
      case "CHART": {
        const chartType = element.chart?.chartType ?? "COLUMN";
        const catLabel = expressionLabel(value,
          element.chart?.categoryExpression);
        const valLabel = expressionLabel(value,
          element.chart?.valueExpression);
        const title = element.chart?.title?.trim()
          || ELEMENT_LABEL.CHART;
        let body: React.ReactNode;
        if (chartType === "GANTT") {
          body = (
            <span className="rd-chart-gantt" aria-hidden>
              {[[4, 46, 70], [30, 52, 40], [58, 38, 90]].map(
                ([left, width, done], i) => (
                  <span key={i} className="rd-chart-gantt-row">
                    <i style={{ left: left + "%", width: width + "%" }}>
                      <b style={{ width: done + "%" }} />
                    </i>
                  </span>
                ))}
            </span>
          );
        } else if (chartType === "PIE" || chartType === "DOUGHNUT"
            || chartType === "PIE_3D") {
          body = <span aria-hidden className={"rd-chart-pie"
            + (chartType === "DOUGHNUT" ? " donut" : "")
            + (chartType === "PIE_3D" ? " pie3d" : "")} />;
        } else if (chartType === "LINE" || chartType === "AREA") {
          body = (
            <span className="rd-chart-line" aria-hidden>
              <svg viewBox="0 0 100 40" preserveAspectRatio="none">
                <polyline points="0,32 50,14 100,22"
                  fill={chartType === "AREA"
                    ? "var(--ds-primary-tint)" : "none"}
                  stroke="currentColor" strokeWidth="2" />
              </svg>
            </span>
          );
        } else {
          body = (
            <span className={"rd-chart rd-chart-sample"
              + (chartType === "BAR" || chartType === "BAR_3D"
                ? " horizontal" : "")
              + (chartType === "COLUMN_3D" || chartType === "BAR_3D"
                ? " bars3d" : "")} aria-hidden>
              {[55, 55, 55].map((h, i) => (
                <span key={i} style={{ ...(chartType === "BAR"
                    || chartType === "BAR_3D"
                  ? { width: h + "%" } : { height: h + "%" }),
                  background: element.chart?.seriesColors?.[i % 3]
                    ?? CHART_SERIES_COLORS[i % 3] }} />
              ))}
            </span>
          );
        }
        return (
          <span className="rd-mock-chart">
            <span className="rd-mock-chart-title" title={title}>
              {title}</span>
            <span className="rd-mock-chart-body">{body}</span>
            <span className="rd-mock-chart-axis" title={catLabel + " · " + valLabel}>
              {element.chart?.categoryAxisTitle || catLabel}
              {" · "}
              {element.chart?.valueAxisTitle || valLabel}
              {" · "}{t('reportDesigner.sampleData')}</span>
            {(element.chart?.showLegend
              ?? (chartType === "PIE" || chartType === "DOUGHNUT"
                || !!element.chart?.seriesExpression)) && (
              <span className={`rd-mock-chart-legend pos-${(element.chart?.legendPosition ?? "BOTTOM").toLowerCase()}`}>
                {[0, 1, 2].map((i) => (
                  <span key={i}>
                    <i style={{ background:
                      element.chart?.seriesColors?.[i]
                      ?? CHART_SERIES_COLORS[i] }} />
                    {element.chart?.seriesExpression
                      ? expressionLabel(value,
                          element.chart.seriesExpression)
                      : catLabel}
                  </span>
                ))}
              </span>
            )}
            {element.chart?.showDataLabels !== false && (
              <span className="rd-mock-chart-labels" aria-hidden>
                {["—", "—", "—"].map((h, i) => (
                  <span key={i}>{h}</span>))}
              </span>
            )}
          </span>
        );
      }
      case "BARCODE":
      case "QR_CODE": {
        const param = element.expression?.kind === "PARAMETER"
          ? (value.parameters ?? []).find(
              (p) => p.key === element.expression?.ref)
          : undefined;
        const boundField = element.expression?.kind === "FIELD"
          ? value.dataset.fields.find(
              (f) => f.key === element.expression?.ref)
          : undefined;
        const raw = element.expression?.kind === "LITERAL"
          ? element.expression.value
          : param?.defaultValue
            ?? (boundField
              ? element.type === "BARCODE"
                ? ({
                    EAN13: "5901234123457", EAN8: "96385074",
                    UPCA: "036000291452", UPCE: "01234565",
                    ITF: "12345670", CODE39: "HD-0001",
                    DATAMATRIX: "HD-2026-001",
                  } as Record<string, string>)[
                    element.barcode?.symbology ?? "CODE128"] ?? "HD-0001"
                : sampleValue(boundField, 0)
              : undefined);
        if (raw == null || raw === "") {
          return element.type === "BARCODE"
            ? <span className="rd-barcode" aria-hidden />
            : <span className="rd-qr" aria-hidden><i /></span>;
        }
        return element.type === "QR_CODE" ? (
          <ReportQrCode value={raw} size={72}
            showText={element.barcode?.showText ?? false}
            label={t('reportPanels.pagelessQrCode')}
            invalidLabel={t('reportPanels.pagelessCodeInvalid')} />
        ) : (
          <ReportBarcode value={raw}
            symbology={element.barcode?.symbology ?? "CODE128"}
            showText={element.barcode?.showText ?? true}
            label={t('reportPanels.pagelessBarcode')}
            invalidLabel={t('reportPanels.pagelessCodeInvalid')} />
        );
      }
      case "SIGNATURE":
        return (
          <span className="rd-signature">
            <span>{element.text ?? t('reportDesigner.signerPlaceholder')}</span>
            <span className="rd-signature-line" />
            <span>{element.expression
              ? expressionLabel(value, element.expression) : ""}</span>
          </span>
        );
      case "FIELD": {
        const preview = previewExpression(value, element.expression);
        return (
          <span className={`rd-field-value${preview.error ? " error" : ""}`}
            title={expressionLabel(value, element.expression)}>
            <DatabaseOutlined aria-hidden />
            <span className="rd-field-value-text">
              {preview.error ? expressionLabel(value, element.expression)
                : preview.text}
            </span>
          </span>
        );
      }
      case "TABLE": {
        const tableFields = element.table?.dataset
          ? [...element.table.dataset.fields,
              ...(element.table.dataset.detail?.fields ?? [])]
          : value.dataset.fields;
        const layout = solveTableLayout(element, tableFields,
          printableWidthMm(value), 0,
          // Header-only profile when no sample rows (S8):
          // canvas solves the same header funding as print.
          contentProfileFromRows(element,
            tableFields, sampleRows ?? [], {
              groupFields: (element.table?.groups ?? value.groups ?? []).map((g) => g.field),
            }));
        const leaves = layout.leaves;
        const tStyle = tableStyleOf(element.table);
        const showStt = layout.rowNumberMm > 0;
        const percents = layoutPercents(layout);
        const hasFooter = hasTableFooter(element.table)
          && element.table?.footerMode !== "NONE";
        const footerLabel = element.table?.footerLabel;
        const footerSpan = footerLabelSpan(
          leaves.map((leaf) => leaf.column), footerLabel, false,
          element.table?.columnGroups);
        const groupRows = layout.spans.length
          ? Math.max(...layout.spans.map((span) => span.depth)) + 1 : 0;
        const pct = (widthMm: number) =>
          `${(widthMm / (layout.rowNumberMm
            + leaves.reduce((sum, leaf) => sum + leaf.widthMm, 0)
            || 1)) * 100}%`;
        const headStyle = {
          background: tStyle.headerBackgroundColor,
          color: tStyle.headerColor,
          fontWeight: tStyle.headerBold ? 700 : 400,
          fontStyle: tStyle.headerItalic ? "italic" : "normal",
        } as React.CSSProperties;
        // F-minor C3: STT header inherits the header-cell style
        // shared by every column (it is not a column itself).
        const sttHeadCss = tableCellCss(
          { headerCell: commonHeaderCell(element.table) } as never,
          "headerCell", tStyle);
        // Grouped sample from the shared multilevel plan:
        // innermost run = 2 rows, each outer level twice that,
        // capped at 4 detail rows so nested segments,
        // continuations and inner-before-outer subtotal/note
        // closing rows are visible without clipping the footer.
        // MASTER_DETAIL keeps its outermost header in the group
        // band around the detail band; deeper master headers
        // render inside the table where they break segments.
        const canvasGroups = element.table?.groups ?? value.groups ?? [];
        const innermost = canvasGroups[canvasGroups.length - 1];
        const mergeMode = canvasGroups.some(
          (g) => displayModeOf(g) === "MERGE_ROWS");
        // R7 BLIND-03: entered sample rows render as entered,
        // stable-grouped by the group fields (original order
        // inside a group); synthetic rows are only a labelled
        // placeholder when nothing was entered.
        const enteredRows = sampleRows?.length
          ? [...sampleRows].sort((a, b) => {
              for (const group of canvasGroups) {
                const cmp = String(a[group.field] ?? "")
                  .localeCompare(String(b[group.field] ?? ""));
                if (cmp !== 0) return cmp;
              }
              return 0;
            })
          : null;
        const formatEntered = (
          field: { key: string; sensitive?: boolean } | undefined,
          raw: unknown,
        ): string => field?.sensitive ? "•••"
          : raw == null ? ""
          : typeof raw === "number"
            ? new Intl.NumberFormat(value.locale,
                { maximumFractionDigits: 2 }).format(raw)
            : String(raw);
        const sampleDetailRows = enteredRows
          ? enteredRows.slice(0, 4).map((_, i) => i)
          : mergeMode
            ? (canvasGroups.length > 1 ? [0, 1, 2, 3] : [0, 1, 2])
            : (hasFooter ? [0, 1] : [0, 1, 2]);
        const samplePeriod = (level: number) =>
          2 * 2 ** Math.max(0, canvasGroups.length - 1 - level);
        const sampleGroupValue = (row: number, field: string) => {
          if (enteredRows) {
            return String(enteredRows[row]?.[field] ?? "");
          }
          const level = canvasGroups.findIndex(
            (g) => g.field === field);
          return level < 0 ? `${field}:${row}`
            : `${field}:${Math.floor(row / samplePeriod(level))}`;
        };
        const noteTextOf = (groupKey: string) => {
          const footer = value.bands.find((b) =>
            b.type === "GROUP_FOOTER" && b.groupKey === groupKey);
          const subtotalText = element.table?.groupFooterLabel?.text
            ?? t('reportDesigner.groupSubtotal');
          const text = (footer?.elements ?? [])
            .filter((el) => el.type === "TEXT" && el.text
              && !el.text.includes(subtotalText))
            .map((el) => el.text as string).join(" ");
          return text.replace(
            /\{\{\s*([A-Za-z][A-Za-z0-9_]{0,63})\s*\}\}/g,
            (_m, key: string) => {
              const f = tableFields.find(
                (x) => x.key === key);
              return f ? sampleValue(f, 0) : "";
            });
        };
        const canvasPlan = mergeMode
          ? buildGroupRowPlan(
              canvasGroups.map((g) =>
                displayModeOf(g) === "MERGE_ROWS"
                  ? { ...g, mergeColumnKeys:
                      (g.mergeColumnKeys ?? []).filter((key) =>
                        leaves.some((leaf) => leaf.key === key)) }
                  : g),
              sampleDetailRows,
              (row, field) => sampleGroupValue(row, field), {
                hasNote: (level, group, runRows) =>
                  level === canvasGroups.length - 1
                  && runRows[0] === 0 && !!noteTextOf(group.key),
              })
          : [];
        const planDetail = new Map(canvasPlan
          .filter((r) => r.kind === "DETAIL")
          .map((r) => [r.detailIndex!, r]));
        const insertsBefore = new Map<number, typeof canvasPlan>();
        const insertsAfter = new Map<number, typeof canvasPlan>();
        {
          let lastDetail: number | undefined;
          for (const row of canvasPlan) {
            if (row.kind === "DETAIL") {
              lastDetail = row.detailIndex;
              continue;
            }
            if (row.kind === "MASTER_HEADER" && row.level === 0) {
              continue;
            }
            const target = row.kind === "MASTER_HEADER"
              ? insertsBefore : insertsAfter;
            const at = row.kind === "MASTER_HEADER"
              ? (row.rowIndices[0] ?? 0) : lastDetail;
            if (at === undefined) continue;
            target.set(at, [...(target.get(at) ?? []), row]);
          }
        }
        const mergeKeys = canvasGroups
          .filter((g) => displayModeOf(g) === "MERGE_ROWS")
          .flatMap((g) => g.mergeColumnKeys ?? []);
        const groupFooterSpan = Math.max(1, Math.min(leaves.length,
          element.table?.groupFooterLabel?.colSpan ?? 1));
        const numFontStyle = (leaf: typeof leaves[number],
          text: string, bold = false): React.CSSProperties => {
          if (!leaf.numeric || leaf.wrapMode === "ELLIPSIS"
              || leaf.wrapMode === "CLIP") return {};
          const basePt = leaf.column.cell?.fontSizePt ?? 9;
          const fit = fitFontSizePt(text, leaf.widthMm, basePt,
            bold || leaf.column.cell?.bold === true);
          return fit < basePt ? { fontSize: `${fit}pt` } : {};
        };
        // One header row height for every cell (tallest wrapped
        // label or authored minimum), canvas + Pageless alike.
        const leafHeaderPx = Math.max(20,
          6 + Math.max(1, ...leaves.map((leaf) => leaf.headerLines))
            * 14,
          (element.table?.rows?.header?.minHeightMm ?? 0)
            * 96 / 25.4);
        const nestedGroup = canvasGroups.length === 1
          ? canvasGroups[0] : undefined;
        const nested = nestedGroup
          ? nestedConfigOf(nestedGroup) : undefined;
        if (nestedGroup && nested && element.table) {
          const byKey = new Map(element.table.columns
            .map((c) => [c.key, c]));
          const totalMm = nested.summaryLabelWidthMm
            + nested.summaryColumns.reduce(
              (sum, c) => sum + c.widthMm, 0);
          const npct = (mm: number) => `${mm / totalMm * 100}%`;
          const groupField = tableFields.find(
            (f) => f.key === nestedGroup.field);
          const cellText = (key: string, row: number) => {
            const column = byKey.get(key);
            const field = tableFields.find(
              (f) => f.key === column?.expression.ref);
            return enteredRows && field
              ? formatEntered(field,
                  enteredRows[row]?.[field.key])
              : field ? sampleValue(field, row)
              : column ? previewExpression(
                  value, column.expression).text : "";
          };
          const grandRow = (
            <span key="ngrand"
              className="rd-table-row rd-table-foot"
              data-nested-grand={nested.grandTotalPosition
                ?? "BOTTOM"}
              style={{ background: tStyle.footerBackgroundColor,
                fontWeight: tStyle.footerBold ? 700 : 400 }}>
              <span style={{ width: npct(
                nested.summaryLabelWidthMm) }}>
                {(nested.grandTotalPosition ?? "BOTTOM")
                  === "BOTTOM"
                  ? footerLabel?.text
                    ?? t('reportDesigner.grandTotalLabel')
                  : footerLabel?.text ?? ""}
              </span>
              {nested.summaryColumns.map((item) => (
                <span key={item.key} data-col-key={item.key}
                  style={{ width: npct(item.widthMm),
                    textAlign: "right" }}>
                  {byKey.get(item.key)
                    ? footerSample(value, byKey.get(item.key)!,
                        sampleRows) : ""}
                </span>))}
            </span>);
          return (
            <span data-display-mode="NESTED_SUMMARY"
              data-group-modes="NESTED_SUMMARY"
              className={`rd-table border-${tStyle.borderPreset.toLowerCase()}`}>
              <span className="rd-table-sample-tag" aria-hidden>
                {sampleRows?.length
                  ? t('reportDesigner.sampleEnteredTag')
                  : t('reportDesigner.samplePlaceholderTag')}
              </span>
              <span className="rd-table-row rd-table-head">
                <span style={{ width: npct(
                  nested.summaryLabelWidthMm), ...headStyle }}>
                  {nested.summaryLabel || nestedGroup.label || ""}
                </span>
                {nested.summaryColumns.map((item) => (
                  <span key={item.key} data-col-key={item.key}
                    style={{ width: npct(item.widthMm),
                      textAlign: "right", ...headStyle }}>
                    {byKey.get(item.key)?.label ?? item.key}
                  </span>))}
              </span>
              {(nested.grandTotalPosition ?? "BOTTOM") === "TOP"
                && grandRow}
              <span className="rd-table-row"
                data-nested-group={nestedGroup.key}
                style={{ background: tStyle.groupBackgroundColor }}>
                <span style={{ width: npct(
                  nested.summaryLabelWidthMm), fontWeight: 700,
                  color: nested.groupValueColor }}>
                  {groupField ? sampleValue(groupField, 0) : ""}
                </span>
                {nested.summaryColumns.map((item) => (
                  <span key={item.key} data-col-key={item.key}
                    style={{ width: npct(item.widthMm),
                      textAlign: "right" }}>
                    {byKey.get(item.key)
                      ? footerSample(value, byKey.get(item.key)!,
                          sampleRows) : ""}
                  </span>))}
              </span>
              <span className="rd-table-row rd-table-head"
                data-nested-detail-head="">
                <span aria-hidden style={{ width: npct(
                  nested.detailIndentMm) }} />
                {nested.detailColumns.map((item) => (
                  <span key={item.key} data-col-key={item.key}
                    style={{ width: npct(item.widthMm),
                      ...headStyle,
                      background: nested
                        .detailHeaderBackgroundColor
                        ?? headStyle.background,
                      color: nested.detailHeaderColor
                        ?? headStyle.color }}>
                    {byKey.get(item.key)?.label ?? item.key}
                  </span>))}
              </span>
              {[0, 1].map((row) => (
                <span key={row}
                  className="rd-table-row rd-table-sample"
                  style={tStyle.zebra ? {
                    background: row % 2 === 0
                      ? tStyle.oddRowColor
                      : tStyle.evenRowColor } : undefined}>
                  <span aria-hidden style={{ width: npct(
                    nested.detailIndentMm) }} />
                  {nested.detailColumns.map((item) => (
                    <span key={item.key} data-col-key={item.key}
                      style={{ width: npct(item.widthMm),
                        textAlign: byKey.get(item.key)?.align
                          === "RIGHT" ? "right" : "left" }}>
                      {cellText(item.key, row)}
                    </span>))}
                </span>))}
              {(nested.grandTotalPosition ?? "BOTTOM") !== "TOP"
                && grandRow}
            </span>);
        }
        return (
          <span data-display-mode={innermost
              ? displayModeOf(innermost) : undefined}
            data-group-modes={canvasGroups.map(
              (g) => displayModeOf(g)).join(",")}
            className={`rd-table border-${tStyle.borderPreset.toLowerCase()}`}
            data-header-mode={element.table?.headerMode
              ?? (element.table?.repeatHeader === false
                ? "FIRST" : "REPEAT")}
            style={{
              ["--rd-border" as string]: tableBorderCss(tStyle),
              // Multilevel sample has more closing rows; compact
              // row geometry keeps header, segments, subtotal/note
              // and the grand footer inside the authored element
              // height instead of clipping the outer subtotal.
              ...(mergeMode && canvasGroups.length > 1 ? {
                ["--rd-row-min-height" as string]: "12px",
                ["--rd-row-pad-y" as string]: "0px",
                ["--rd-row-line-height" as string]: "1.1",
              } : {}),
            }}>
            <span className="rd-table-sample-tag" aria-hidden>
              {sampleRows?.length
                ? t('reportDesigner.sampleEnteredTag')
                : t('reportDesigner.samplePlaceholderTag')}
            </span>
            {element.table?.sectionHeading?.text && (
              <span className="rd-table-section-heading"
                data-section-heading=""
                style={{ display: "block",
                  ...sectionHeadingCss(
                    element.table.sectionHeading) }}>
                {element.table.sectionHeading.text}
              </span>
            )}
            {Array.from({ length: groupRows }, (_, depth) => (
              <span key={depth} className="rd-table-row rd-table-head"
                style={{ minHeight: Math.max(
                  6 + Math.max(1, ...layout.spans
                    .filter((span) => span.depth === depth)
                    .map((span) => span.headerLines)) * 14,
                  (element.table?.rows?.groupHeader?.minHeightMm ?? 0)
                    * 96 / 25.4) }}>
                {showStt && (
                  <span aria-hidden
                    style={{ width: `${percents.rowNumberPct}%`,
                      ...headStyle }} />
                )}
                {groupRowCells(leaves, layout.spans, depth)
                  .map((cell) => !("span" in cell) ? (
                    <span key={`gap-${cell.gapKey}`} aria-hidden
                      data-col-gap={cell.gapKey}
                      style={{ width: pct(leaves.find(
                        (leaf) => leaf.key === cell.gapKey)
                        ?.widthMm ?? 0), ...headStyle }} />
                  ) : (
                    <span key={cell.span.key} title={cell.span.label}
                      data-col-group={cell.span.key}
                      data-header-wrap={cell.span.headerWrapMode}
                      className={cell.span.headerWrapMode === "WRAP"
                        ? "rd-cell-wrap" : "rd-cell-ellipsis"}
                      style={{ width: pct(cell.span.widthMm),
                        textAlign: cell.span.align.toLowerCase() as
                          "left" | "center" | "right" | "justify",
                        justifyContent: cell.span.align === "LEFT"
                          ? "flex-start" : cell.span.align === "RIGHT"
                            ? "flex-end" : "center",
                        whiteSpace: cell.span.headerWrapMode === "WRAP"
                          ? "normal" : "nowrap",
                        textOverflow: cell.span.headerWrapMode === "CLIP"
                          ? "clip" : undefined,
                        ...headStyle,
                        fontSize: cell.span.headerFontPt + "pt" }}>
                      {cell.span.label}
                    </span>
                  ))}
              </span>
            ))}
            <span className="rd-table-row rd-table-head"
              style={{ minHeight: leafHeaderPx }}>
              {showStt && (
                <span style={{ width: `${percents.rowNumberPct}%`,
                  textAlign: "center", ...headStyle,
                  ...sttHeadCss }}>
                  {element.table?.rowNumber?.label ?? t('reportDesigner.rowNumberDefaultLabel')}
                </span>
              )}
              {leaves.map((leaf) => (
                <span key={leaf.key}
                  title={(() => {
                    // R11: shortened wide headers keep the full
                    // field label as tooltip; nothing is lost.
                    const full = fieldLabel(value, leaf.key);
                    return leaf.column.label === full
                      ? leaf.column.label
                      : `${leaf.column.label} — ${full}`;
                  })()}
                  data-col-key={leaf.key}
                  data-header-wrap={leaf.headerWrapMode}
                  className={leaf.headerWrapMode === "WRAP"
                    ? "rd-cell-wrap" : "rd-cell-ellipsis"}
                  style={{
                    width: pct(leaf.widthMm),
                    textAlign: leaf.headerAlign.toLowerCase() as
                      "left" | "center" | "right" | "justify",
                    verticalAlign: leaf.verticalAlign.toLowerCase() as
                      "top" | "middle" | "bottom",
                    alignItems: leaf.verticalAlign === "TOP"
                      ? "flex-start"
                      : leaf.verticalAlign === "BOTTOM"
                        ? "flex-end" : "center",
                    whiteSpace: leaf.headerWrapMode === "WRAP"
                      ? "normal" : "nowrap",
                    textOverflow: leaf.headerWrapMode === "CLIP"
                      ? "clip" : undefined,
                    ...headStyle,
                    ...tableCellCss(leaf.column, "headerCell", tStyle),
                    fontSize: leaf.headerFontPt + "pt",
                  }}>
                  {leaf.column.label}
                </span>
              ))}
            </span>
            {sampleDetailRows.flatMap((row) => [
              ...(insertsBefore.get(row) ?? []).map((insert) => (
                <span key={`gh-${insert.groupKey}-${row}`}
                  data-group-header={insert.groupKey}
                  data-group-level={insert.level}
                  className="rd-table-row rd-table-group-note">
                  <span className="rd-cell-ellipsis"
                    style={{ width: "100%", fontWeight: 600 }}>
                    {(() => {
                      const group = canvasGroups[insert.level];
                      const field = tableFields.find(
                        (f) => f.key === group?.field);
                      return `${field?.label ?? group?.field ?? ""}: `
                        + (field ? sampleValue(field,
                            insert.runPath[insert.level] ?? 0) : "");
                    })()}
                  </span>
                </span>
              )),
              <span key={row} className="rd-table-row rd-table-sample"
                style={{
                  minHeight: element.table?.rows?.detail?.minHeightMm
                    ? `${element.table.rows.detail.minHeightMm}mm`
                    : undefined,
                  ...(tStyle.zebra ? {
                  background: row % 2 === 0
                    ? tStyle.oddRowColor : tStyle.evenRowColor,
                } : {}),
                  ...summaryRowCss(element.table?.summaryRow,
                    row === 0) }}
                data-summary-row={row === 0
                  && element.table?.summaryRow ? "" : undefined}>
                {showStt && (
                  <span style={{ width: `${percents.rowNumberPct}%`,
                    textAlign: "center",
                    ...summaryRowCss(element.table?.summaryRow,
                      row === 0) }}>
                    {row + 1}
                  </span>
                )}
                {leaves.map((leaf) => {
                  const c = leaf.column;
                  const field = tableFields.find(
                    (f) => f.key === c.expression.ref);
                  const groupLevel = c.expression.ref
                    ? canvasGroups.findIndex(
                        (g) => g.field === c.expression.ref) : -1;
                  const groupedCell = mergeKeys.includes(leaf.key)
                    || groupLevel >= 0;
                  const runIndex = groupLevel >= 0
                    ? (planDetail.get(row)?.runPath[groupLevel]
                      ?? Math.floor(row / samplePeriod(groupLevel)))
                    : row;
                  const baseText = enteredRows
                    ? field
                      ? formatEntered(field,
                          enteredRows[row]?.[field.key])
                      : formatEntered(undefined, evalSampleRow(
                          value, c.expression,
                          enteredRows[row] ?? {}))
                    : field
                      ? sampleValue(field,
                          groupedCell && canvasGroups.length
                            ? runIndex : row)
                      : previewExpression(value, c.expression).text;
                  const mergeCell = planDetail.get(row)
                    ?.merge[leaf.key];
                  const text = mergeCell?.continuation
                    ? baseText
                      + t('reportPanels.pagelessGroupContinuation')
                    : baseText;
                  if (mergeCell?.hidden) {
                    return (
                      <span key={leaf.key} data-col-key={leaf.key}
                        data-merge-continue="" aria-hidden
                        className="rd-cell-merged-continue"
                        style={{ width: pct(leaf.widthMm) }} />
                    );
                  }
                  return (
                    <span key={leaf.key} data-col-key={leaf.key}
                      data-merge-rowspan={mergeCell && mergeCell.span > 1
                        ? mergeCell.span : undefined}
                      data-merge-level={mergeCell
                        ? mergeCell.level : undefined}
                      data-merge-continuation={mergeCell?.continuation
                        ? "" : undefined}
                      title={text}
                      className={cellClassOf(leaf)
                        + (mergeCell && mergeCell.span > 1
                          ? " rd-cell-merged" : "")}
                      style={{
                        width: pct(leaf.widthMm),
                        textAlign: leaf.align.toLowerCase() as
                          "left" | "center" | "right" | "justify",
                        ...tableCellCss(leaf.column, "cell", tStyle),
                        ...numFontStyle(leaf, text),
                        ...summaryRowCss(
                          element.table?.summaryRow, row === 0),
                      }}>
                      {c.contentType === "IMAGE"
                        ? <span aria-label={c.label}
                            data-cell-image=""
                            style={{ display: "inline-block",
                              minWidth: 24, minHeight: 16,
                              border: "1px dashed #94a3b8",
                              borderRadius: 3 }} />
                        : text}
                    </span>
                  );
                })}
              </span>,
              ...(insertsAfter.get(row) ?? []).flatMap((insert) => {
                const group = canvasGroups[insert.level];
                if (insert.kind === "NOTE") {
                  return [(
                    <span key={`gn-${insert.groupKey}-${row}`}
                      data-group-note={insert.groupKey}
                      data-group-level={insert.level}
                      className="rd-table-row rd-table-group-note">
                      <span className="rd-cell-wrap"
                        style={{ width: "100%" }}>
                        {noteTextOf(insert.groupKey)}
                      </span>
                    </span>
                  )];
                }
                const groupField = tableFields.find(
                  (f) => f.key === group?.field);
                const label = subtotalLabelText(
                  element.table?.groupFooterLabel?.text
                    ?? t('reportDesigner.groupSubtotal'),
                  groupField ? sampleValue(groupField,
                    insert.runPath[insert.level] ?? 0) : "",
                  canvasGroups.length > 1);
                return [(
                  <span key={`gs-${insert.groupKey}-${row}`}
                    data-group-subtotal={insert.groupKey}
                    data-group-level={insert.level}
                    className="rd-table-row rd-table-foot"
                    style={{ background: tStyle.groupBackgroundColor
                      ?? tStyle.footerBackgroundColor,
                      fontWeight: tStyle.footerBold ? 700 : 400 }}>
                    <span data-col-key="__group_footer_label"
                      className="rd-cell-wrap" title={label}
                      style={{ width: pct(layout.rowNumberMm + leaves
                        .slice(0, groupFooterSpan)
                        .reduce((sum, leaf) => sum + leaf.widthMm, 0)) }}>
                      {label}
                    </span>
                    {leaves.slice(groupFooterSpan).map((leaf) => {
                      const text = leaf.column.groupFooterExpression
                        || leaf.column.footerExpression
                        ? footerSample(value, leaf.column, sampleRows) : "";
                      return (
                      <span key={leaf.key} data-col-key={leaf.key}
                        className={cellClassOf(leaf)} title={text}
                        style={{ width: pct(leaf.widthMm),
                          textAlign: leaf.align.toLowerCase() as
                            "left" | "center" | "right"
                            | "justify",
                          ...numFontStyle(leaf, text, true) }}>
                        {text}
                      </span>
                      );
                    })}
                  </span>
                )];
              }),
              ])}
            {hasFooter && (
              <span className="rd-table-row rd-table-foot"
                data-footer-mode={element.table?.footerMode ?? "SUMMARY"}
                style={{
                  marginTop: tStyle.footerSpacingMm,
                  background: tStyle.footerBackgroundColor,
                  fontWeight: tStyle.footerBold ? 700 : 400,
                }}>
                {footerSpan > 0 ? (
                  <span data-col-key="__footer_label"
                    className="rd-cell-wrap" title={footerLabel?.text}
                    style={{
                      width: pct(layout.rowNumberMm + leaves
                        .slice(0, footerSpan)
                        .reduce((sum, leaf) => sum + leaf.widthMm, 0)),
                      textAlign: (footerLabel?.align ?? "LEFT")
                        .toLowerCase() as "left" | "center" | "right",
                    }}>
                    {footerLabel?.text
                      ?? t('reportDesigner.grandTotalLabel')}
                    {element.table?.footerMode === "PAGE" && (
                      <span className="rd-footer-repeat">
                        {t("reportTable.footerPage")}
                      </span>
                    )}
                  </span>
                ) : showStt && (
                  <span style={{ width: `${percents.rowNumberPct}%` }} />
                )}
                {leaves.slice(footerSpan).map((leaf, leafIdx) => {
                  const text = leaf.column.footerExpression
                    ? footerSample(value, leaf.column, sampleRows)
                    : leafIdx === 0 && footerSpan === 0
                      ? element.table?.footerLabel?.text
                        ?? t('reportDesigner.grandTotalLabel') : "";
                  return (
                  <span key={leaf.key} data-col-key={leaf.key}
                    className={cellClassOf(leaf)} title={text}
                    style={{
                      width: pct(leaf.widthMm),
                      textAlign: leaf.align.toLowerCase() as
                        "left" | "center" | "right" | "justify",
                      ...tableCellCss(leaf.column, "footerCell", tStyle),
                      ...numFontStyle(leaf, text, true),
                    }}>
                    {text}
                  </span>
                  );
                })}
              </span>
            )}
          </span>
        );
      }
      case "RICH_TEXT":
        return (
          <span className="rd-mock-rich">
            {parseRichText(element.text ?? t('reportDesigner.richTextPlaceholder'))
              .map((seg, i) => seg.br ? <br key={i} /> : (
                <span key={i} style={{
                  fontWeight: seg.bold ? 700 : undefined,
                  fontStyle: seg.italic ? "italic" : undefined,
                  textDecoration: seg.underline
                    ? "underline" : undefined,
                }}>{seg.text}</span>
              ))}
          </span>
        );
      case "MATRIX":
      case "CROSSTAB": {
        const rowKey = element.type === "MATRIX"
          ? element.matrix?.rowField : element.crosstab?.rowField;
        const colKey = element.type === "MATRIX"
          ? element.matrix?.colField : element.crosstab?.columnField;
        const rowLabel = value.dataset.fields
          .find((f) => f.key === rowKey)?.label ?? t('reportDesigner.row');
        const colLabel = value.dataset.fields
          .find((f) => f.key === colKey)?.label ?? t('reportDesigner.column');
        const measureLabel = element.type === "MATRIX"
          ? expressionLabel(value, element.matrix?.valueExpression)
          : value.dataset.fields.find(
              (f) => f.key === element.crosstab?.measureField)?.label
            ?? t('reportDesigner.value');
        const showTotals = element.type === "MATRIX"
          || element.crosstab?.showTotals !== false;
        let cellIndex = 0;
        const cell = (text: string, cls = "") => (
          <span key={cellIndex++} className={cls} title={text}>{text}</span>);
        return (
          <span className={"rd-mock-matrix"
            + (showTotals ? " with-totals" : "")} aria-hidden>
            {cell(measureLabel, "corner")}
            {cell(colLabel + " 1", "head")}{cell(colLabel + " 2", "head")}
            {showTotals && cell(t('reportDesigner.total'), "head total")}
            {cell(rowLabel + " 1", "head")}{cell("—", "num")}{cell("—", "num")}
            {showTotals && cell("—", "num total")}
            {cell(rowLabel + " 2", "head")}{cell("—", "num")}{cell("—", "num")}
            {showTotals && cell("—", "num total")}
            {showTotals && <>
              {cell(t('reportDesigner.total'), "head total")}
              {cell("—", "num total")}{cell("—", "num total")}
              {cell("—", "num total grand")}
            </>}
          </span>
        );
      }
      case "SPARKLINE":
        return (
          <span className="rd-mock-spark" aria-hidden>
            <svg viewBox="0 0 100 32" preserveAspectRatio="none">
              <polyline points="0,24 20,14 40,20 60,8 80,16 100,6"
                fill="none" stroke="currentColor" strokeWidth="2" />
            </svg>
          </span>
        );
      case "GAUGE": {
        const min = element.gauge?.min ?? 0;
        const max = element.gauge?.max ?? 100;
        const invalid = !(max > min);
        return (
          <span className={"rd-mock-gauge2" + (invalid ? " invalid" : "")}>
            <span className="rd-mock-gauge-label" title={element.gauge?.label}>
              {element.gauge?.label ?? t('reportDesigner.gaugeLabel')}</span>
            <span className="rd-mock-gauge-track" aria-hidden><i /></span>
            <span className="rd-mock-gauge-scale">
              <span>{min}</span>
              <span className="rd-mock-gauge-field">
                {expressionLabel(value, element.expression)}</span>
              <span>{max}</span>
            </span>
          </span>
        );
      }
      case "MAP": {
        const m = element.map;
        const label = m?.regionField
          ? value.dataset.fields.find((f) => f.key === m.regionField)
            ?.label ?? t('reportDesigner.region')
          : [m?.latitudeField, m?.longitudeField]
            .map((k) => value.dataset.fields
              .find((f) => f.key === k)?.label)
            .filter(Boolean).join(" · ") || t('reportDesigner.mapLabel');
        return (
          <span className="rd-mock-map">
            <span className="rd-mock-map-pin p1" aria-hidden />
            <span className="rd-mock-map-pin p2" aria-hidden />
            <span className="rd-mock-map-pin p3" aria-hidden />
            <span className="rd-mock-map-label" title={label}>
              <EnvironmentOutlined aria-hidden /> {label}</span>
          </span>
        );
      }
      case "CHECKBOX": {
        const preview = previewExpression(value, element.expression);
        return (
          <span className="rd-mock-checkbox">
            <span aria-hidden>{preview.text === t('reportDesigner.yes') || preview.text === t('reportDesigner.yes') ? "☑" : "☐"}</span>
            {element.checkbox?.label ?? t('reportDesigner.checkboxPlaceholder')}
          </span>
        );
      }
      case "HYPERLINK":
        return (
          <span className="rd-mock-link">
            <LinkOutlined aria-hidden />
            {element.text ?? t('reportDesigner.linkPlaceholder')}
          </span>
        );
      case "DATE_TIME": {
        const preview = element.expression
          ? previewExpression(value, element.expression) : null;
        return (
          <span className="rd-mock-datetime">
            <CalendarOutlined aria-hidden />
            {!preview ? t('reportDesigner.printTime')
              : preview.error ? t('reportDesigner.dateTimePlaceholder') : preview.text}
          </span>
        );
      }
      case "PAGE_BREAK":
        return <span className="rd-mock-pagebreak" aria-hidden>
          <ScissorOutlined aria-hidden />
        </span>;
      case "TOC": {
        const maxLevel = element.toc?.maxLevel ?? 3;
        const entries = (element.toc?.entries ?? [])
          .filter((entry) => (entry.level ?? 1) <= maxLevel);
        return (
          <span className="rd-mock-toc" aria-hidden>
            {entries.slice(0, 6).map((entry, i) => (
              <span key={i} className="rd-mock-toc-row" style={{
                marginLeft: ((entry.level ?? 1) - 1) * 14,
                fontWeight: (entry.level ?? 1) === 1 ? 600 : 400,
              }}><span className="rd-mock-toc-label" title={entry.label}>
                {entry.label}</span>
                <span className="rd-mock-toc-leader" /></span>
            ))}
            {entries.length > 6 && (
              <span className="rd-mock-more">+{entries.length - 6}</span>)}
            {entries.length === 0
              && <span>{t('reportDesigner.tocPlaceholder')}</span>}
          </span>
        );
      }
      case "SUBREPORT": {
        const label = subreportOptions.find(
          (o) => o.key === element.subreport?.reportKey)?.label
          ?? element.subreport?.reportKey
          ?? t('reportDesigner.subreport');
        const paramCount = element.subreport?.parameters?.length ?? 0;
        return (
          <span className="rd-mock-subreport">
            <SnippetsOutlined aria-hidden />
            <span className="rd-mock-subreport-label" title={label}>
              {label || t('reportDesigner.subreport')}</span>
            {paramCount > 0 && (
              <span className="rd-mock-chip">{paramCount}</span>)}
          </span>
        );
      }
      case "CONTAINER": {
        const children = element.container?.children
          ?? element.container?.elements ?? [];
        return (
          <span className="rd-mock-container rd-container-geo">
            {children.length === 0
              ? t('reportDesigner.containerPlaceholder')
              : children.map((child) => (
                <span key={child.key}
                  data-container-child={child.key}
                  className={"rd-mock-container-child child-"
                    + child.type.toLowerCase()
                    + (containerChild?.elementKey === element.key
                      && containerChild.childKey === child.key
                      ? " child-selected" : "")}
                  onPointerDown={() => setContainerChild({
                    elementKey: element.key,
                    childKey: child.key,
                  })}
                  style={{
                    left: child.x.value * pxPerMm,
                    top: child.y.value * pxPerMm,
                    width: child.width.value * pxPerMm,
                    height: Math.max(14,
                      child.height.value * pxPerMm),
                  }}
                  title={child.type === "FIELD"
                    ? expressionLabel(value, child.expression)
                    : child.text}>
                  {child.type === "FIELD"
                    ? previewExpression(value, child.expression).text
                    : child.type === "HYPERLINK"
                      ? child.text ?? ELEMENT_LABEL[child.type]
                      : child.text ?? ELEMENT_LABEL[child.type]}
                </span>
              ))}
          </span>
        );
      }
      case "SPI": {
        const fieldKey = element.spi?.properties?.field;
        const field = typeof fieldKey === "string"
          ? value.dataset.fields.find((x) => x.key === fieldKey)
          : undefined;
        return (
          <span className="rd-text-value" style={{
            fontWeight: style?.bold ? 700 : undefined,
            fontStyle: style?.italic ? "italic" : undefined,
          }}>
            {ELEMENT_LABEL.SPI}
            {field ? ` · ${field.label}` : ""}
          </span>
        );
      }
      default:
        return (
          <span className="rd-text-value" style={{
            fontWeight: style?.bold ? 700 : undefined,
            fontStyle: style?.italic ? "italic" : undefined,
          }}>
            {element.text ?? ELEMENT_LABEL[element.type]}
          </span>
        );
    }
  };

  const iconBtn = (
    label: string, icon: React.ReactNode, onClick: () => void,
    opts: { disabled?: boolean; active?: boolean; danger?: boolean } = {},
  ) => (
    <Tooltip title={label}>
      <Button type="text" size="small" aria-label={label} title={label}
        aria-pressed={opts.active === undefined ? undefined : opts.active}
        danger={opts.danger}
        className={`rd-icon-btn${opts.active ? " active" : ""}`}
        icon={icon} disabled={opts.disabled} onClick={onClick} />
    </Tooltip>
  );

  const infoTip = (text: string) => (
    <Tooltip title={text} trigger={["hover", "focus"]}>
      <Button type="text" size="small" className="rd-info-tip"
        aria-label={text} title={text}
        onClick={(e) => e.stopPropagation()}
        icon={<InfoCircleOutlined aria-hidden />} />
    </Tooltip>
  );

  const primaryStyle = primary ? elementStyle(value, primary) : undefined;
  // One collapsible-section model for every selection (UX28-14):
  // Basic sections open, Advanced fold, search spans the panel.
  // Section tier/default-open live in propertiesRegistry.
  const searching = propQuery.trim().length > 0;
  const boundField = primary?.expression?.kind === "FIELD"
    ? allDatasetFields(value).find((f) => f.key === primary.expression?.ref)
    : undefined;
  const formatOptions = FORMAT_PRESETS.filter((option) => {
    if (!option.value) return true;
    const type = boundField?.type
      ?? (primary?.type === "DATE_TIME" ? "DATETIME" : undefined);
    if (type === "NUMBER" || type === "MONEY") {
      return option.value.includes("#") || option.value.includes("%");
    }
    if (type === "DATE") return option.value === "dd/MM/yyyy";
    if (type === "DATETIME") return option.value.startsWith("dd/MM/yyyy");
    return false;
  });
  const formatPreview = !boundField ? "—"
    : primary?.format?.includes(DONG_SIGN) ? `${sampleValue(boundField, 0, value.locale)} ${DONG_SIGN}`
    : primary?.format?.includes(DONG_SUFFIX) ? `${sampleValue(boundField, 0, value.locale)} ${DONG_SUFFIX}`
    : primary?.format === "#,##0.00" ? `${sampleValue(boundField, 0, value.locale)},00`
    : primary?.format === "0.0%" ? "12,5%"
    : sampleValue(boundField, 0, value.locale);
  const patchStyle = (patch: Parameters<typeof patchElementStyle>[3]) => {
    if (!primaryRef) return;
    emit(patchElementStyle(value, primaryRef.bandKey,
      primaryRef.elementKey, patch));
  };

  const overflowItems = [
    ...(selection.length > 0 ? [
      { key: "duplicate", icon: <CopyOutlined aria-hidden />,
        label: t('reportDesigner.duplicateShortcut'),
        disabled: locked, onClick: duplicateSelection },
      { key: "cut", icon: <ScissorOutlined aria-hidden />,
        label: t('reportDesigner.cutShortcut'),
        disabled: locked, onClick: () => copySelection(true) },
      { key: "paste", icon: <SnippetsOutlined aria-hidden />,
        label: t('reportDesigner.pasteShortcut'),
        disabled: locked, onClick: pasteClipboard },
      { key: "delete", icon: <DeleteOutlined aria-hidden />,
        label: t('reportDesigner.deleteShortcut'), danger: true,
        disabled: locked, onClick: deleteSelection },
      { type: "divider" as const },
      { key: "align-left", icon: <AlignLeftOutlined aria-hidden />,
        label: t('reportDesigner.alignLeft'), disabled: locked,
        onClick: () => alignSelection("left") },
      { key: "align-center", icon: <AlignCenterOutlined aria-hidden />,
        label: t('reportDesigner.alignCenter'), disabled: locked,
        onClick: () => alignSelection("center") },
      { key: "align-right", icon: <AlignRightOutlined aria-hidden />,
        label: t('reportDesigner.alignRight'), disabled: locked,
        onClick: () => alignSelection("right") },
      { key: "align-top", icon: <VerticalAlignTopOutlined aria-hidden />,
        label: t('reportDesigner.alignTop'), disabled: locked,
        onClick: () => alignSelection("top") },
      { key: "align-middle",
        icon: <VerticalAlignMiddleOutlined aria-hidden />,
        label: t('reportDesigner.alignMiddle'), disabled: locked,
        onClick: () => alignSelection("middle") },
      { key: "align-bottom",
        icon: <VerticalAlignBottomOutlined aria-hidden />,
        label: t('reportDesigner.alignBottom'), disabled: locked,
        onClick: () => alignSelection("bottom") },
    ] : []),
    ...(selection.length >= 3 ? [
      { key: "distribute-x",
        icon: <ColumnWidthOutlined aria-hidden />,
        label: t('reportDesigner.distributeHorizontally'),
        disabled: locked, onClick: () => distributeSelection("x") },
      { key: "distribute-y",
        icon: <ColumnHeightOutlined aria-hidden />,
        label: t('reportDesigner.distributeVertically'),
        disabled: locked, onClick: () => distributeSelection("y") },
    ] : []),
    ...(selection.length >= 2 ? [
      { key: "group", icon: <GroupOutlined aria-hidden />,
        label: t('reportDesigner.groupElementsShortcut'),
        disabled: locked, onClick: groupSelection },
    ] : []),
    ...(primary?.type === "CONTAINER" ? [
      { key: "ungroup", icon: <UngroupOutlined aria-hidden />,
        label: t('reportDesigner.ungroupElements'),
        disabled: locked, onClick: ungroupSelection },
    ] : []),
    // UX28-06: columns-and-groups / add-total live only in
    // the table panel (one owner); overflow duplicated both.
    { type: "divider" as const },
    ...(onPrint ? [
      { type: "divider" as const },
      { key: "print", icon: <PrinterOutlined aria-hidden />,
        label: t('reportDesigner.print'),
        onClick: () => { if (!blockedByErrors("print")) {
          onPrint(value, parameterSubmitValues(
            value.parameters ?? [], paramValues));
        } } },
    ] : []),
    ...(onLoadJrxml ? [
      { key: "jrxml", icon: <FileTextOutlined aria-hidden />,
        label: t('reportDesigner.jrxml'),
        onClick: () => {
          setJrxmlOpen(true); setJrxmlNotes([]);
          setJrxmlPreview(null); setJrxmlApplied(false);
        } },
    ] : []),
    ...(onLoadVersions ? [
      { key: "versions", icon: <HistoryOutlined aria-hidden />,
        label: t('reportDesigner.versionHistory'),
        onClick: () => {
          setVersionsOpen(true);
          setVersions(null);
          setVersionsError(false);
          onLoadVersions().then(setVersions)
            .catch(() => setVersionsError(true));
        } },
    ] : []),
  ];

  const toolbar = (
    <div className="rd-toolbar" role="toolbar"
      aria-label={t('reportDesigner.toolbarLabel')}>
      <div className="rd-toolbar-group rd-toolbar-title">
        <strong title={value.name}>{value.name}</strong>
        <span className={`rd-save-state${dirty ? " dirty" : ""}`}
          role="status" aria-live="polite">
          <span className="rd-dot" aria-hidden />
          {permissionDenied ? t('reportDesigner.noPermission')
            : readOnly ? t('reportDesigner.readOnly')
              : saving ? t('reportDesigner.saving')
              : dirty ? autosavedAt
                  ? t('reportDesigner.unsavedAutosaved',
                      [autosavedAt])
                  : t('reportDesigner.unsaved')
                : t('reportDesigner.saved')}
        </span>
        {mode === "preview" && previewMode === "sample" && (
          <span className="rd-sample-tag">{t('reportDesigner.sampleData')}</span>
        )}
      </div>
      {!permissionDenied && (<div className="rd-toolbar-group rd-toolbar-context">
        <Segmented size="small" className="rd-mode-seg" value={mode}
          title={t('reportDesigner.pagelessHint')}
          aria-label={`${t('reportDesigner.reportMode')}. ${t('reportDesigner.pagelessHint')}`}
          onChange={(v) => switchMode(v as Mode)}
          options={[
            { value: "design", label: t('reportDesigner.modeDesign') },
            { value: "pageless", label: t('reportDesigner.modePageless') },
            { value: "preview", label: t('reportDesigner.modePreview') },
          ]} />
        <span className="rd-divider" aria-hidden />
        {iconBtn(t('reportDesigner.alignLeft'),
          <AlignLeftOutlined aria-hidden />,
          // F-minor C3: beside Bold/Italic these are paragraph
          // align for text (QA pressed Căn giữa on the 18pt
          // title and it only moved the element, text stayed
          // left); element alignment lives in Vị trí & kích
          // thước / overflow. Tables keep element alignment.
          () => primary && TEXT_BEARING_TYPES.includes(primary.type)
            ? patchStyle({ align: "LEFT" })
            : alignSelection("left"),
          { disabled: locked || mode !== "design" || !primary
            || !(TEXT_BEARING_TYPES.includes(primary.type)
              || primary.type === "TABLE"),
            active: !!primary
              && TEXT_BEARING_TYPES.includes(primary.type)
              && (primaryStyle?.align ?? "LEFT") === "LEFT" })}
        {iconBtn(t('reportDesigner.alignCenter'),
          <AlignCenterOutlined aria-hidden />,
          // F-minor C3: beside Bold/Italic these are paragraph
          // align for text (QA pressed Căn giữa on the 18pt
          // title and it only moved the element, text stayed
          // left); element alignment lives in Vị trí & kích
          // thước / overflow. Tables keep element alignment.
          () => primary && TEXT_BEARING_TYPES.includes(primary.type)
            ? patchStyle({ align: "CENTER" })
            : alignSelection("center"),
          { disabled: locked || mode !== "design" || !primary
            || !(TEXT_BEARING_TYPES.includes(primary.type)
              || primary.type === "TABLE"),
            active: !!primary
              && TEXT_BEARING_TYPES.includes(primary.type)
              && (primaryStyle?.align ?? "LEFT") === "CENTER" })}
        {iconBtn(t('reportDesigner.alignRight'),
          <AlignRightOutlined aria-hidden />,
          // F-minor C3: beside Bold/Italic these are paragraph
          // align for text (QA pressed Căn giữa on the 18pt
          // title and it only moved the element, text stayed
          // left); element alignment lives in Vị trí & kích
          // thước / overflow. Tables keep element alignment.
          () => primary && TEXT_BEARING_TYPES.includes(primary.type)
            ? patchStyle({ align: "RIGHT" })
            : alignSelection("right"),
          { disabled: locked || mode !== "design" || !primary
            || !(TEXT_BEARING_TYPES.includes(primary.type)
              || primary.type === "TABLE"),
            active: !!primary
              && TEXT_BEARING_TYPES.includes(primary.type)
              && (primaryStyle?.align ?? "LEFT") === "RIGHT" })}
        <span className="rd-divider" aria-hidden />
        {iconBtn(t('reportDesigner.bold'), <BoldOutlined aria-hidden />,
          () => primary && patchStyle({ bold: !primaryStyle?.bold }),
          { disabled: locked || mode !== "design" || !primary
              || primary.type === "TABLE",
            active: primaryStyle?.bold })}
        {iconBtn(t('reportDesigner.italic'), <ItalicOutlined aria-hidden />,
          () => primary && patchStyle({ italic: !primaryStyle?.italic }),
          { disabled: locked || mode !== "design" || !primary
              || primary.type === "TABLE",
            active: primaryStyle?.italic })}
      </div>)}
      {!permissionDenied && (<div className="rd-toolbar-group rd-toolbar-actions">
        {iconBtn(t('reportDesigner.undoShortcut'), <UndoOutlined aria-hidden />,
          undo, { disabled: mode !== "design"
            || undoStack.length === 0 || locked })}
        {iconBtn(t('reportDesigner.redoShortcut'), <RedoOutlined aria-hidden />,
          redo, { disabled: mode !== "design"
            || redoStack.length === 0 || locked })}
        {iconBtn(t('reportDesigner.globalSearch'),
          <SearchOutlined aria-hidden />,
          () => setJumpOpen(true))}
        <span className="rd-divider" aria-hidden />
        {iconBtn(t('reportDesigner.zoomOut'), <ZoomOutOutlined aria-hidden />,
          () => manualZoom((z) => nextZoomStep(z, -1)),
          { disabled: mode !== "design" })}
        <button type="button" className="rd-zoom" title={t('reportDesigner.fitPage')}
          disabled={mode !== "design"}
          onClick={() => fitZoom()}>
          {Math.round(zoom * 100)}%
        </button>
        {iconBtn(t('reportDesigner.zoomIn'), <ZoomInOutlined aria-hidden />,
          () => manualZoom((z) => nextZoomStep(z, 1)),
          { disabled: mode !== "design" })}
        <span className="rd-divider" aria-hidden />
        {issues.length > 0 ? (
          <button type="button" className="rd-issue-badge"
            title={t('reportDesigner.openErrorList')}
            onClick={() => setShowErrors((v) => !v)}>
            {errorCount > 0
              ? <CloseCircleOutlined aria-hidden />
              : <WarningOutlined aria-hidden />}
            {issues.length}
          </button>
        ) : <span className="rd-issue-slot" aria-hidden />}
        <Button size="small" icon={<DownloadOutlined aria-hidden />}
          disabled={permissionDenied}
          onClick={() => setExportOpen(true)}>
          {t('reportDesigner.export')}
        </Button>
        <Dropdown trigger={["click"]} menu={{ items: overflowItems }}>
          <Button type="text" size="small" className="rd-icon-btn"
            aria-label={t('reportDesigner.moreActions')}
            title={t('reportDesigner.moreActions')}
            icon={<MoreOutlined aria-hidden />} />
        </Dropdown>
        {onPublish && (
          <Button size="small" disabled={locked || saving}
            icon={<SendOutlined aria-hidden />}
            onClick={() => { if (!blockedByErrors("publish")) {
              onPublish(value);
            } }}>
            {t('reportDesigner.publish')}
          </Button>
        )}
        {onSave && (
          <Button size="small" type="primary" loading={saving}
            disabled={(!dirty && !!value.dataset.sourceKey) || locked}
            icon={dirty ? <SaveOutlined aria-hidden />
              : <CheckOutlined aria-hidden />}
            onClick={() => { if (!blockedByErrors()) {
              onSave(value);
            } }}>
            {!value.dataset.sourceKey
              ? t('reportDesigner.saveDraft')
              : t('reportDesigner.save')}
          </Button>
        )}
      </div>)}
    </div>
  );

  const leftRail = (
    <div className="rd-rail" role="tablist" aria-label={t('reportDesigner.leftPanel')}>
      {([
        ["add", t('reportDesigner.elementsTab'), <AppstoreOutlined aria-hidden />],
        ["data", t('reportDesigner.data'), <DatabaseOutlined aria-hidden />],
        ["structure", t('reportDesigner.structure'), <ApartmentOutlined aria-hidden />],
        ["templates", t('reportDesigner.templatesTab'), <LayoutOutlined aria-hidden />],
        ...(onValidateSource && onApplySource
          ? [["source", t('reportDesigner.sourceAdvanced'),
              <CodeOutlined aria-hidden />]] as
              [LeftTab, string, React.ReactNode][]
          : []),
      ] as [LeftTab, string, React.ReactNode][]).map(([key, label, icon]) => (
        <button key={key} type="button" role="tab"
          aria-selected={leftTab === key} title={label}
          className={`rd-rail-btn${leftTab === key ? " active" : ""}${key === "source" ? " rd-rail-source" : ""}`}
          onClick={() => setLeftTab(key)}>
          {icon}
          <span>{label}</span>
        </button>
      ))}
    </div>
  );

  const catalogEntries = filterCatalog(
    addQuery, (type) => ELEMENT_LABEL[type]);
  const addPanel = (
    <>
      <div className="rd-panel-tools rd-palette-search">
        <Input size="small" allowClear
          prefix={<SearchOutlined aria-hidden />}
          placeholder={t('reportDesigner.searchPlaceholder')} aria-label={t('reportDesigner.searchElements')}
          value={addQuery} onChange={(e) => setAddQuery(e.target.value)} />
        <Dropdown disabled={locked} menu={{
          items: BAND_ADDABLE
            .filter((type) => type === "GROUP_HEADER"
              || type === "GROUP_FOOTER"
              || !value.bands.some((b) => b.type === type))
            .map((type) => ({
              key: type, label: BAND_LABEL[type],
              disabled: (type === "GROUP_HEADER"
                || type === "GROUP_FOOTER")
                && !groupBandAvailable(value.groups ?? [],
                  value.bands, type),
              onClick: () => emit(addBand(value, type)),
            })),
        }}>
          <Button size="small" disabled={locked}
            icon={<PlusOutlined aria-hidden />}>
            {t('reportDesigner.band')}
          </Button>
        </Dropdown>
      </div>
      <ScrollCue className="rd-panel-body"
        label={t('reportDesigner.elementsTab')}>
      {!value.dataset.sourceKey && (
        <div className="rd-first-run-cta">
          <span>{t('reportDesigner.noSourceYetHint')}</span>
          {infoTip(t('reportDesigner.noSourceYetHintDetail'))}
          <Button size="small" type="primary" disabled={locked}
            icon={<DatabaseOutlined aria-hidden />}
            onClick={() => setLeftTab("data")}>
            {t('reportDesigner.chooseDataSource')}
          </Button>
        </div>
      )}
      {catalogEntries.length === 0 && (
        <div className="rd-empty">
          <SearchOutlined aria-hidden />
          <span>{t('reportDesigner.noMatchingResults')}</span>
        </div>
      )}
      {ELEMENT_GROUPS.map((group) => {
        const entries = catalogEntries
          .filter((e) => e.group === group.key);
        if (entries.length === 0) return null;
        const folded = !addQuery && collapsedGroups.has(group.key);
        return (
          <div key={group.key} className="rd-palette-group">
            <button type="button" className="rd-group-head"
              aria-expanded={!folded}
              onClick={() => setCollapsedGroups((current) => {
                const next = new Set(current);
                if (next.has(group.key)) next.delete(group.key);
                else next.add(group.key);
                return next;
              })}>
              {folded
                ? <RightOutlined aria-hidden />
                : <DownOutlined aria-hidden />}
              <span>{group.label}</span>
              <small>{entries.length}</small>
            </button>
            {!folded && (
              <div className="rd-palette-grid">
                {entries.map((entry) => (
                  <button key={entry.type} type="button"
                    draggable={!locked} disabled={locked}
                    className="rd-tile"
                    title={entry.type === "TABLE"
                      ? t('reportDesigner.createTableWizard')
                      : t('reportDesigner.addElementToBand', [ELEMENT_LABEL[entry.type].toLowerCase()])}
                    onDragStart={(e) => e.dataTransfer.setData(
                      "text/report-element", entry.type)}
                    onClick={() => activeBandKey
                      && addToBand(activeBandKey, entry.type,
                        undefined, { implicit: !bandExplicit })}>
                    <span className="rd-tile-icon">
                      {ELEMENT_ICON[entry.type]}
                    </span>
                    <span className="rd-tile-label">
                      {ELEMENT_LABEL[entry.type]}
                    </span>
                  </button>
                ))}
              </div>
            )}
          </div>
        );
      })}
      </ScrollCue>
    </>
  );

  const dataPanel = (
    <ScrollCue className="rd-panel-body"
      label={t('reportDesigner.data')}>
      <div className="rd-group-title rd-group-title-row">
        <span>{t('reportDesigner.realSourceRecordType')}</span>
        {infoTip(t('reportDesigner.sourceHint'))}
      </div>
      {dataSources.length > 0 ? (
        <Select size="small" showSearch optionFilterProp="label" className="rd-full"
          aria-label={t('reportDesigner.dataSource')} placeholder={t('reportDesigner.chooseDataSource')}
          disabled={locked}
          value={value.dataset.sourceKey || undefined}
          options={dataSources.map((s) => ({ value: s.key, label: s.label }))}
          onChange={(key) => {
            // Switching source on a report that already has a
            // table/groups is destructive (QA28-E-1): confirm
            // first, cancel leaves the definition untouched.
            const hasContent = (value.groups ?? []).length > 0
              || value.bands.some((b) => b.elements.some(
                (e) => e.type === "TABLE"));
            if (value.dataset.sourceKey
              && key !== value.dataset.sourceKey && hasContent) {
              setPendingSource(key);
              return;
            }
            emit({ ...value, dataset: { ...value.dataset, sourceKey: key } });
            onDataSourceChange?.(key);
          }} />
      ) : (
        <>
          <div className="rd-source-name"
            title={value.dataset.sourceKey || undefined}>
            <DatabaseOutlined aria-hidden />
            <span>{value.dataset.sourceKey
              ? t('reportDesigner.sourceSelected') : t('reportDesigner.noSourceSelectedShort')}</span>
          </div>
          {!value.dataset.sourceKey && (
            <div className="rd-source-cta">
              <p className="rd-muted rd-hint-row" role="status">
                <span>{t('reportDesigner.noSourceYetHint')}</span>
                {infoTip(t('reportDesigner.noSourceYetHintDetail'))}
              </p>
              <div className="rd-inline rd-prop-actions">
                {onCreateDataSource && (
                  <Button size="small" type="primary"
                    disabled={locked}
                    icon={<PlusOutlined aria-hidden />}
                    onClick={() => {
                      flushDraft();
                      onCreateDataSource();
                    }}>
                    {t('reportDesigner.createDataSource')}
                  </Button>
                )}
                {onSave && (
                  <Button size="small" disabled={locked || saving}
                    icon={<SaveOutlined aria-hidden />}
                    onClick={() => {
                      if (!blockedByErrors("save")) {
                        onSave(value);
                      }
                    }}>
                    {t('reportDesigner.saveDraft')}
                  </Button>
                )}
              </div>
            </div>
          )}
        </>
      )}
      {dataSources.length > 0 && !value.dataset.sourceKey && (
        <>
          <p className="rd-muted rd-hint-row" role="status">
            <span>{t('reportDesigner.chooseSourceOrDraftHint')}</span>
            {infoTip(t('reportDesigner.chooseSourceOrDraftHintDetail'))}
          </p>
          <div className="rd-inline rd-prop-actions">
            {onCreateDataSource && (
              <Button size="small" disabled={locked}
                icon={<PlusOutlined aria-hidden />}
                onClick={() => {
                  flushDraft();
                  onCreateDataSource();
                }}>
                {t('reportDesigner.createDataSource')}
              </Button>
            )}
            {onSave && (
              <Button size="small" type="primary"
                disabled={locked || saving}
                icon={<SaveOutlined aria-hidden />}
                onClick={() => {
                  if (!blockedByErrors("save")) {
                    onSave(value);
                  }
                }}>
                {t('reportDesigner.saveDraft')}
              </Button>
            )}
          </div>
        </>
      )}
      {value.dataset.fields.length > 0 && (
        <button type="button" className="rd-field rd-dataset-drag"
          draggable={!locked} disabled={locked}
          title={t('reportDesigner.dragDatasetHint')}
          onDragStart={(e) => e.dataTransfer.setData(
            "text/report-dataset", value.dataset.sourceKey || "dataset")}>
          <TableOutlined aria-hidden />
          <span className="rd-field-name">
            {t('reportDesigner.dragDatasetToTable')}
          </span>
        </button>
      )}
      <div className="rd-group-title rd-group-title-row">
        <span>{t('reportDesigner.fieldsCount', [value.dataset.fields.length])}</span>
      </div>
      {value.dataset.fields.length > 6 && (
        <Input size="small" allowClear
          prefix={<SearchOutlined aria-hidden />}
          placeholder={t('reportDesigner.searchFields')} aria-label={t('reportDesigner.searchFields')}
          value={fieldQuery}
          onChange={(e) => setFieldQuery(e.target.value)} />
      )}
      <div className="rd-fields">
        {fields.length === 0 ? (
          <div className="rd-empty">
            <DatabaseOutlined aria-hidden />
            <span>{value.dataset.fields.length === 0
              ? t('reportDesigner.noDataFields') : t('reportDesigner.noMatchingFields')}</span>
          </div>
        ) : fields.map((field) => (
          <button key={field.key} type="button" className="rd-field"
            draggable={!locked} disabled={locked}
            title={t('reportDesigner.dragFieldHint')}
            onDragStart={(e) => e.dataTransfer.setData(
              "text/report-field", field.key)}
            onClick={() => activeBandKey
              && addToBand(activeBandKey, "FIELD", field.key)}>
            <HolderOutlined aria-hidden className="rd-grip" />
            {field.type === "DATE" || field.type === "DATETIME"
              ? <CalendarOutlined aria-hidden />
              : <DatabaseOutlined aria-hidden />}
            <span className="rd-field-name"
              title={fieldDisplayLabel(field)}>
              {fieldDisplayLabel(field)}
            </span>
            {field.sensitive && (
              <LockOutlined aria-label={t('reportDesigner.sensitiveField')}
                className="rd-sensitive" />
            )}
            <span className="rd-field-type">
              {FIELD_TYPE_LABEL[field.type] ?? field.type}
            </span>
            <span className="rd-sr-only">
              — {t('reportDesigner.addFieldToBand')}
              {field.sensitive ? t('reportDesigner.sensitiveSuffix') : ""}
            </span>
          </button>
        ))}
      </div>
      {systemFields.length > 0 && (
        <details className="rd-advanced rd-system-fields">
          <summary>
            {t('reportDesigner.systemFields')} ({systemFields.length})
          </summary>
          <div className="rd-fields">
            {systemFields.map((field) => (
          <button key={field.key} type="button" className="rd-field"
            draggable={!locked} disabled={locked}
            title={t('reportDesigner.dragFieldHint')}
            onDragStart={(e) => e.dataTransfer.setData(
              "text/report-field", field.key)}
            onClick={() => activeBandKey
              && addToBand(activeBandKey, "FIELD", field.key)}>
            <HolderOutlined aria-hidden className="rd-grip" />
            {field.type === "DATE" || field.type === "DATETIME"
              ? <CalendarOutlined aria-hidden />
              : <DatabaseOutlined aria-hidden />}
            <span className="rd-field-name"
              title={fieldDisplayLabel(field)}>
              {fieldDisplayLabel(field)}
            </span>
            {field.sensitive && (
              <LockOutlined aria-label={t('reportDesigner.sensitiveField')}
                className="rd-sensitive" />
            )}
            <span className="rd-field-type">
              {FIELD_TYPE_LABEL[field.type] ?? field.type}
            </span>
            <span className="rd-sr-only">
              — {t('reportDesigner.addFieldToBand')}
              {field.sensitive ? t('reportDesigner.sensitiveSuffix') : ""}
            </span>
          </button>
            ))}
          </div>
        </details>
      )}
      <details className="rd-advanced" open={!!value.dataset.detail}>
        <summary title={t('reportDesigner.detailRowsHint')}>
          {t('reportDesigner.detailRows')}
        </summary>
        {value.dataset.detail ? (
          <div className="rd-wizard-single">
            <label className="rd-row">
              <span>{t('reportDesigner.detailChildField')}</span>
              <Input size="small" disabled={locked}
                aria-label={t('reportDesigner.detailChildField')}
                value={value.dataset.detail.childField}
                onChange={(e) => emit({ ...value, dataset: {
                  ...value.dataset,
                  detail: { ...value.dataset.detail!,
                    childField: e.target.value },
                } }, false)} />
            </label>
            <div className="rd-group-title">
              {t('reportDesigner.detailFieldsCount',
                [value.dataset.detail.fields.length])}
            </div>
            {value.dataset.detail.fields.map((field, i) => (
              <div key={i} className="rd-prop-list-row"
                style={{ flexWrap: "wrap" }}>
                <Input size="small" className="rd-grow" disabled={locked}
                  aria-label={t('reportDesigner.detailFieldKey', [i + 1])}
                  value={field.key}
                  onChange={(e) => emit({ ...value, dataset: {
                    ...value.dataset,
                    detail: { ...value.dataset.detail!,
                      fields: value.dataset.detail!.fields.map(
                        (f, j) => j === i
                          ? { ...f, key: e.target.value } : f) },
                  } }, false)} />
                <Input size="small" className="rd-grow" disabled={locked}
                  maxLength={REPORT_LIMITS.datasetFieldLabelMaxLength}
                  aria-label={t('reportDesigner.detailFieldLabel', [i + 1])}
                  value={field.label}
                  onChange={(e) => emit({ ...value, dataset: {
                    ...value.dataset,
                    detail: { ...value.dataset.detail!,
                      fields: value.dataset.detail!.fields.map(
                        (f, j) => j === i
                          ? { ...f, label: e.target.value } : f) },
                  } }, false)} />
                <Select size="small" disabled={locked}
                  aria-label={t('reportDesigner.detailFieldType', [i + 1])}
                  value={field.type}
                  options={Object.entries(FIELD_TYPE_LABEL)
                    .map(([v, label]) => ({ value: v, label }))}
                  onChange={(type) => emit({ ...value, dataset: {
                    ...value.dataset,
                    detail: { ...value.dataset.detail!,
                      fields: value.dataset.detail!.fields.map(
                        (f, j) => j === i ? { ...f, type } : f) },
                  } })} />
                <Checkbox disabled={locked}
                  checked={field.sensitive ?? false}
                  aria-label={t('reportDesigner.detailFieldSensitive')}
                  onChange={(e) => emit({ ...value, dataset: {
                    ...value.dataset,
                    detail: { ...value.dataset.detail!,
                      fields: value.dataset.detail!.fields.map(
                        (f, j) => j === i
                          ? { ...f,
                              sensitive: e.target.checked || undefined }
                          : f) },
                  } })}>
                  {t('reportDesigner.detailFieldSensitive')}
                </Checkbox>
                <Button size="small" type="text" danger disabled={locked}
                  aria-label={t('reportDesigner.removeDetailField', [i + 1])}
                  icon={<DeleteOutlined aria-hidden />}
                  onClick={() => emit({ ...value, dataset: {
                    ...value.dataset,
                    detail: { ...value.dataset.detail!,
                      fields: value.dataset.detail!.fields
                        .filter((_f, j) => j !== i) },
                  } })} />
              </div>
            ))}
            <div className="rd-inline rd-prop-actions">
              <Button size="small" disabled={locked
                  || !canAdd(value.dataset.detail!.fields.length,
                    REPORT_LIMITS.datasetFieldsMax)}
                icon={<PlusOutlined aria-hidden />}
                onClick={() => emit({ ...value, dataset: {
                  ...value.dataset,
                  detail: { ...value.dataset.detail!,
                    fields: [...value.dataset.detail!.fields,
                      detailFieldSeed(uniqueKeyFrom(new Set([
                        ...value.dataset.fields.map((f) => f.key),
                        ...value.dataset.detail!.fields.map((f) => f.key),
                      ]), `detailField${value.dataset.detail!.fields.length + 1}`))] },
                } })}>
                {t('reportDesigner.addDetailField')}
              </Button>
              <Button size="small" danger disabled={locked}
                onClick={() => emit({ ...value, dataset: {
                  ...value.dataset, detail: undefined,
                } })}>
                {t('reportDesigner.clearDetailRows')}
              </Button>
            </div>
          </div>
        ) : (
          <Button size="small" disabled={locked}
            icon={<PlusOutlined aria-hidden />}
            onClick={() => emit({ ...value, dataset: {
              ...value.dataset,
              detail: { childField: "lines",
                fields: [detailFieldSeed("detailField1")] },
            } })}>
            {t('reportDesigner.addDetailField')}
          </Button>
        )}
      </details>
      <details className="rd-advanced"
        open={(value.dataset.secondaryDatasets ?? []).length > 0}>
        <summary>{t('reportDesigner.secondaryDatasets')}</summary>
        <div className="rd-wizard-single">
          {(value.dataset.secondaryDatasets ?? []).map(
            (secondary, i) => (
            <div key={i} className="rd-prop-list-row"
              style={{ flexWrap: "wrap" }}>
              <Input size="small" className="rd-grow" disabled={locked}
                aria-label={t('reportDesigner.secondaryName')}
                value={secondary.name}
                onChange={(e) => emit({ ...value, dataset: {
                  ...value.dataset,
                  secondaryDatasets:
                    value.dataset.secondaryDatasets!.map(
                      (s, j) => j === i
                        ? { ...s, name: e.target.value } : s),
                } }, false)} />
              <Select size="small" className="rd-grow" showSearch optionFilterProp="label"
                disabled={locked}
                aria-label={t('reportDesigner.secondarySource')}
                value={secondary.sourceKey || undefined}
                options={dataSources.map((s) => ({
                  value: s.key, label: s.label }))}
                onChange={async (sourceKey) => {
                  const fields = onLoadTableSourceFields
                    ? await onLoadTableSourceFields(sourceKey)
                    : secondary.fields;
                  emit({ ...value, dataset: {
                    ...value.dataset,
                    secondaryDatasets:
                      value.dataset.secondaryDatasets!.map(
                        (s, j) => j === i
                          ? { ...s, sourceKey,
                              fields: fields.length
                                ? fields : s.fields } : s),
                  } });
                }} />
              <span>{secondary.fields.length}</span>
              <Select size="small" className="rd-grow" showSearch optionFilterProp="label" allowClear
                disabled={locked}
                aria-label={t('reportDesigner.secondaryMasterField')}
                placeholder={t('reportDesigner.secondaryJoinNone')}
                value={secondary.masterField || undefined}
                options={value.dataset.fields.map((f) => ({
                  value: f.key, label: fieldDisplayLabel(f) }))}
                onChange={(masterField) => emit({ ...value, dataset: {
                  ...value.dataset,
                  secondaryDatasets:
                    value.dataset.secondaryDatasets!.map(
                      (s, j) => j === i
                        ? { ...s, masterField: masterField || undefined,
                            joinField: !masterField ? undefined
                              : s.joinField
                                ?? (s.fields.some(
                                      (f) => f.key === masterField)
                                    ? masterField
                                    : s.fields[0]?.key) }
                        : s),
                } })} />
              <Select size="small" className="rd-grow" showSearch optionFilterProp="label" allowClear
                disabled={locked}
                aria-label={t('reportDesigner.secondaryJoinField')}
                placeholder={t('reportDesigner.secondaryJoinNone')}
                value={secondary.joinField || undefined}
                options={secondary.fields.map((f) => ({
                  value: f.key, label: fieldDisplayLabel(f) }))}
                onChange={(joinField) => emit({ ...value, dataset: {
                  ...value.dataset,
                  secondaryDatasets:
                    value.dataset.secondaryDatasets!.map(
                      (s, j) => j === i
                        ? { ...s, joinField: joinField || undefined,
                            masterField: !joinField ? undefined
                              : s.masterField
                                ?? (value.dataset.fields.some(
                                      (f) => f.key === joinField)
                                    ? joinField
                                    : value.dataset.fields[0]?.key) }
                        : s),
                } })} />
              <Button size="small" type="text" danger disabled={locked}
                aria-label={t('reportDesigner.removeSecondary')}
                icon={<DeleteOutlined aria-hidden />}
                onClick={() => emit({ ...value, dataset: {
                  ...value.dataset,
                  secondaryDatasets:
                    value.dataset.secondaryDatasets!
                      .filter((_s, j) => j !== i),
                } })} />
            </div>
          ))}
          <Button size="small" disabled={locked
              || !canAddSecondary(
                (value.dataset.secondaryDatasets ?? []).length,
                dataSources.length)}
            icon={<PlusOutlined aria-hidden />}
            onClick={async () => {
              // Valid seed only (A28): a real source whose fields
              // load non-empty; never sourceKey:"" / fields:[].
              const source = dataSources.find((candidate) =>
                !(value.dataset.secondaryDatasets ?? []).some(
                  (s) => s.sourceKey === candidate.key))
                ?? dataSources[0];
              if (!source) return;
              const fields = onLoadTableSourceFields
                ? await onLoadTableSourceFields(source.key) : [];
              if (fields.length === 0) return;
              emit({ ...value, dataset: {
                ...value.dataset,
                secondaryDatasets: [
                  ...(value.dataset.secondaryDatasets ?? []), {
                    name: uniqueKeyFrom(new Set(
                      (value.dataset.secondaryDatasets ?? [])
                        .map((s) => s.name)),
                      `header${(value.dataset.secondaryDatasets
                        ?? []).length + 1}`),
                    sourceType: "RECORD_TYPE",
                    sourceKey: source.key,
                    fields: fields.slice(0,
                      REPORT_LIMITS.datasetFieldsMax),
                  }],
              } });
            }}>
            {t('reportDesigner.addSecondary')}
          </Button>
        </div>
      </details>
      <details className="rd-advanced"
        open={(value.dataset.filters ?? []).length > 0}>
        <summary>{t('reportDesigner.datasetFilters')}</summary>
        <div className="rd-wizard-single">
          {(value.dataset.filters ?? []).map((filter, i) => (
            <div key={i} className="rd-prop-list-row">
              <Select size="small" className="rd-grow" showSearch
                disabled={locked}
                aria-label={t('reportDesigner.filterField', [i + 1])}
                value={filter.field || undefined}
                options={value.dataset.fields.map((f) => ({
                  value: f.key, label: fieldDisplayLabel(f) }))}
                onChange={(field) => emit({ ...value, dataset: {
                  ...value.dataset,
                  filters: (value.dataset.filters ?? []).map(
                    (f, j) => j === i ? { ...f, field } : f),
                } })} />
              <Select size="small" disabled={locked}
                aria-label={t('reportDesigner.filterOperator', [i + 1])}
                value={filter.operator}
                options={FILTER_OPERATORS.map((op) => ({
                  value: op, label: op }))}
                onChange={(operator) => emit({ ...value, dataset: {
                  ...value.dataset,
                  filters: (value.dataset.filters ?? []).map(
                    (f, j) => j === i ? { ...f, operator } : f),
                } })} />
              <Select size="small" className="rd-grow" showSearch
                disabled={locked}
                aria-label={t('reportDesigner.filterParameter', [i + 1])}
                value={filter.parameter || undefined}
                options={(value.parameters ?? []).map((param) => ({
                  value: param.key, label: param.label }))}
                onChange={(parameter) => emit({ ...value, dataset: {
                  ...value.dataset,
                  filters: (value.dataset.filters ?? []).map(
                    (f, j) => j === i ? { ...f, parameter } : f),
                } })} />
              <Button size="small" type="text" danger disabled={locked}
                aria-label={t('reportDesigner.removeDatasetFilter', [i + 1])}
                icon={<DeleteOutlined aria-hidden />}
                onClick={() => emit({ ...value, dataset: {
                  ...value.dataset,
                  filters: (value.dataset.filters ?? [])
                    .filter((_f, j) => j !== i),
                } })} />
            </div>
          ))}
          <Button size="small" disabled={locked
              || !canAddDatasetFilter(
                (value.dataset.filters ?? []).length,
                value.dataset.fields.length,
                (value.parameters ?? []).length)}
            icon={<PlusOutlined aria-hidden />}
            onClick={() => emit({ ...value, dataset: {
              ...value.dataset,
              filters: [...(value.dataset.filters ?? []), {
                field: value.dataset.fields[0].key,
                operator: "EQ" as const,
                parameter: (value.parameters ?? [])[0].key,
              }],
            } })}>
            {t('reportDesigner.addDatasetFilter')}
          </Button>
        </div>
      </details>
      <div className="rd-sample-box">
        <div className="rd-group-title rd-group-title-row">
          <span>{t('reportDesigner.sampleData')}</span>
          <span className="rd-sample-tag">{t('reportDesigner.sampleTag')}</span>
        </div>
        <p className="rd-muted rd-hint-row">
          <span>{t('reportPanels.sampleIntro')}</span>
          {infoTip(t('reportPanels.sampleIntroDetail'))}
        </p>
        <Input.TextArea size="small" rows={4} disabled={locked}
          className="rd-sample-textarea"
          aria-label={t('reportDesigner.sampleJson')}
          placeholder='[{"ten": "An", "so_tien": 1250000}]'
          value={sampleText}
          onChange={(e) => setSampleText(e.target.value)} />
        {sampleError && (
          <p className="rd-export-warn" role="alert">{sampleError}</p>
        )}
        {sampleRows && (
          <p className="rd-muted">
            {value.dataset.sourceKey
              ? t('reportDesigner.usingSampleRowsKeepSource', [sampleRows.length])
              : t('reportDesigner.usingSampleRows', [sampleRows.length])}
          </p>
        )}
        <div className="rd-inline rd-prop-actions">
          <Button size="small" disabled={locked || !sampleText.trim()}
            icon={<PlayCircleOutlined aria-hidden />}
            onClick={() => {
              const parsed = parseSampleJson(sampleText);
              if (!parsed.ok) {
                setSampleError(parsed.error);
                return;
              }
              setSampleError(null);
              setSampleRows(parsed.rows);
              if (!value.dataset.sourceKey) {
                emit({
                  ...value,
                  dataset: { ...value.dataset, fields: parsed.fields },
                });
              }
            }}>
            {t('reportDesigner.applySample')}
          </Button>
          <label className="rd-upload-btn">
            <UploadOutlined aria-hidden /> {t('reportDesigner.uploadJson')}
            <input type="file" accept=".json,application/json" hidden
              disabled={locked}
              onChange={(e) => {
                const file = e.target.files?.[0];
                if (file) {
                  void file.text().then((text) => setSampleText(text));
                }
                e.target.value = "";
              }} />
          </label>
          {sampleRows && (
            <>
              <Button size="small" type="primary"
                icon={<EyeOutlined aria-hidden />}
                onClick={() => {
                  setMode("preview");
                  onSamplePreview?.({
                    ...value,
                    page: {
                      ...value.page,
                      watermark: value.page.watermark ?? t('reportDesigner.sampleWatermark'),
                    },
                  }, sampleRows);
                }}>
                {t('reportDesigner.previewSample')}
              </Button>
              <Button size="small" disabled={locked}
                onClick={() => {
                  setSampleRows(null);
                  setSampleError(null);
                }}>
                {t('reportDesigner.clearSample')}
              </Button>
            </>
          )}
        </div>
      </div>
      <div className="rd-group-title rd-group-title-row">
        <span>{t('reportDesigner.parametersCount', [(value.parameters ?? []).length])}</span>
        <Tooltip title={t('reportDesigner.addParameter')}>
          <Button type="text" size="small" aria-label={t('reportDesigner.addParameter')}
            icon={<PlusOutlined aria-hidden />} disabled={locked}
            onClick={() => setParamDraft({
              key: uniqueKeyFrom(new Set(
                (value.parameters ?? []).map((p) => p.key)),
                `tham_so_${(value.parameters ?? []).length + 1}`),
              label: "", type: "STRING", required: false,
            })} />
        </Tooltip>
      </div>
      {(value.parameters ?? []).length === 0 ? (
        <p className="rd-muted">{t('reportDesigner.noParameters')}</p>
      ) : (value.parameters ?? []).map((param) => (
        <div key={param.key} className="rd-field rd-param-row">
          <span className="rd-field-name" title={param.label}>
            {param.label}{param.required ? " *" : ""}
          </span>
          <span className="rd-field-type">
            {PARAM_TYPE_LABEL[param.type] ?? param.type}
          </span>
          <Tooltip title={t('reportDesigner.editParameter')}>
            <Button type="text" size="small"
              aria-label={`${t('reportDesigner.editParameter')} ${param.label}`}
              icon={<EditOutlined aria-hidden />} disabled={locked}
              onClick={() => setParamDraft({ ...param })} />
          </Tooltip>
          <Tooltip title={t('reportDesigner.deleteParameter')}>
            <Button type="text" size="small" danger
              aria-label={`${t('reportDesigner.deleteParameter')} ${param.label}`}
              icon={<DeleteOutlined aria-hidden />} disabled={locked}
              onClick={() => emit({
                ...value,
                parameters: (value.parameters ?? [])
                  .filter((p) => p.key !== param.key),
              })} />
          </Tooltip>
        </div>
      ))}
      {(value.variables ?? []).length > 0 && (
        <>
          <div className="rd-group-title">{t('reportDesigner.totalVariables')}</div>
          {(value.variables ?? []).map((variable) => (
            <div key={variable.key} className="rd-field rd-param-row"
              title={expressionLabel(value,
                { kind: "VARIABLE", ref: variable.key })}>
              <CalculatorOutlined aria-hidden />
              <span className="rd-field-name">
                {expressionLabel(value,
                  { kind: "VARIABLE", ref: variable.key })}
              </span>
              <span className="rd-field-type">
                {variable.calculation}
              </span>
              <Tooltip title={t('reportDesigner.editVariable')}>
                <Button type="text" size="small"
                  aria-label={`${t('reportDesigner.editVariable')} ${variable.key}`}
                  icon={<EditOutlined aria-hidden />} disabled={locked}
                  onClick={() => setVariableDraft({ ...variable })} />
              </Tooltip>
            </div>
          ))}
        </>
      )}
    </ScrollCue>
  );

  const structurePanel = (
    <>
      <div className="rd-panel-tools">
        <Input size="small" allowClear prefix={<SearchOutlined aria-hidden />}
          placeholder={t('reportDesigner.searchBandsOrElements')} aria-label={t('reportDesigner.searchStructure')}
          value={structureQuery}
          onChange={(e) => setStructureQuery(e.target.value)} />
      </div>
      <ScrollCue className="rd-panel-body"
        label={t('reportDesigner.structure')}>
      <div className="rd-tree" role="tree" aria-label={t('reportDesigner.reportStructure')}
        onKeyDown={(e) => {
          const items = Array.from(e.currentTarget
            .querySelectorAll<HTMLElement>("[role='treeitem']"));
          const current = items.indexOf(
            document.activeElement as HTMLElement);
          if (current < 0) return;
          const rows = items.map((el) => ({
            level: Number(el.getAttribute("aria-level") ?? 1),
            expanded: el.hasAttribute("aria-expanded")
              ? el.getAttribute("aria-expanded") === "true"
              : null,
          }));
          const action = outlineTreeKey(rows, current, e.key);
          if (!action) return;
          e.preventDefault();
          if (action.toggle) {
            const id = items[current]
              .getAttribute("data-outline-id");
            if (id) {
              setCollapsedOutline((prev) => {
                const next = new Set(prev);
                if (next.has(id)) next.delete(id);
                else next.add(id);
                return next;
              });
            }
          } else {
            items[action.focus]?.focus();
          }
        }}>
        {value.bands.map((band) => {
          const bandIssues = issues.filter((i) => i.bandKey === band.key);
          const elements = band.elements.filter((el) => !structureQuery
            || normalizeSearch(elementDisplayName(value, el))
              .includes(normalizeSearch(structureQuery))
            || (el.table?.columns ?? []).some((c) =>
              normalizeSearch(c.label)
                .includes(normalizeSearch(structureQuery))));
          if (structureQuery && elements.length === 0
            && !normalizeSearch(BAND_LABEL[band.type])
              .includes(normalizeSearch(structureQuery))) return null;
          const bandOutlineId = `band:${band.key}`;
          const bandExpanded = !!structureQuery
            || !collapsedOutline.has(bandOutlineId);
          return (
            <div key={band.key} className="rd-tree-band">
              <button type="button" role="treeitem"
                aria-level={1}
                aria-expanded={elements.length > 0
                  ? bandExpanded : undefined}
                data-outline-id={bandOutlineId}
                aria-selected={bandKey === band.key && selection.length === 0}
                className={`rd-tree-row rd-tree-band-row${bandKey === band.key && selection.length === 0 ? " active" : ""}`}
                onClick={() => { setSelection([]); setBandKey(band.key); }}>
                <span className="rd-field-name">
                  {BAND_LABEL[band.type]}
                  {band.groupKey
                    ? ` · ${fieldLabel(value, value.groups?.find(
                      (g) => g.key === band.groupKey)?.field)}` : ""}
                </span>
                {bandIssues.length > 0 && (
                  <span className="rd-tree-badge">{bandIssues.length}</span>
                )}
                <small>{band.height.value} mm</small>
              </button>
              {bandExpanded && elements.map((element) => {
                const active = selection.some((r) =>
                  r.bandKey === band.key && r.elementKey === element.key);
                const elOutlineId = `el:${band.key}:${element.key}`;
                const elExpanded = !!structureQuery
                  || !collapsedOutline.has(elOutlineId);
                const hasOutlineChildren = element.type === "TABLE"
                  && !!element.table;
                return (
                  <div key={element.key}>
                  <button type="button" role="treeitem"
                    aria-level={2}
                    aria-expanded={hasOutlineChildren
                      ? elExpanded : undefined}
                    data-outline-id={elOutlineId}
                    aria-selected={active}
                    className={`rd-tree-row rd-tree-element${active ? " active" : ""}`}
                    title={elementDisplayName(value, element)}
                    draggable={!locked && !structureQuery}
                    onDragStart={(e) => {
                      outlineDragRef.current = {
                        bandKey: band.key, elementKey: element.key,
                      };
                      e.dataTransfer.effectAllowed = "move";
                      e.dataTransfer.setData(
                        "text/report-outline", element.key);
                    }}
                    onDragOver={(e) => {
                      const drag = outlineDragRef.current;
                      if (drag && drag.bandKey === band.key
                        && drag.elementKey !== element.key) {
                        e.preventDefault();
                        e.dataTransfer.dropEffect = "move";
                      }
                    }}
                    onDrop={(e) => {
                      const drag = outlineDragRef.current;
                      outlineDragRef.current = null;
                      if (!drag || drag.bandKey !== band.key) return;
                      e.preventDefault();
                      const to = band.elements.findIndex(
                        (el) => el.key === element.key);
                      emit(reorderElement(
                        value, band.key, drag.elementKey, to));
                      setSelection([drag]);
                      setBandKey(band.key);
                    }}
                    onDragEnd={() => {
                      outlineDragRef.current = null;
                    }}
                    onKeyDown={(e) => {
                      if (!e.altKey || locked
                        || (e.key !== "ArrowUp"
                          && e.key !== "ArrowDown")) return;
                      e.preventDefault();
                      e.stopPropagation();
                      const from = band.elements.findIndex(
                        (el) => el.key === element.key);
                      const to = from
                        + (e.key === "ArrowUp" ? -1 : 1);
                      emit(reorderElement(
                        value, band.key, element.key, to));
                    }}
                    onClick={(e) => {
                      selectElement(
                        { bandKey: band.key, elementKey: element.key },
                        e.shiftKey || e.metaKey || e.ctrlKey);
                      document.querySelector(
                        `[data-element="${element.key}"]`)
                        ?.scrollIntoView(
                          { block: "center", behavior: "smooth" });
                    }}>
                    <span className="rd-field-name">
                      {elementDisplayName(value, element)}
                    </span>
                    {elementDisplayName(value, element)
                        !== ELEMENT_LABEL[element.type] && (
                      <small>{ELEMENT_LABEL[element.type]}</small>
                    )}
                  </button>
                  {elExpanded && element.type === "TABLE" && element.table
                    && tableOutline(element, {
                      header: t("reportTable.outlineHeader"),
                      detail: t("reportTable.outlineDetail"),
                      groupFooter: t("reportTable.outlineGroupFooter"),
                      footer: t("reportTable.outlineFooter"),
                    }, (() => {
                      const sub = nativeSubDatasetView(value, element);
                      return {
                        rowGroups: (value.groups ?? []).map((g) => ({
                          key: g.key, field: g.field,
                          label: g.label ?? fieldLabel(value, g.field),
                        })),
                        subDataset: sub,
                        subDatasetLabels: {
                          dataset: t('reportDesigner.subDatasetGenerated'),
                          fields: t('reportDesigner.subDatasetFields'),
                          parameters:
                            t('reportDesigner.subDatasetParameters'),
                        },
                      };
                    })()).map((node) => node.readOnly ? (
                    <div key={node.id} role="treeitem"
                      aria-level={3 + node.depth}
                      aria-selected={false}
                      tabIndex={-1}
                      aria-readonly="true"
                      className="rd-tree-row rd-tree-table-node rd-tree-readonly"
                      style={{ paddingLeft: 36 + node.depth * 14 }}
                      title={node.detail
                        ? `${node.label} · ${node.detail}`
                        : node.label}>
                      <span className="rd-field-name">{node.label}</span>
                      {node.detail && <small>{node.detail}</small>}
                    </div>
                  ) : (
                    <button key={node.id} type="button" role="treeitem"
                      aria-level={3 + node.depth}
                      aria-selected={active && node.columnKey != null
                        && node.columnKey === tableColumnKey}
                      className={`rd-tree-row rd-tree-table-node${active && node.columnKey != null && node.columnKey === tableColumnKey ? " active" : ""}${node.hidden ? " hidden-col" : ""}`}
                      style={{ paddingLeft: 36 + node.depth * 14 }}
                      title={node.label}
                      onClick={() => {
                        selectElement(
                          { bandKey: band.key,
                            elementKey: element.key }, false);
                        if (node.columnKey) {
                          setTableColumnKey(node.columnKey);
                          setTableLevel("column");
                        } else if (node.kind === "rowGroup") {
                          setTableLevel("table");
                        } else if (node.section === "header"
                            || node.section === "footer"
                            || node.section === "groupFooter") {
                          setTableLevel("headerFooter");
                        } else {
                          setTableLevel("column");
                        }
                      }}>
                      <span className="rd-field-name">{node.label}</span>
                      {node.kind === "columnGroup" && (
                        <small>{t("reportTable.groups")}</small>
                      )}
                      {node.kind === "rowGroup" && (
                        <small>
                          {t('reportDesigner.outlineRowGroup')}
                        </small>
                      )}
                    </button>
                  ))}
                  </div>
                );
              })}
            </div>
          );
        })}
      </div>
      </ScrollCue>
    </>
  );

  const templatesPanel = (
    <ScrollCue className="rd-panel-body"
      label={t('reportDesigner.templatesTab')}>
      {(Object.keys(TEMPLATE_LABEL) as TemplateKey[]).map((key) => (
        <button key={key} type="button" className="rd-template"
          disabled={locked || value.dataset.fields.length === 0}
          title={value.dataset.fields.length === 0
            ? t('reportDesigner.chooseDataSourceFirst') : t('reportDesigner.applyTemplateNamed', [TEMPLATE_LABEL[key]])}
          onClick={() => setTemplatePending(key)}>
          <span className={"rd-template-thumb rd-template-thumb-" + key}
            aria-hidden data-template-thumb={key}>
            <span className="rd-thumb-icon">
              {key === "invoice" ? <FileTextOutlined />
                : key === "debt" ? <WalletOutlined />
                : key === "payroll" ? <TeamOutlined />
                : key === "balance" ? <AccountBookOutlined />
                : <DashboardIcon />}
            </span>
            {key === "dashboard" ? (<>
              <span className="rd-thumb-kpis">
                <span /><span /><span />
              </span>
              <span className="rd-thumb-bars">
                <span /><span /><span /><span />
              </span>
            </>) : key === "payroll" ? (<>
              <span className="rd-thumb-row person" />
              <span className="rd-thumb-row person" />
              <span className="rd-thumb-row person" />
              <span className="rd-thumb-total" />
            </>) : key === "balance" ? (<>
              <span className="rd-thumb-cols">
                <span /><span />
              </span>
              <span className="rd-thumb-cols">
                <span /><span />
              </span>
              <span className="rd-thumb-total center" />
            </>) : key === "debt" ? (<>
              <span className="rd-thumb-row short" />
              <span className="rd-thumb-row" />
              <span className="rd-thumb-row short" />
              <span className="rd-thumb-total" />
            </>) : (<>
              <span className="rd-thumb-title" />
              <span className="rd-thumb-row" />
              <span className="rd-thumb-row short" />
              <span className="rd-thumb-total" />
            </>)}
          </span>
          <span className="rd-template-text">
            <span className="rd-template-name">{TEMPLATE_LABEL[key]}</span>
            {value.dataset.fields.length === 0 && (
              <small className="rd-template-reason">
                {t('reportDesigner.chooseDataSourceInDataPanel')}
              </small>
            )}
          </span>
        </button>
      ))}
    </ScrollCue>
  );

  const leftResizeHandle = (
    <div className="rd-left-resize" role="separator"
      aria-orientation="vertical"
      aria-label={t('reportDesigner.resizeLeftPanel')}
      aria-valuemin={LEFT_PANEL_MIN_WIDTH}
      aria-valuemax={leftMaxWidth}
      aria-valuenow={effectiveLeftWidth}
      tabIndex={0}
      title={t('reportDesigner.resizeLeftPanelHint')}
      onDoubleClick={() => setLeftWidth(LEFT_PANEL_DEFAULT_WIDTH)}
      onKeyDown={(e) => {
        const next = leftPanelWidthForKey(
          e.key, effectiveLeftWidth, leftMaxWidth, e.shiftKey);
        if (next == null) return;
        e.preventDefault();
        e.stopPropagation();
        setLeftWidth(next);
      }}
      onPointerDown={(e) => {
        e.preventDefault();
        e.currentTarget.setPointerCapture(e.pointerId);
        leftDragRef.current = {
          startX: e.clientX, startWidth: effectiveLeftWidth,
        };
        setResizingLeft(true);
      }}
      onPointerMove={(e) => {
        const drag = leftDragRef.current;
        if (!drag) return;
        setLeftWidth(clampLeftPanelWidth(
          drag.startWidth + e.clientX - drag.startX, leftMaxWidth));
      }}
      onPointerUp={() => {
        leftDragRef.current = null;
        setResizingLeft(false);
      }}
      onPointerCancel={() => {
        leftDragRef.current = null;
        setResizingLeft(false);
      }} />
  );

  const sourcePanel = onValidateSource && onApplySource ? (
    <ScrollCue className="rd-panel-body"
      label={t('reportDesigner.source')}>
      {sourceHash === null ? (
        <div className="rd-empty">
          <span>{t('reportPanels.sourceLoading')}</span>
        </div>
      ) : (
        <SourcePanel key={sourceNonce}
          definition={value}
          currentHash={sourceHash}
          readOnly={locked}
          onValidate={onValidateSource}
          onApply={async (text, confirmOverwrite) => {
            const result = await onApplySource(
              text, sourceHash, confirmOverwrite);
            setSourceHash(result.contentHash);
            return result;
          }}
          onApplied={(definition) => {
            // Permissions never travel through source: keep
            // the open report's ACL untouched (same rule as
            // JRXML import), canvas/outline re-render from
            // the applied definition through emit/history.
            const { permissions: _applied, ...rest } = definition;
            const next = value.permissions
              ? { ...rest, permissions: value.permissions }
              : rest;
            sourceAppliedRef.current = next;
            sourceBaseRef.current = next;
            emit(next);
          }} />
      )}
    </ScrollCue>
  ) : null;

  const leftPanel = mode === "design" && !permissionDenied && (
    <aside className="rd-left" aria-label={t('reportDesigner.designPanel')}>
      {leftRail}
      <div className="rd-panel rd-left-panel">
        <div className="rd-panel-head">
          {{ add: t('reportDesigner.elementsTab'), data: t('reportDesigner.data'), structure: t('reportDesigner.structure'),
            templates: t('reportDesigner.templatesTab'),
            source: t('reportDesigner.source') }[leftTab]}
        </div>
        {{ add: addPanel, data: dataPanel, structure: structurePanel,
          templates: templatesPanel, source: sourcePanel }[leftTab]}
      </div>
    </aside>
  );

  const bandOffsets = useMemo(() => {
    const offsets = new Map<string, number>();
    let y = 0;
    for (const band of value.bands) {
      offsets.set(band.key, y);
      y += collapsed.has(band.key) ? 7 : band.height.value;
    }
    return offsets;
  }, [value.bands, collapsed]);

  const onElementPointerDown = (
    e: React.PointerEvent, band: ReportBand, element: ReportElement,
  ) => {
    e.stopPropagation();
    const additive = e.shiftKey || e.metaKey || e.ctrlKey;
    if (additive) {
      additivePointerRef.current = {
        elementKey: element.key, at: Date.now(),
      };
    }
    // R6 inline edit 1-click (Active): clicking an already
    // selected text element enters edit; first click selects.
    const wasSelected = selection.length === 1
      && selection[0].bandKey === band.key
      && selection[0].elementKey === element.key;
    selectElement({ bandKey: band.key, elementKey: element.key }, additive);
    if (wasSelected && !locked && !additive
      && (element.type === "TEXT" || element.type === "SIGNATURE")
      && editing?.elementKey !== element.key) {
      // Defer past pointerup/focus so the editor is not blurred
      // shut by the same click that opened it.
      const editTarget = { bandKey: band.key,
        elementKey: element.key, text: element.text ?? "" };
      window.setTimeout(() => setEditing(editTarget), 60);
      return;
    }
    if (locked || editing?.elementKey === element.key) return;
    const refs = additive
      ? [...selection.filter((r) => !(r.bandKey === band.key
        && r.elementKey === element.key)),
        { bandKey: band.key, elementKey: element.key }]
      : selection.some((r) => r.bandKey === band.key
        && r.elementKey === element.key) ? selection
        : [{ bandKey: band.key, elementKey: element.key }];
    dragRef.current = {
      kind: "move", before: value,
      startX: e.clientX, startY: e.clientY, refs,
    };
    try { (e.currentTarget as HTMLElement).setPointerCapture(e.pointerId); } catch { /* synthetic pointer */ }
  };

  const onElementPointerMove = (e: React.PointerEvent) => {
    const drag = dragRef.current;
    if (!drag || drag.kind !== "move" || !drag.refs) return;
    let dx = (e.clientX - drag.startX) / pxPerMm;
    let dy = (e.clientY - drag.startY) / pxPerMm;
    if (Math.abs(dx) < 0.2 && Math.abs(dy) < 0.2) return;
    drag.moved = true;
    if (snap && drag.refs.length === 1) {
      const ref = drag.refs[0];
      const band = drag.before.bands.find((b) => b.key === ref.bandKey);
      const element = band?.elements.find((el) => el.key === ref.elementKey);
      if (band && element) {
        const others = band.elements
          .filter((el) => el.key !== element.key)
          .map((el) => ({
            x: el.x.value, y: el.y.value,
            width: el.width.value, height: el.height.value,
          }));
        const snapped = snapRect({
          x: element.x.value + dx, y: element.y.value + dy,
          width: element.width.value, height: element.height.value,
        }, others, printable);
        dx = snapped.x - element.x.value;
        dy = snapped.y - element.y.value;
        setGuides(snapped.guides.map((g) => g.axis === "y"
          ? { ...g, at: g.at + (bandOffsets.get(band.key) ?? 0) } : g));
        if (snapped.guides.length === 0) {
          dx = Math.round(element.x.value + dx) - element.x.value;
          dy = Math.round(element.y.value + dy) - element.y.value;
        }
      }
    } else if (snap && drag.refs.length > 1) {
      // Magnetic snap for a multi-selection by its bounding box
      // (parity A2); siblings outside the selection are targets.
      const picked = drag.refs.flatMap((ref) => {
        const band = drag.before.bands.find(
          (b) => b.key === ref.bandKey);
        const element = band?.elements.find(
          (el) => el.key === ref.elementKey);
        return band && element ? [{ band, element }] : [];
      });
      const sameBand = picked.length > 0 && picked.every(
        (i) => i.band.key === picked[0].band.key);
      if (sameBand) {
        const box = {
          x: Math.min(...picked.map((i) => i.element.x.value)),
          y: Math.min(...picked.map((i) => i.element.y.value)),
          width: Math.max(...picked.map(
            (i) => i.element.x.value + i.element.width.value))
            - Math.min(...picked.map((i) => i.element.x.value)),
          height: Math.max(...picked.map(
            (i) => i.element.y.value + i.element.height.value))
            - Math.min(...picked.map((i) => i.element.y.value)),
        };
        const pickedKeys = new Set(picked.map((i) => i.element.key));
        const others = picked[0].band.elements
          .filter((el) => !pickedKeys.has(el.key))
          .map((el) => ({
            x: el.x.value, y: el.y.value,
            width: el.width.value, height: el.height.value,
          }));
        const snapped = snapMoveBox(box, dx, dy, others, printable);
        dx = snapped.dx;
        dy = snapped.dy;
        setGuides(snapped.guides.map((g) => g.axis === "y"
          ? { ...g, at: g.at
            + (bandOffsets.get(picked[0].band.key) ?? 0) } : g));
      } else {
        dx = Math.round(dx);
        dy = Math.round(dy);
      }
    } else if (snap) {
      dx = Math.round(dx);
      dy = Math.round(dy);
    }
    onChange(moveElements(drag.before, drag.refs, dx, dy));
  };

  const endDrag = () => {
    const drag = dragRef.current;
    if (drag?.moved) {
      setUndoStack((s) => [...s.slice(-99), drag.before]);
      setRedoStack([]);
    }
    dragRef.current = null;
    setGuides([]);
    setMarquee(null);
  };

  const canvas = (
    <section className="rd-canvas" aria-label={t('reportDesigner.reportPage')} ref={canvasRef}
      data-ui-gate-dead-area="canvas" data-ui-gate-bottom-inset="28"
     
      onPointerDown={(e) => {
        if (e.target === e.currentTarget) {
          setSelection([]);
          setBandKey(null);
        }
      }}>
      {permissionDenied ? (
        <div className="rd-empty rd-canvas-empty" role="alert">
          <LockOutlined aria-hidden />
          <span>{t('reportDesigner.noPermissionViewReport')}</span>
        </div>
      ) : (
        <div className="rd-sheet-wrap"
          style={{ width: sheetW + (rulers ? 28 : 0) }}>
          {rulers && (
            <div className="rd-ruler rd-ruler-x"
              style={{ width: sheetW, marginLeft: 28 }} aria-hidden>
              {Array.from({ length: Math.floor(sheetWmm / 10) + 1 },
                (_, i) => (
                  <span key={i}
                    className={i % 5 === 0 ? "major" : "minor"}
                    style={{ left: i * 10 * pxPerMm }}>
                    {i % 5 === 0 ? i * 10 : ""}
                  </span>
                ))}
            </div>
          )}
          <div className="rd-sheet-row">
            {rulers && (
              <div className="rd-ruler rd-ruler-y" aria-hidden
                style={{ height: Math.max(560, sheetHmm * pxPerMm * 0.72) }}>
                {Array.from({ length: Math.floor(sheetHmm / 10) + 1 },
                  (_, i) => (
                    <span key={i}
                      className={i % 5 === 0 ? "major" : "minor"}
                      style={{ top: i * 10 * pxPerMm }}>
                      {i % 5 === 0 ? i * 10 : ""}
                    </span>
                  ))}
              </div>
            )}
            <div className="rd-sheet" style={{
              width: sheetW,
              minHeight: Math.max(560, sheetHmm * pxPerMm * 0.72),
              ...guillocheSheetStyle(value.page),
            }}>
              {value.page.watermark && (
                <span className="rd-watermark" aria-hidden>
                  {value.page.watermark}
                </span>
              )}
              <div className="rd-margin-guide" aria-hidden style={{
                left: marginL, right: marginR, top: marginT, bottom: marginB,
              }} />
              <div className="rd-printable"
                style={{
                  marginLeft: marginL, marginRight: marginR,
                  marginTop: marginT, marginBottom: marginB,
                  backgroundSize: grid
                    ? `${5 * pxPerMm}px ${5 * pxPerMm}px` : undefined,
                }}
                data-grid={grid || undefined}
                onPointerDown={(e) => {
                  if (locked) return;
                  // Real controls inside the canvas (empty-detail
                  // add-table / data-source buttons) must receive
                  // their click: marquee pointer capture here stole
                  // it and the table wizard never opened by mouse.
                  if ((e.target as HTMLElement).closest(
                    "button, input, select, textarea, a")) return;
                  const rect = (e.currentTarget as HTMLElement)
                    .getBoundingClientRect();
                  dragRef.current = {
                    kind: "marquee", before: value,
                    startX: e.clientX, startY: e.clientY,
                    marqueeStart: {
                      x: (e.clientX - rect.left) / pxPerMm,
                      y: (e.clientY - rect.top) / pxPerMm,
                    },
                  };
                  try { (e.currentTarget as HTMLElement).setPointerCapture(e.pointerId); } catch { /* synthetic pointer */ }
                }}
                onPointerMove={(e) => {
                  const drag = dragRef.current;
                  if (!drag || drag.kind !== "marquee"
                    || !drag.marqueeStart) return;
                  const rect = (e.currentTarget as HTMLElement)
                    .getBoundingClientRect();
                  const x = (e.clientX - rect.left) / pxPerMm;
                  const y = (e.clientY - rect.top) / pxPerMm;
                  if (Math.abs(x - drag.marqueeStart.x) < 1
                    && Math.abs(y - drag.marqueeStart.y) < 1) return;
                  drag.moved = true;
                  setMarquee({
                    x: Math.min(x, drag.marqueeStart.x),
                    y: Math.min(y, drag.marqueeStart.y),
                    width: Math.abs(x - drag.marqueeStart.x),
                    height: Math.abs(y - drag.marqueeStart.y),
                  });
                }}
                onPointerUp={(e) => {
                  const drag = dragRef.current;
                  if (drag?.kind === "marquee" && drag.moved && marquee) {
                    const refs: ElementRef[] = [];
                    for (const band of value.bands) {
                      const offset = bandOffsets.get(band.key) ?? 0;
                      for (const element of band.elements) {
                        const top = offset + element.y.value;
                        if (element.x.value < marquee.x + marquee.width
                          && element.x.value + element.width.value > marquee.x
                          && top < marquee.y + marquee.height
                          && top + element.height.value > marquee.y) {
                          refs.push({
                            bandKey: band.key, elementKey: element.key,
                          });
                        }
                      }
                    }
                    setSelection(refs);
                    if (refs[0]) setBandKey(refs[0].bandKey);
                  } else if (drag?.kind === "marquee") {
                    const bandEl = (e.target as HTMLElement)
                      .closest("[data-band]");
                    setSelection([]);
                    setBandKey(bandEl?.getAttribute("data-band") ?? null);
                  }
                  endDrag();
                }}>
                {guides.map((guide, i) => (
                  <span key={i} aria-hidden
                    className={`rd-guide rd-guide-${guide.axis}`}
                    style={guide.axis === "x"
                      ? { left: guide.at * pxPerMm }
                      : { top: guide.at * pxPerMm }} />
                ))}
                {marquee && (
                  <span className="rd-marquee" aria-hidden style={{
                    left: marquee.x * pxPerMm, top: marquee.y * pxPerMm,
                    width: marquee.width * pxPerMm,
                    height: marquee.height * pxPerMm,
                  }} />
                )}
                {value.bands.map((band, bandIndex) => {
                  const isBandSelected = bandKey === band.key
                    && selection.length === 0;
                  const isCollapsed = collapsed.has(band.key);
                  // Canvas shows flow geometry, same as print:
                  // authored y is row order (bandFlowRows).
                  const flow = bandFlowRows(band,
                    { canvasTableHeight: true });
                  const contentMm = flow.heightMm;
                  const bandH = isCollapsed ? 7 * pxPerMm
                    : Math.max(34, band.height.value * pxPerMm,
                      contentMm * pxPerMm);
                  const bandIssues = issues.filter(
                    (i) => i.bandKey === band.key && !i.elementKey);
                  return (
                    <div key={band.key} data-band={band.key}
                      className={`rd-band${isBandSelected ? " selected" : ""}${band.type === "PAGE_FOOTER" ? " footer" : ""}${band.type === "DETAIL" && !isCollapsed ? " detail" : ""}${dropBandKey === band.key ? " drop" : ""}`}
                      style={{ height: bandH }}
                      onPointerDown={() => {
                        setBandKey(band.key);
                        if (selection.length === 0) return;
                      }}
                      onDragOver={(e) => {
                        e.preventDefault();
                        if (e.dataTransfer.types.some((type) =>
                          type.startsWith("text/report-"))) {
                          setDropBandKey(band.key);
                        }
                      }}
                      onDragLeave={() => setDropBandKey((k) =>
                        k === band.key ? null : k)}
                      onDrop={(e) => {
                        setDropBandKey(null);
                        if (locked) return;
                        const draggedBand = e.dataTransfer.getData(
                          "text/report-band");
                        if (draggedBand) {
                          emit(moveBand(value, draggedBand, bandIndex));
                          setSelection([]);
                          setBandKey(draggedBand);
                          return;
                        }
                        if (e.dataTransfer.getData("text/report-dataset")) {
                          const table = datasetTableElement(value);
                          if (table) {
                            emit(addElement(value, band.key, table));
                            setSelection([{
                              bandKey: band.key, elementKey: table.key,
                            }]);
                            setBandKey(band.key);
                          }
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
                        draggable={!locked}
                        aria-label={t('reportDesigner.bandNamed', [BAND_LABEL[band.type]])}
                        title={isCollapsed ? t('reportDesigner.bandPillTitleExpand', [BAND_LABEL[band.type], band.height.value]) : t('reportDesigner.bandPillTitleCollapse', [BAND_LABEL[band.type], band.height.value])}
                        onDragStart={(e) => {
                          e.dataTransfer.setData(
                            "text/report-band", band.key);
                          e.dataTransfer.effectAllowed = "move";
                        }}
                        onKeyDown={(e) => {
                          if (locked) return;
                          if (e.key === "ArrowUp") {
                            e.preventDefault(); e.stopPropagation();
                            emit(moveBand(value, band.key, bandIndex - 1));
                          } else if (e.key === "ArrowDown") {
                            e.preventDefault(); e.stopPropagation();
                            emit(moveBand(value, band.key, bandIndex + 1));
                          }
                        }}
                        onClick={() => {
                          setSelection([]);
                          setBandKey(band.key);
                          setBandExplicit(true);
                        }}
                        onDoubleClick={() => setCollapsed((current) => {
                          const next = new Set(current);
                          if (next.has(band.key)) next.delete(band.key);
                          else next.add(band.key);
                          return next;
                        })}>
                        <HolderOutlined aria-hidden />
                        <span>{BAND_LABEL[band.type]}</span>
                        {bandIssues.length > 0 && (
                          <WarningOutlined aria-label={t('reportDesigner.bandHasErrors')}
                            className="rd-band-warn" />
                        )}
                        <small>
                          {band.groupKey
                            ? `${fieldLabel(value, value.groups?.find(
                              (g) => g.key === band.groupKey)?.field)} · `
                            : ""}
                          {band.height.value} mm
                        </small>
                      </button>
                      {!isCollapsed && band.elements.length === 0
                        && band.type !== "DETAIL" && (
                        <span className="rd-band-empty" aria-hidden>
                          {t('reportDesigner.dragElementsHere')}
                        </span>
                      )}
                      {!isCollapsed && band.elements.length === 0
                        && band.type === "DETAIL" && (
                        <div className="rd-detail-empty">
                          <TableOutlined aria-hidden />
                          <span>{t('reportDesigner.emptyDetailBand')}</span>
                          {!locked && (
                            <span className="rd-inline">
                              <Button size="small"
                                icon={<TableOutlined aria-hidden />}
                                onClick={() => addToBand(
                                  band.key, "TABLE")}>
                                {t('reportDesigner.addTable')}
                              </Button>
                              {!value.dataset.sourceKey && (
                                <Button size="small"
                                  icon={<DatabaseOutlined aria-hidden />}
                                  onClick={() => setLeftTab("data")}>
                                  {t('reportDesigner.chooseDataSource')}
                                </Button>
                              )}
                            </span>
                          )}
                        </div>
                      )}
                      {!isCollapsed && band.elements.map((element) => {
                        const isSelected = selection.some((r) =>
                          r.bandKey === band.key
                          && r.elementKey === element.key);
                        const isPrimary = primaryRef?.bandKey === band.key
                          && primaryRef.elementKey === element.key;
                        const style = elementStyle(value, element);
                        return (
                          <div key={element.key} data-element={element.key}
                            role="button" tabIndex={0}
                            aria-label={["TABLE", "MATRIX", "CROSSTAB",
                              "CONTAINER"].includes(element.type)
                              ? undefined
                              : element.type === "PAGE_NUMBER"
                                ? `${element.pageNumber?.mode
                                  === "CURRENT_TOTAL"
                                  ? t('reportDesigner.pageNumberSampleTotal')
                                  : t('reportDesigner.pageNumberSample')}`
                                  + " — " + t('reportDesigner.pageNumber')
                                : elementDisplayName(value, element)}
                            aria-pressed={isSelected}
                            title={elementDisplayName(value, element)}
                            className={`rd-element type-${element.type.toLowerCase()}${isSelected ? " selected" : ""}${locked ? " locked" : ""}${dropElementKey === element.key ? " drop-target" : ""}${(() => {
                              const sev = elementIssueSeverity(
                                issues, band.key, element.key);
                              return sev ? ` has-issue issue-${sev}` : "";
                            })()}`}
                            onDragOver={(e) => {
                              if (locked || !["TABLE", "MATRIX", "CROSSTAB",
                                "CHART", "SPARKLINE", "GAUGE"]
                                .includes(element.type)
                                || !e.dataTransfer.types
                                  .includes("text/report-field")) return;
                              e.preventDefault();
                              e.stopPropagation();
                              setDropElementKey(element.key);
                            }}
                            onDragLeave={() => setDropElementKey((k) =>
                              k === element.key ? null : k)}
                            onDrop={(e) => {
                              const fieldKey = e.dataTransfer.getData(
                                "text/report-field");
                              if (!fieldKey) return;
                              e.preventDefault();
                              e.stopPropagation();
                              setDropElementKey(null);
                              setDropBandKey(null);
                              if (locked) return;
                              const result = dropFieldOnElement(value, {
                                bandKey: band.key,
                                elementKey: element.key,
                              }, fieldKey);
                              if (result.action === "column-duplicate") {
                                setDropStatus(t(
                                  'reportDesigner.columnAlreadyExists'));
                                return;
                              }
                              if (result.action === "unsupported"
                                || result.action === "unknown-field") return;
                              emit(result.def);
                              setSelection([{
                                bandKey: band.key,
                                elementKey: element.key,
                              }]);
                              setBandKey(band.key);
                              setDropStatus(t(
                                'reportDesigner.fieldBound'));
                            }}
                            style={{
                              left: element.x.value * pxPerMm,
                              top: (flow.yByElementKey.get(element.key)
                                ?? element.y.value) * pxPerMm,
                              width: element.width.value * pxPerMm,
                              height: Math.max(18,
                                element.height.value * pxPerMm),
                              color: style?.color,
                              background: style?.backgroundColor,
                              border: style?.border
                                ? `${Math.max(1, (style.borderWidthPt ?? 0.5) * 96 / 72)}px solid ${style.borderColor ?? "var(--ds-border-mid)"}` : undefined,
                              textAlign: style?.align?.toLowerCase() as
                                "left" | "center" | "right" | undefined,
                              // F-minor C3/C5: canvas must show
                              // the authored weight/style, not
                              // only print it.
                              fontWeight: style?.bold ? 700 : undefined,
                              fontStyle: style?.italic
                                ? "italic" : undefined,
                              textDecoration: [
                                style?.underline ? "underline" : "",
                                style?.strikethrough
                                  ? "line-through" : "",
                              ].filter(Boolean).join(" ") || undefined,
                              fontSize: style?.fontSizePt
                                ? style.fontSizePt * zoom * 1.12 : undefined,
                              fontFamily: style?.fontFamily
                                ? reportFontCss(style.fontFamily)
                                : undefined,
                              transform: rotationCss(element),
                            }}
                            onFocus={() => {
                              // Shift-click multi-select: focus
                              // follows pointerdown and must not
                              // collapse the additive selection.
                              const additive = additivePointerRef.current;
                              if (additive
                                && additive.elementKey === element.key
                                && Date.now() - additive.at < 1000) {
                                return;
                              }
                              setSelection([{
                                bandKey: band.key, elementKey: element.key,
                              }]);
                              setBandKey(band.key);
                            }}
                            onKeyDown={(e) => {
                              // role=button phai kich hoat duoc bang
                              // Enter/Space nhu nhap dup (QA a11y).
                              if (locked || (e.key !== "Enter"
                                && e.key !== " ")) return;
                              e.preventDefault();
                              if (element.type === "TEXT"
                                || element.type === "SIGNATURE") {
                                setEditing({
                                  bandKey: band.key,
                                  elementKey: element.key,
                                  text: element.text ?? "",
                                });
                              } else if (element.type === "TABLE") {
                                setWizardOpen(true);
                              } else if (element.type === "FIELD") {
                                setExprTarget({
                                  title: t('reportDesigner.fieldExpression'),
                                  initial: element.expression,
                                  apply: (expr) => emit(updateElement(
                                    value, band.key, element.key,
                                    { expression: expr })),
                                });
                              }
                            }}
                            onPointerDown={(e) =>
                              onElementPointerDown(e, band, element)}
                            onPointerMove={onElementPointerMove}
                            onPointerUp={endDrag}
                            onContextMenu={(e) => {
                              if (locked || element.type !== "TABLE") {
                                return;
                              }
                              e.preventDefault();
                              selectElement({ bandKey: band.key,
                                elementKey: element.key }, false);
                              setBandKey(band.key);
                              setTableMenu({ x: e.clientX,
                                y: e.clientY, bandKey: band.key,
                                elementKey: element.key });
                            }}
                            onDoubleClick={() => {
                              if (locked) return;
                              if (element.type === "TEXT"
                                || element.type === "SIGNATURE") {
                                setEditing({
                                  bandKey: band.key,
                                  elementKey: element.key,
                                  text: element.text ?? "",
                                });
                              } else if (element.type === "TABLE") {
                                setWizardOpen(true);
                              } else if (element.type === "FIELD") {
                                setExprTarget({
                                  title: t('reportDesigner.fieldExpression'),
                                  initial: element.expression,
                                  apply: (expr) => emit(updateElement(
                                    value, band.key, element.key,
                                    { expression: expr })),
                                });
                              }
                            }}>
                            {["TABLE", "MATRIX", "CROSSTAB", "CONTAINER"]
                              .includes(element.type) && (
                              <span className="rd-sr-only">
                                {elementDisplayName(value, element)}:{" "}
                              </span>
                            )}
                            <span className="rd-element-body">
                              {renderElementBody(element)}
                            </span>
                            {isPrimary && selection.length === 1
                              && element.type === "TABLE"
                              && element.table && !locked && (
                              <span className="rd-table-handles"
                                role="toolbar"
                                aria-label={t("reportTable.columns")}>
                                {element.table.columns
                                  .filter((c) => c.visible !== false)
                                  .map((col, ci) => (
                                  <button key={col.key} type="button"
                                    className={`rd-table-handle${col.key === tableColumnKey ? " active" : ""}`}
                                    aria-label={t('reportDesigner.tableColumnHandle', [ci + 1, col.label])}
                                    title={col.label}
                                    onPointerDown={(e) =>
                                      e.stopPropagation()}
                                    onClick={(e) => {
                                      e.stopPropagation();
                                      setTableColumnKey(col.key);
                                      setTableLevel("column");
                                    }}>
                                    {ci + 1}
                                  </button>
                                ))}
                              </span>
                            )}
                            {elementIssueSeverity(
                              issues, band.key, element.key) && (
                              <span className="rd-element-issue-badge"
                                aria-hidden
                                title={issues.find((i) =>
                                  i.bandKey === band.key
                                  && i.elementKey === element.key)
                                  ?.message}>
                                <WarningOutlined aria-hidden />
                              </span>
                            )}
                            {isPrimary && selection.length === 1
                              && !locked && HANDLES.map((handle) => (
                              <span key={handle} aria-hidden
                                className={`rd-handle ${handle}`}
                                onPointerDown={(e) => {
                                  e.stopPropagation();
                                  dragRef.current = {
                                    kind: "resize", before: value,
                                    startX: e.clientX, startY: e.clientY,
                                    refs: [{
                                      bandKey: band.key,
                                      elementKey: element.key,
                                    }],
                                    handle,
                                  };
                                  try { (e.currentTarget as HTMLElement).setPointerCapture(e.pointerId); } catch { /* synthetic pointer */ }
                                }}
                                onPointerMove={(e) => {
                                  const drag = dragRef.current;
                                  if (!drag || drag.kind !== "resize"
                                    || !drag.handle || !drag.refs) return;
                                  drag.moved = true;
                                  let dx = (e.clientX - drag.startX)
                                    / pxPerMm;
                                  let dy = (e.clientY - drag.startY)
                                    / pxPerMm;
                                  if (snap) {
                                    const others = band.elements
                                      .filter((el) =>
                                        el.key !== element.key)
                                      .map((el) => ({
                                        x: el.x.value,
                                        y: el.y.value,
                                        width: el.width.value,
                                        height: el.height.value,
                                      }));
                                    const snapped = snapResizeDelta(
                                      {
                                        x: element.x.value,
                                        y: element.y.value,
                                        width: element.width.value,
                                        height: element.height.value,
                                      }, drag.handle, dx, dy, others,
                                      printable, band.height.value);
                                    dx = snapped.dx;
                                    dy = snapped.dy;
                                    setGuides(snapped.guides.map(
                                      (g) => g.axis === "y"
                                        ? { ...g, at: g.at
                                          + (bandOffsets.get(band.key)
                                            ?? 0) } : g));
                                  }
                                  onChange(resizeElement(
                                    drag.before, drag.refs[0].bandKey,
                                    drag.refs[0].elementKey, drag.handle,
                                    dx, dy));
                                }}
                                onPointerUp={endDrag} />
                            ))}
                          </div>
                        );
                      })}
                      {!isCollapsed && band.type === "DETAIL" && (() => {
                        const tables = band.elements.filter(
                          (e) => e.type === "TABLE" && e.table);
                        const table = tables[0];
                        // Ghost repetition rows are decorative:
                        // with a second table below they would
                        // draw over it (PARITY28-B canvas
                        // finding), so multi-table bands skip
                        // the ghost entirely.
                        if (!table?.table || tables.length > 1) {
                          return null;
                        }
                        if ((value.groups ?? []).some((g) =>
                            displayModeOf(g) === "MERGE_ROWS")) {
                          return null;
                        }
                        const ghostLayout = solveTableLayout(table,
                          value.dataset.fields, printable, 0,
                          contentProfileFromRows(table,
                            value.dataset.fields, sampleRows ?? [], {
                              groupFields: (value.groups ?? [])
                                .map((g) => g.field),
                            }));
                        const ghostPct = layoutPercents(ghostLayout);
                        return (
                          <span className="rd-detail-ghost" data-ghost="true"
                            aria-hidden style={{
                              left: table.x.value * pxPerMm + 1,
                              top: ((flow.yByElementKey.get(table.key)
                                ?? table.y.value)
                                + table.height.value) * pxPerMm,
                              width: table.width.value * pxPerMm - 2,
                            }}>
                            <span className="rd-ghost-tag">
                              {sampleRows?.length
                                ? t('reportDesigner.sampleEnteredTag')
                                : t('reportDesigner.samplePlaceholderTag')}
                            </span>
                            {Array.from({ length: Math.min(5,
                              Math.max(0, Math.floor((
                                printableHeightMm(value)
                                - value.bands
                                  .filter((b) => b.type !== "DETAIL")
                                  .reduce((sum, b) =>
                                    sum + b.height.value, 0)
                                - table.y.value - table.height.value)
                                / 6))) },
                              (_, i) => i + ((value.groups ?? [])
                                .some((g) => displayModeOf(g)
                                  === "MERGE_ROWS")
                                && (value.groups ?? []).length > 1
                                ? 4 : 3)).map((row) => (
                              <span key={row}
                                className="rd-table-row rd-table-sample">
                                {ghostLayout.rowNumberMm > 0 && (
                                  <span style={{
                                    width: `${ghostPct.rowNumberPct}%`,
                                    textAlign: "center",
                                  }}>{row + 1}</span>
                                )}
                                {ghostLayout.leaves.map((leaf) => {
                                  const field = value.dataset.fields
                                    .find((f) => f.key
                                      === leaf.column.expression.ref);
                                  // Ghost rows keep the grouped
                                  // shape: group values repeat per
                                  // segment and merged columns stay
                                  // blank inside a segment instead
                                  // of inventing a new group per row.
                                  const groups = value.groups ?? [];
                                  const level = groups.findIndex(
                                    (g) => g.field
                                      === leaf.column.expression.ref);
                                  const mergeGroup = level >= 0
                                    && displayModeOf(groups[level])
                                      === "MERGE_ROWS"
                                    && (groups[level]
                                        .mergeColumnKeys ?? [])
                                      .includes(leaf.key);
                                  const segmentStart = level < 0
                                    || row % 2 === 0;
                                  const entered = sampleRows?.length
                                    ? sampleRows[row] : undefined;
                                  const text = !field || !entered
                                    ? ""
                                    : mergeGroup && !segmentStart
                                      ? ""
                                      : field.sensitive ? "•••"
                                      : entered[field.key] == null
                                        ? ""
                                        : typeof entered[field.key]
                                            === "number"
                                          ? new Intl.NumberFormat(
                                              value.locale,
                                              { maximumFractionDigits: 2 })
                                              .format(Number(
                                                entered[field.key]))
                                          : String(entered[field.key]);
                                  return (
                                    <span key={leaf.key}
                                      data-col-key={leaf.key}
                                      className={leaf.numeric
                                        ? "rd-cell-num"
                                        : leaf.wrap ? "rd-cell-wrap"
                                        : "rd-cell-ellipsis"}
                                      style={{
                                        width: `${ghostPct.leafPct
                                          .get(leaf.key) ?? 0}%`,
                                        textAlign: leaf.align
                                          .toLowerCase() as "left",
                                      }}>
                                      {text}
                                    </span>
                                  );
                                })}
                              </span>
                            ))}
                          </span>
                        );
                      })()}
                      {!locked && !isCollapsed && (
                        <span className="rd-band-resize" aria-hidden
                          title={t('reportDesigner.dragBandHeight')}
                          onPointerDown={(e) => {
                            e.stopPropagation();
                            dragRef.current = {
                              kind: "band", before: value,
                              startX: e.clientX, startY: e.clientY,
                              bandKey: band.key,
                              origHeight: band.height.value,
                            };
                            try { (e.currentTarget as HTMLElement).setPointerCapture(e.pointerId); } catch { /* synthetic pointer */ }
                          }}
                          onPointerMove={(e) => {
                            const drag = dragRef.current;
                            if (!drag || drag.kind !== "band"
                              || drag.bandKey !== band.key) return;
                            drag.moved = true;
                            const height = Math.max(4, Math.round(
                              (drag.origHeight ?? band.height.value)
                              + (e.clientY - drag.startY) / pxPerMm));
                            onChange(updateBand(drag.before, band.key,
                              { height: mm(height) }));
                          }}
                          onPointerUp={endDrag} />
                      )}
                    </div>
                  );
                })}
              </div>
            </div>
          </div>
        </div>
      )}
    </section>
  );

  type PropGate = {
    id: string; changed?: boolean; expression?: boolean;
    /** Composite row: every sub-property label, so search finds
     *  the row by any merged property name (panel3 compact). */
    searchText?: string;
    /** S6: surface in Basic inside an advanced section.
     *  Defaults to `changed`; set explicitly where the marker
     *  is seeded by a default value (blank-table flex/shrink,
     *  cell font equal to the table font) so a fresh column
     *  does not drag its advanced section into Basic. */
    surfaceInBasic?: boolean;
    /** R7: value is inherited/default and not overridden, so
     *  the row shows a hollow dimmed marker (distinct from the
     *  solid changed marker) instead of no marker at all. */
    inherited?: boolean;
    fieldType?: string; formatKind?: string;
    /** R6 per-property menu (Bold): expression / reset /
     *  advanced, with bound state shown as a dot. */
    menu?: {
      bound?: boolean;
      onExpression?: () => void;
      onReset?: () => void;
      /** S2: font rows reset to the inherited value, and the
       * menu says so (back-to-inherited) instead of generic reset. */
      resetLabel?: string;
    };
  };
  const propRow = (label: string, control: React.ReactNode,
    extra?: React.ReactNode, gate?: PropGate) => {
    // S1/S6: do not drop the row here — at this point the row
    // does not know its section title/tier yet (children JSX is
    // built before PropSection renders). PropRowGate decides
    // inside the section context: label, searchText and
    // section-title search matches, plus changed rows surfacing
    // in Basic.
    return (
      <PropRowGate key={label} label={label}
        searchText={gate?.searchText}
        surfaceChanged={gate?.surfaceInBasic ?? !!gate?.changed}
        searching={searching} query={propQuery}>
      <div className="rd-row"
        data-ui-gate-prop={gate?.id}
        data-ui-gate-prop-changed={gate?.changed ? "" : undefined}
        data-ui-gate-prop-inherited={
          gate?.inherited && !gate?.changed ? "" : undefined}
        data-ui-gate-prop-surface={
          (gate?.surfaceInBasic ?? gate?.changed) ? "" : undefined}
        data-ui-gate-prop-expression={gate?.expression ? "" : undefined}
        data-ui-gate-prop-field-type={gate?.fieldType}
        data-ui-gate-prop-format-kind={gate?.formatKind}>
        <span data-ui-gate-prop-label={gate ? "" : undefined}>
          {gate?.changed ? (
            <i className="rd-prop-marker" aria-hidden
              title={t('reportDesigner.propChanged')}
              data-ui-gate-prop-marker="" />
          ) : gate?.inherited ? (
            <i className="rd-prop-marker rd-prop-marker-inherited"
              aria-hidden
              title={t('reportDesigner.propInherited')}
              data-ui-gate-prop-marker-inherited="" />
          ) : null}
          {label}
        </span>
        <span className="rd-inline"
          data-ui-gate-prop-control={gate ? "" : undefined}>
          {control}{extra}
          {gate?.searchText && (
            <span className="rd-sr-only">{gate.searchText}</span>
          )}
          {gate?.menu && (
            <Dropdown trigger={["click"]} menu={{ items: [
              ...(gate.menu.onExpression ? [{
                key: "expression",
                label: t('reportDesigner.propExpression'),
                disabled: locked,
                onClick: gate.menu.onExpression,
              }] : []),
              ...(gate.menu.onReset ? [{
                key: "reset",
                label: gate.menu.resetLabel
                  ?? t('reportDesigner.propReset'),
                disabled: locked,
                onClick: gate.menu.onReset,
              }] : []),
              {
                key: "advanced",
                label: t('reportDesigner.propAdvanced'),
                onClick: () => setPropMode("advanced"),
              },
            ] }}>
              <Button type="text" size="small"
                className={`rd-prop-menu${gate.menu.bound ? " bound" : ""}`}
                aria-label={`${t('reportDesigner.propMenu')}: ${label}`}
                title={gate.menu.bound
                  ? `${t('reportDesigner.propBound')}. ${t('reportDesigner.propMenuHint')}`
                  : t('reportDesigner.propMenuHint')}
                data-prop-menu={gate.id}
                icon={<MoreOutlined aria-hidden />} />
            </Dropdown>
          )}
        </span>
      </div>
      </PropRowGate>
    );
  };

  const fxButton = (title: string, initial: Expression | null | undefined,
    apply: (expr: Expression | undefined) => void,
    allowAggregate = false) => (
    <Tooltip title={`${title} — ${t('reportDesigner.fxHint')}`}>
      <Button size="small" className="rd-fx-btn"
        aria-label={`${title} — ${t('reportDesigner.fxHint')}`}
        title={`${title} — ${t('reportDesigner.fxHint')}`}
        data-ui-gate-prop-fx=""
        disabled={locked} icon={<FunctionOutlined aria-hidden />}
        onClick={() => setExprTarget({
          title, initial, allowAggregate, apply,
        })} />
    </Tooltip>
  );

  const resetButton = (label: string, onReset: () => void,
    short = t('reportDesigner.reset')) => (
    <Button type="text" size="small" className="rd-prop-reset"
      aria-label={label} title={label} data-ui-gate-prop-reset=""
      disabled={locked} onClick={onReset}>
      {short}
    </Button>
  );

  const expressionRow = (label: string,
    expr: Expression | null | undefined,
    apply: (next: Expression | undefined) => void,
    allowAggregate = false, emptyLabel?: string,
    allowCountIf = false) => propRow(label, (
    <button type="button"
      className={`rd-expr-chip${expr ? "" : " empty"}`}
      disabled={locked}
      aria-label={`${t('reportDesigner.editExpressionFor',
        [label.toLowerCase()])}: ${expr
        ? expressionLabel(value, expr)
        : (emptyLabel ?? expressionLabel(value, expr))}`}
      title={expr ? expressionLabel(value, expr)
        : (emptyLabel ?? expressionLabel(value, expr))}
      onClick={() => setExprTarget({
        title: t('reportDesigner.editExpressionFor',
          [label.toLowerCase()]),
        initial: expr, allowAggregate, allowCountIf, apply })}>
      {expr ? expressionLabel(value, expr)
        : (emptyLabel ?? expressionLabel(value, expr))}
    </button>
  ), undefined, { id: `data.expr-${label}`, expression: !!expr,
    menu: { bound: !!expr,
      onExpression: () => setExprTarget({
        title: t('reportDesigner.editExpressionFor',
          [label.toLowerCase()]),
        initial: expr, allowAggregate, allowCountIf, apply }),
      onReset: expr ? () => apply(undefined) : undefined } });

  const groupSortEditor = (
    <PropSection id="group-sort" sub searching={searching} query={propQuery} mode={propMode}
      title={t('reportDesigner.groupAndSort')}>
      {[0, 1, 2].map((level) => propRow(t('reportDesigner.groupLevel', [level + 1]), (
        <>
        <Select size="small" allowClear showSearch optionFilterProp="label" className="rd-grow"
          aria-label={t('reportDesigner.groupLevel', [level + 1])} placeholder={t('reportDesigner.noGrouping')}
          disabled={locked}
          value={(value.groups ?? [])[level]?.field}
          options={value.dataset.fields
            .filter((f) => !(value.groups ?? [])
              .some((g, i) => g.field === f.key && i !== level))
            .filter((f) => !f.sensitive
              || (value.groups ?? [])[level]?.field === f.key)
            .map((f) => ({ value: f.key, label: fieldDisplayLabel(f) }))}
          onChange={(fieldKey) => {
            const fields = (value.groups ?? []).map((g) => g.field);
            if (fieldKey) fields[level] = fieldKey;
            else fields.splice(level, 1);
            const sort = (value.dataset.sort ?? []).find(
              (s) => !fields.includes(s.field));
            emit(setGroups(value, fields.filter(Boolean),
              sort?.field, sort?.direction ?? "ASC"));
          }} />
        {(value.groups ?? [])[level] && (
          <Segmented size="small" disabled={locked}
            aria-label={t('reportDesigner.sortDirection')}
            value={(value.dataset.sort ?? []).find(
              (s) => s.field === (value.groups ?? [])[level].field)
              ?.direction ?? "ASC"}
            onChange={(dir) => {
              const groupField = (value.groups ?? [])[level].field;
              const sort = (value.dataset.sort ?? []).find(
                (s) => !(value.groups ?? [])
                  .some((g) => g.field === s.field));
              emit(setGroups(value,
                (value.groups ?? []).map((g) => g.field),
                sort?.field, sort?.direction ?? "ASC",
                { [groupField]: dir as "ASC" | "DESC" }));
            }}
            options={[
              { value: "ASC", label: t('reportDesigner.ascending') },
              { value: "DESC", label: t('reportDesigner.descending') },
            ]} />
        )}
        </>
      ), (value.groups ?? [])[level]
        ? resetButton(t('reportDesigner.removeGroupLevel', [level + 1]), () => {
            const fields = (value.groups ?? [])
              .map((g) => g.field).filter((_, i) => i !== level);
            emit(setGroups(value, fields, undefined, "ASC"));
          }, t('reportDesigner.ungroup'))
        : undefined,
      { id: `data.group-${level + 1}`,
        changed: !!(value.groups ?? [])[level] }))}
      {propRow(t('reportDesigner.sortBy'), (
        <>
          <Select size="small" allowClear showSearch className="rd-grow rd-sort-field"
            aria-label={t('reportDesigner.sortBy')} placeholder={t('reportDesigner.originalOrder')}
            disabled={locked}
            value={(value.dataset.sort ?? []).find(
              (s) => !(value.groups ?? [])
                .some((g) => g.field === s.field))?.field}
            options={value.dataset.fields
              .filter((f) => !(value.groups ?? [])
                .some((g) => g.field === f.key))
              .map((f) => ({ value: f.key, label: fieldDisplayLabel(f) }))}
            onChange={(fieldKey) => emit(setGroups(value,
              (value.groups ?? []).map((g) => g.field), fieldKey,
              (value.dataset.sort ?? []).at(-1)?.direction ?? "ASC"))} />
          <Segmented size="small" block className="rd-sort-dir" disabled={locked}
            aria-label={t('reportDesigner.sortDirection')}
            value={(value.dataset.sort ?? []).find(
              (s) => !(value.groups ?? [])
                .some((g) => g.field === s.field))?.direction ?? "ASC"}
            onChange={(dir) => {
              const sort = (value.dataset.sort ?? []).find(
                (s) => !(value.groups ?? [])
                  .some((g) => g.field === s.field));
              emit(setGroups(value,
                (value.groups ?? []).map((g) => g.field), sort?.field,
                dir as "ASC" | "DESC"));
            }}
            options={[
              { value: "ASC", label: t('reportDesigner.ascending') },
              { value: "DESC", label: t('reportDesigner.descending') },
            ]} />
        </>
      ), (value.dataset.sort ?? []).some(
          (s) => !(value.groups ?? []).some((g) => g.field === s.field))
        ? resetButton(t('reportDesigner.clearSort'), () => emit(setGroups(value,
            (value.groups ?? []).map((g) => g.field), undefined, "ASC")),
            t('reportDesigner.clearSortShort'))
        : undefined,
      { id: "data.sort", changed: (value.dataset.sort ?? []).some(
          (s) => !(value.groups ?? []).some((g) => g.field === s.field)) })}
      {(value.groups ?? []).map((group, groupIndex) => (
        <div key={group.key} className="rd-checks"
          data-ui-gate-prop={`data.group-display-${groupIndex + 1}`}
          data-ui-gate-prop-changed={groupDisplayChanged(group,
            value.dataset.detail
              ? "NEW_PAGE_PER_GROUP" : "CONTINUOUS")
            ? "" : undefined}
          data-ui-gate-prop-surface={groupDisplayChanged(group,
            value.dataset.detail
              ? "NEW_PAGE_PER_GROUP" : "CONTINUOUS")
            ? "" : undefined}>
          <Select size="small" disabled={locked}
            aria-label={t('reportDesigner.groupDisplayMode',
              [groupIndex + 1])}
            value={displayModeOf(group)}
            options={[
              { value: "MASTER_DETAIL",
                label: t('reportDesigner.groupDisplayMasterDetail') },
              { value: "MERGE_ROWS",
                label: t('reportDesigner.groupDisplayMergeRows') },
              { value: "NESTED_SUMMARY",
                label: t('reportDesigner.groupDisplayNested') },
            ]}
            onChange={(displayMode) => emit(setGroupDisplayMode(
              value, group.key,
              displayMode as "MASTER_DETAIL" | "MERGE_ROWS"
                | "NESTED_SUMMARY"))} />
          {displayModeOf(group) === "NESTED_SUMMARY"
            && group.nested && (() => {
            const nested = group.nested;
            const tableColumns = (value.bands
              .find((b) => b.type === "DETAIL")?.elements
              .find((e) => e.type === "TABLE")?.table?.columns ?? [])
              .filter((c) => c.visible !== false && !c.dynamic
                && c.contentType !== "IMAGE");
            const patchNested = (
              patch: Partial<typeof nested>) => emit({
              ...value,
              groups: (value.groups ?? []).map((g) =>
                g.key === group.key
                  ? { ...g, nested: { ...nested, ...patch } }
                  : g),
            });
            const widthOf = (list: typeof nested.summaryColumns,
              key: string) => list.find((c) => c.key === key)
              ?.widthMm ?? 30;
            const withKeys = (
              list: typeof nested.summaryColumns,
              keys: string[]) => keys.map((key) => ({
              key, widthMm: widthOf(list, key) }));
            const widthInputs = (
              list: typeof nested.summaryColumns,
              prop: "summaryColumns" | "detailColumns") =>
              list.map((item) => {
                const column = tableColumns.find(
                  (c) => c.key === item.key);
                return (
                  <InputNumber key={`${prop}-${item.key}`}
                    size="small" disabled={locked} min={5} max={400}
                    step={0.5} value={item.widthMm}
                    aria-label={t(
                      'reportDesigner.nestedColumnWidth',
                      [column?.label ?? item.key])}
                    onChange={(widthMm) => {
                      if (typeof widthMm !== "number") return;
                      patchNested({ [prop]: list.map((c) =>
                        c.key === item.key
                          ? { ...c, widthMm } : c) });
                    }} />);
              });
            return (<>
              <Input size="small" disabled={locked}
                aria-label={t('reportDesigner.nestedSummaryLabel')}
                placeholder={t(
                  'reportDesigner.nestedSummaryLabel')}
                value={nested.summaryLabel ?? ""}
                onChange={(e) => patchNested(
                  { summaryLabel: e.target.value })} />
              <Select size="small" mode="multiple" disabled={locked}
                aria-label={t(
                  'reportDesigner.nestedSummaryColumns')}
                placeholder={t(
                  'reportDesigner.nestedSummaryColumns')}
                value={nested.summaryColumns.map((c) => c.key)}
                options={tableColumns
                  .filter((c) => c.groupFooterExpression
                    && c.footerExpression)
                  .map((c) => ({ value: c.key, label: c.label }))}
                onChange={(keys) => patchNested({
                  summaryColumns: withKeys(
                    nested.summaryColumns, keys) })} />
              <Select size="small" mode="multiple" disabled={locked}
                aria-label={t(
                  'reportDesigner.nestedDetailColumns')}
                placeholder={t(
                  'reportDesigner.nestedDetailColumns')}
                value={nested.detailColumns.map((c) => c.key)}
                options={tableColumns.map((c) => ({
                  value: c.key, label: c.label }))}
                onChange={(keys) => patchNested({
                  detailColumns: withKeys(
                    nested.detailColumns, keys) })} />
              <InputNumber size="small" disabled={locked}
                min={10} max={400} step={0.5}
                aria-label={t(
                  'reportDesigner.nestedColumnWidth',
                  [t('reportDesigner.nestedSummaryLabel')])}
                value={nested.summaryLabelWidthMm}
                onChange={(summaryLabelWidthMm) => {
                  if (typeof summaryLabelWidthMm === "number") {
                    patchNested({ summaryLabelWidthMm });
                  }
                }} />
              {widthInputs(nested.summaryColumns,
                "summaryColumns")}
              {widthInputs(nested.detailColumns,
                "detailColumns")}
              <InputNumber size="small" disabled={locked}
                min={0} max={40} step={0.5}
                aria-label={t(
                  'reportDesigner.nestedDetailIndent')}
                value={nested.detailIndentMm}
                onChange={(detailIndentMm) => {
                  if (typeof detailIndentMm === "number") {
                    patchNested({ detailIndentMm });
                  }
                }} />
              <Segmented size="small" disabled={locked}
                aria-label={t(
                  'reportDesigner.nestedGrandPosition')}
                value={nested.grandTotalPosition ?? "BOTTOM"}
                options={[
                  { value: "TOP", label: t(
                    'reportDesigner.nestedGrandTop') },
                  { value: "BOTTOM", label: t(
                    'reportDesigner.nestedGrandBottom') },
                ]}
                onChange={(grandTotalPosition) => patchNested({
                  grandTotalPosition: grandTotalPosition as
                    "TOP" | "BOTTOM" })} />
              <input type="color" className="rd-color"
                disabled={locked}
                aria-label={t(
                  'reportDesigner.nestedDetailHeaderColor')}
                value={nested.detailHeaderBackgroundColor
                  ?? "#ffffff"}
                onChange={(e) => patchNested({
                  detailHeaderBackgroundColor: e.target.value })} />
              <input type="color" className="rd-color"
                disabled={locked}
                aria-label={t(
                  'reportDesigner.nestedGroupValueColor')}
                value={nested.groupValueColor ?? "#000000"}
                onChange={(e) => patchNested({
                  groupValueColor: e.target.value })} />
            </>);
          })()}
          {displayModeOf(group) === "MERGE_ROWS" && (
            <Select size="small" mode="multiple" disabled={locked}
              aria-label={t('reportDesigner.groupMergeColumns')}
              placeholder={t(
                'reportDesigner.groupMergeColumnsPlaceholder')}
              value={group.mergeColumnKeys ?? []}
              options={(value.bands
                .find((b) => b.type === "DETAIL")?.elements
                .find((e) => e.type === "TABLE")?.table?.columns ?? [])
                .filter((c) => c.visible !== false && !c.dynamic
                  && c.expression?.kind === "FIELD"
                  && c.expression.ref === group.field
                  && !(value.groups ?? []).some((other) =>
                    other.key !== group.key
                    && displayModeOf(other) === "MERGE_ROWS"
                    && (other.mergeColumnKeys ?? [])
                      .includes(c.key))
                  && !value.dataset.fields.find(
                    (f) => f.key === c.expression.ref)?.sensitive)
                .map((c) => ({ value: c.key, label: c.label }))}
              onChange={(mergeColumnKeys) => emit({
                ...value,
                groups: (value.groups ?? []).map((g) =>
                  g.key === group.key
                    ? { ...g, mergeColumnKeys } : g),
              })} />
          )}
          <Checkbox disabled={locked} checked={group.repeatHeader ?? true}
            onChange={(e) => emit({
              ...value,
              groups: (value.groups ?? []).map((g) => g.key === group.key
                ? { ...g, repeatHeader: e.target.checked } : g),
            })}>
            {t('reportDesigner.repeatGroupHeader', [fieldLabel(value, group.field)])}
          </Checkbox>
          <Select size="small" disabled={locked}
            aria-label={t('reportDesigner.groupPageBreakPolicy')}
            value={effectiveGroupPageBreakPolicy(value, group)}
            options={[
              { value: "CONTINUOUS",
                label: t('reportDesigner.groupBreakContinuous') },
              { value: "NEW_PAGE_PER_GROUP",
                label: t('reportDesigner.groupBreakNewPage') },
              { value: "KEEP_TOGETHER",
                label: t('reportDesigner.groupBreakKeepTogether') },
            ]}
            onChange={(pageBreakPolicy) => emit({
              ...value,
              groups: (value.groups ?? []).map((g) => g.key === group.key
                ? { ...g, pageBreakPolicy,
                    startNewPage:
                      pageBreakPolicy === "NEW_PAGE_PER_GROUP" } : g),
            })} />
        </div>
      ))}
    </PropSection>
  );

  const patchTable = (patch: Partial<TableProps>) => {
    if (primary?.table) {
      patchPrimary({ table: { ...primary.table, ...patch } });
    }
  };
  const patchTableStyle = (patch: Partial<TableStyleProps>) => {
    if (primary?.table) {
      patchTable({ style: { ...primary.table.style, ...patch } });
    }
  };
  const colorField = (label: string, valueHex: string,
    onChange: (hex: string) => void, compact = false) => (
    <span className={`rd-color-field${compact
      ? " rd-color-compact" : ""}`}
      title={`${label}: ${valueHex.toUpperCase()}`}>
      <input type="color" className="rd-color" disabled={locked}
        aria-label={label} value={valueHex}
        onChange={(e) => onChange(e.target.value)} />
      {!compact && <code>{valueHex.toUpperCase()}</code>}
    </span>
  );
  const colorRow = (label: string, valueHex: string,
    onChange: (hex: string) => void, defaultHex?: string,
    searchText?: string) => propRow(label,
    colorField(label, valueHex, onChange),
    defaultHex && valueHex.toLowerCase() !== defaultHex.toLowerCase()
      ? resetButton(t('reportDesigner.resetFor', [label.toLowerCase()]),
          () => onChange(defaultHex))
      : undefined,
    { id: `appearance.${label}`, searchText,
      changed: !!defaultHex
        && valueHex.toLowerCase() !== defaultHex.toLowerCase() });

  // Panel3 property compact: composite-row mini controls. Every
  // merged sub-property keeps its own control, aria-label and
  // handler; the row carries one changed-marker and one reset
  // (in the gutter menu) covering the whole group.
  const miniSwitch = (label: string, caption: string,
    checked: boolean, onChange: (next: boolean) => void) => (
    <label className="rd-mini-switch" title={label}
      onClick={(e) => {
        // Caption is part of the touch target: a label wrapping
        // a button does not forward caption clicks to it.
        if (locked
          || (e.target as HTMLElement).closest(".ant-switch")) return;
        e.preventDefault();
        onChange(!checked);
      }}>
      <Switch size="small" disabled={locked} aria-label={label}
        checked={checked} onChange={onChange} />
      <span aria-hidden>{caption}</span>
    </label>
  );
  const miniToggle = (label: string, icon: React.ReactNode,
    active: boolean, onClick: () => void) => (
    <Button size="small" disabled={locked} aria-label={label}
      title={label} aria-pressed={active} icon={icon}
      className={`rd-mini-toggle${active ? " active" : ""}`}
      onClick={onClick} />
  );
  const BORDER_SIDE_ROWS = [
    ["top", "borderSideTop", "sideTopShort"],
    ["bottom", "borderSideBottom", "sideBottomShort"],
    ["left", "borderSideLeft", "sideLeftShort"],
    ["right", "borderSideRight", "sideRightShort"],
  ] as const;
  const CELL_EDGE_ROWS = [
    ["top", "sideTopShort"], ["right", "sideRightShort"],
    ["bottom", "sideBottomShort"], ["left", "sideLeftShort"],
  ] as const;
  const miniCaption = (caption: string,
    control: React.ReactNode) => (
    <span className="rd-mini-field">
      <span aria-hidden>{caption}</span>{control}
    </span>
  );

  // R6 Basic (Bold): font/size/align/colour + dependent format
  // live in the open Content section; Display keeps the rest.
  const basicTextRows = primary && primaryRef && (
    <>
            {(primary.type === "FIELD" || primary.type === "DATE_TIME")
              && formatOptions.length > 1
              && propRow(t('reportDesigner.format'), (
              <AutoComplete size="small" className="rd-grow" disabled={locked}
                aria-label={t('reportDesigner.valueFormat')}
                placeholder={t('reportDesigner.formatCustomHint')}
                value={primary.format ?? ""} options={formatOptions}
                filterOption={false}
                maxLength={REPORT_LIMITS.formatMaxLength}
                onChange={(format) => patchPrimary({
                  format: clampFormat(format,
                    boundField?.type
                      ?? (primary.type === "DATE_TIME"
                        ? "DATETIME" : undefined)) || undefined,
                }, `format:${primary.key}`)} />
            ), primary.format
              ? resetButton(t('reportDesigner.resetFormat'),
                  () => patchPrimary({ format: undefined }))
              : undefined,
            { id: "value-format.format", changed: !!primary.format,
              fieldType: boundField
                ? { STRING: "text", NUMBER: "number", MONEY: "currency",
                    DATE: "date", DATETIME: "datetime",
                    BOOLEAN: "boolean", IMAGE_REF: "text" }[boundField.type]
                : primary.type === "DATE_TIME" ? "datetime" : undefined,
              formatKind: !primary.format ? undefined
                : primary.format.includes("₫") ? "currency"
                : primary.format.includes("%") ? "percent"
                : primary.format.includes("#") ? "number"
                : primary.format.includes("HH") ? "datetime"
                : primary.format.includes("yyyy") ? "date" : "custom" })}
            {propRow(t('reportDesigner.fontFamily'), (
              <span className="rd-composite">
              <Select size="small" className="rd-grow" disabled={locked}
                aria-label={t('reportDesigner.fontFamily')}
                title={primaryStyle?.fontFamily
                  ?? t('reportDesigner.fontFamilyDefault')}
                value={primaryStyle?.fontFamily ?? ""}
                options={[
                  { value: "",
                    label: t('reportDesigner.fontFamilyDefault') },
                  ...REPORT_FONT_FAMILIES
                    .filter((family) => family !== "Noto Emoji")
                    .map((family) => ({
                      value: family,
                      label: family === "Arial"
                        ? t('reportDesigner.fontArialMetric')
                        : family })),
                ]}
                onChange={(fontFamily) => patchStyle({
                  fontFamily: fontFamily || undefined })} />
              <InputNumber size="small"
                className={`rd-mini-num${primaryStyle?.fontSizePt == null ? " rd-inherited" : ""}`}
                min={REPORT_LIMITS.fontSizePt.min}
                max={REPORT_LIMITS.fontSizePt.max} disabled={locked}
                aria-label={t('reportDesigner.fontSizePt')}
                title={primaryStyle?.fontSizePt == null
                  ? t('reportDesigner.inheritedDefaultPt', [11])
                  : t('reportDesigner.fontSize')}
                addonAfter="pt"
                value={primaryStyle?.fontSizePt ?? 11}
                onChange={(v) => patchStyle({
                  fontSizePt: v ?? undefined })} />
              {miniToggle(t('reportDesigner.bold'),
                <BoldOutlined aria-hidden />,
                !!primaryStyle?.bold,
                () => patchStyle({ bold: !primaryStyle?.bold }))}
              {miniToggle(t('reportDesigner.italic'),
                <ItalicOutlined aria-hidden />,
                !!primaryStyle?.italic,
                () => patchStyle({
                  italic: !primaryStyle?.italic }))}
              </span>
            ), undefined,
            { id: "text.font-family",
              searchText: `${t('reportDesigner.fontFamily')} `
                + `${t('reportDesigner.fontSize')} `
                + `${t('reportDesigner.bold')} `
                + t('reportDesigner.italic'),
              changed: !!primaryStyle?.fontFamily
                || fontSizeOverrideChanged(
                  primaryStyle?.fontSizePt, 11),
              menu: { resetLabel:
                  t('reportDesigner.propResetToInherited'),
                onReset: (primaryStyle?.fontFamily != null
                    || primaryStyle?.fontSizePt != null)
                  ? () => patchStyle({
                      fontFamily: undefined,
                      fontSizePt: undefined })
                  : undefined } })}
            {propRow(t('reportDesigner.textAlign'), (
              <span className="rd-composite">
              <Segmented size="small" block disabled={locked}
                className="rd-align-seg"
                aria-label={t('reportDesigner.textAlign')}
                value={primaryStyle?.align ?? "LEFT"}
                onChange={(align) => patchStyle({
                  align: align as
                    "LEFT" | "CENTER" | "RIGHT" | "JUSTIFY",
                })}
                options={[
                  { value: "LEFT", icon: <AlignLeftOutlined aria-hidden /> },
                  { value: "CENTER", icon: <AlignCenterOutlined aria-hidden /> },
                  { value: "RIGHT", icon: <AlignRightOutlined aria-hidden /> },
                  { value: "JUSTIFY",
                    label: t('reportDesigner.alignJustify') },
                ]} />
              {colorField(t('reportDesigner.textColor'),
                primaryStyle?.color ?? "#1f2937",
                (hex) => patchStyle({ color: hex }), true)}
              </span>
            ), undefined,
            { id: "text.align",
              searchText: `${t('reportDesigner.textAlign')} `
                + `${t('reportDesigner.alignLeft')} `
                + `${t('reportDesigner.alignCenter')} `
                + `${t('reportDesigner.alignRight')} `
                + t('reportDesigner.textColor'),
              changed: (primaryStyle?.align ?? "LEFT") !== "LEFT"
                || (primaryStyle?.color ?? "#1f2937").toLowerCase()
                  !== "#1f2937",
              menu: { onReset: ((primaryStyle?.align ?? "LEFT")
                    !== "LEFT"
                  || (primaryStyle?.color ?? "#1f2937").toLowerCase()
                    !== "#1f2937")
                ? () => patchStyle({
                    align: "LEFT", color: "#1f2937" })
                : undefined } })}
    </>
  );

  const elementBorderRow = primary && propRow(
    t('reportDesigner.outlineBorder'), (
    <span className="rd-composite">
      <Switch size="small" disabled={locked}
        aria-label={t('reportDesigner.outlineBorder')}
        title={t('reportDesigner.outlineBorder')}
        checked={primaryStyle?.border ?? false}
        onChange={(border) => patchStyle(border
          // F-minor C1: the width/colour controls display
          // 0.5pt/#94a3b8 defaults; toggling the border on
          // must persist them, or the definition carries
          // border:true with no borderWidthPt (QA C1).
          ? { border: true,
              borderColor: primaryStyle?.borderColor ?? "#94a3b8",
              borderWidthPt: primaryStyle?.borderWidthPt ?? 0.5 }
          : { border: false })} />
      {primaryStyle?.border && (<>
        {colorField(t('reportDesigner.elementBorderColor'),
          primaryStyle?.borderColor ?? "#94a3b8",
          (hex) => patchStyle({ borderColor: hex }), true)}
        <InputNumber size="small" className="rd-mini-num"
          min={0.25} max={3} step={0.25} disabled={locked}
          aria-label={t('reportDesigner.elementBorderWidth')}
          title={t('reportDesigner.elementBorderWidth')}
          value={primaryStyle?.borderWidthPt ?? 0.5}
          addonAfter="pt"
          onChange={(v) => patchStyle({
            borderWidthPt: v ?? 0.5 })} />
      </>)}
    </span>
  ), undefined,
  { id: "border-fill.border",
    searchText: `${t('reportDesigner.outlineBorder')} `
      + `${t('reportDesigner.elementBorderColor')} `
      + t('reportDesigner.elementBorderWidth'),
    changed: !!primaryStyle?.border,
    menu: { onReset: primaryStyle?.border
      ? () => patchStyle({ border: false,
          borderColor: "#94a3b8", borderWidthPt: 0.5 })
      : undefined } });

  const elementProps = primary && primaryRef && (
    <>
      <PropSection id="content" searching={searching} query={propQuery} mode={propMode}
        title={primary.type === "FIELD"
          ? t('reportDesigner.dataSource')
          : t('reportDesigner.content')}>
            {(primary.type === "TEXT" || primary.type === "SIGNATURE")
              && (
                <label className="rd-row rd-row-col">
                  <span>{t('reportDesigner.content')}</span>
                  <Input.TextArea size="small" className="rd-full"
                    maxLength={REPORT_LIMITS.textMaxLength}
                    disabled={locked} rows={2} value={primary.text ?? ""}
                    placeholder={t('reportDesigner.enterContent')} aria-label={t('reportDesigner.content')}
                    onChange={(e) => patchPrimary(
                      { text: e.target.value },
                      `text:${primary.key}`)} />
                </label>
              )}
            {primary.type === "FIELD" && (
              <div className="rd-binding-card"
                data-ui-gate-prop="data.binding"
                data-ui-gate-prop-expression={
                  primary.expression
                    && primary.expression.kind !== "FIELD" ? "" : undefined}
                data-ui-gate-prop-field-type={boundField
                  ? { STRING: "text", NUMBER: "number", MONEY: "currency",
                      DATE: "date", DATETIME: "datetime",
                      BOOLEAN: "boolean", IMAGE_REF: "text" }[boundField.type]
                  : undefined}>
                <div className="rd-binding-main">
                  <Select size="small" className="rd-grow" showSearch
                    disabled={locked} aria-label={t('reportDesigner.boundField')}
                    placeholder={t('reportDesigner.chooseField')}
                    value={boundField?.key}
                    options={allDatasetFields(value).map((fld) => ({
                      value: fld.key,
                      label: `${fieldDisplayLabel(fld)} · ${
                        FIELD_TYPE_LABEL[fld.type] ?? fld.type}`,
                    }))}
                    onChange={(key) => patchPrimary({
                      expression: { kind: "FIELD", ref: key },
                    })} />
                  {fxButton(t('reportDesigner.editDataExpression'), primary.expression,
                    (expr) => patchPrimary({ expression: expr }))}
                  {primary.expression && resetButton(t('reportDesigner.unbindData'),
                    () => patchPrimary({ expression: undefined }),
                    t('reportDesigner.unbind'))}
                </div>
                {primary.expression
                  && primary.expression.kind !== "FIELD" && (
                  <div className="rd-binding-expr"
                    title={expressionLabel(value, primary.expression)}>
                    <FunctionOutlined aria-hidden />
                    <span>{expressionLabel(value, primary.expression)}</span>
                  </div>
                )}
                <div className={`rd-binding-meta${
                  primary.expression ? "" : " warn"}`}>
                  <span>
                    {!primary.expression ? t('reportDesigner.noFieldBound')
                      : boundField?.sensitive ? t('reportDesigner.masked')
                      : primary.expression.kind !== "FIELD" ? t('reportDesigner.expression')
                      : value.dataset.sourceKey ? t('reportDesigner.realSource')
                      : sampleRows ? t('reportDesigner.sampleData') : t('reportDesigner.noSource')}
                  </span>
                  {(!boundField || boundField.sensitive) && (
                    <span>
                      {value.dataset.sourceKey ? t('reportDesigner.realSource')
                        : sampleRows ? t('reportDesigner.sampleData') : t('reportDesigner.noSource')}
                    </span>
                  )}
                </div>
              </div>
            )}
            {primary.type === "TABLE" && primary.table && (() => {
              const tStyle = tableStyleOf(primary.table);
              const patchColumn = (i: number,
                patch: Partial<TableProps["columns"][number]>) => {
                const columns = primary.table!.columns.map(
                  (c, j) => j === i ? { ...c, ...patch } : c);
                // Hiding a grouped column prunes it from
                // columnGroups in the same edit (C7-F5); showing
                // a column between group leaves expands the span
                // over it instead of hard-blocking export.
                if (patch.visible !== undefined) {
                  patchTable(repairTableReferences({
                    ...primary.table!, columns }));
                } else {
                  patchTable({ columns });
                }
              };
              const columns = primary.table.columns;
              const selectedIndex = Math.max(0, columns.findIndex(
                (c) => c.key === tableColumnKey));
              const selected = columns[selectedIndex];
              const selectedField = selected && value.dataset.fields
                .find((f) => f.key === selected.expression.ref);
              const usableMm = primary.width.value
                - (primary.table.rowNumber?.enabled
                  ? (primary.table.rowNumber.widthMm ?? 12) : 0);
              const runColumnOp = (result: TableOpResult) => {
                if (!result.ok) return;
                emit(result.def);
                if (result.columnKey) {
                  setTableColumnKey(result.columnKey ?? null);
                }
              };
              // S6: gate.changed (checked vs the row's seeded
              // default, via switchChanged at the call site)
              // surfaces the row in Basic with the same marker
              // propRow rows carry.
              const switchRow = (label: string, checked: boolean,
                onChange: (next: boolean) => void,
                opts?: string | { id?: string;
                  changed?: boolean; searchText?: string }) => {
                const gate = typeof opts === "string"
                  ? undefined : opts;
                const searchText = typeof opts === "string"
                  ? opts : opts?.searchText;
                return (
                <PropRowGate label={label} searchText={searchText}
                  surfaceChanged={gate?.changed}
                  searching={searching} query={propQuery}>
                <label className="rd-switch-line"
                  data-ui-gate-prop={gate?.id}
                  data-ui-gate-prop-changed={
                    gate?.changed ? "" : undefined}
                  data-ui-gate-prop-surface={
                    gate?.changed ? "" : undefined}>
                  <span>
                    {gate?.changed && (
                      <i className="rd-prop-marker" aria-hidden
              title={t('reportDesigner.propChanged')}
                        data-ui-gate-prop-marker="" />
                    )}
                    {label}{searchText && (
                      <span className="rd-sr-only">
                        {searchText}</span>
                    )}
                  </span>
                  <span className="rd-inline">
                    <Switch size="small" disabled={locked}
                      aria-label={label} title={label} checked={checked}
                      onChange={onChange} />
                  </span>
                </label>
                </PropRowGate>
                );
              };
              const columnGroups = primary.table.columnGroups ?? [];
              const patchGroups = (next: ColumnGroup[]) =>
                patchTable({ columnGroups: next.length ? next
                  : undefined });
              const renderColumnGroup = (group: ColumnGroup,
                depth: number): React.ReactNode => {
                const directLeaves = group.children.filter(
                  (c): c is string => typeof c === "string");
                const nested = group.children.filter(
                  (c): c is ColumnGroup => typeof c !== "string");
                return (
                <div key={group.key} className="rd-col-group-editor"
                  data-col-group-editor={group.key}
                  style={{ marginLeft: depth * 10 }}>
                  <div className="rd-inline rd-col-group-head">
                    <Input size="small" className="rd-grow"
                      disabled={locked} value={group.label}
                      aria-label={t("reportTable.groupLabel")}
                      onChange={(e) => patchGroups(updateColumnGroup(
                        columnGroups, group.key,
                        { label: e.target.value }, columns))} />
                    <Button size="small" disabled={locked}
                      aria-label={t("reportTable.groupMoveUp")}
                      icon={<ArrowUpOutlined aria-hidden />}
                      onClick={() => patchGroups(moveColumnGroup(
                        columnGroups, group.key, -1))} />
                    <Button size="small" disabled={locked}
                      aria-label={t("reportTable.groupMoveDown")}
                      icon={<ArrowDownOutlined aria-hidden />}
                      onClick={() => patchGroups(moveColumnGroup(
                        columnGroups, group.key, 1))} />
                    <Button size="small" disabled={locked}
                      aria-label={t("reportTable.groupDelete")}
                      icon={<DeleteOutlined aria-hidden />}
                      onClick={() => patchGroups(removeColumnGroup(
                        columnGroups, group.key))} />
                  </div>
                  {propRow(t("reportTable.groupAlign"), (
                    <Segmented size="small" block disabled={locked}
                      aria-label={t("reportTable.groupAlign")}
                      value={group.align ?? "CENTER"}
                      onChange={(align) => patchGroups(
                        updateColumnGroup(columnGroups, group.key,
                          { align: align as ColumnGroup["align"] },
                          columns))}
                      options={[
                        { value: "LEFT",
                          icon: <AlignLeftOutlined aria-hidden /> },
                        { value: "CENTER",
                          icon: <AlignCenterOutlined aria-hidden /> },
                        { value: "RIGHT",
                          icon: <AlignRightOutlined aria-hidden /> },
                      ]} />
                  ))}
                  {propRow(t("reportTable.headerWrapMode"), (
                    <Select size="small" className="rd-grow"
                      disabled={locked}
                      aria-label={t("reportTable.headerWrapMode")}
                      value={group.headerWrapMode ?? "WRAP"}
                      options={[
                        { value: "WRAP",
                          label: t("reportTable.wrapWrap") },
                        { value: "CLIP",
                          label: t("reportTable.wrapClip") },
                        { value: "ELLIPSIS",
                          label: t("reportTable.wrapEllipsis") },
                        { value: "SCALE_FONT",
                          label: t("reportTable.wrapScale") },
                      ]}
                      onChange={(headerWrapMode: TableWrapMode) =>
                        patchGroups(updateColumnGroup(
                          columnGroups, group.key,
                          { headerWrapMode }, columns))} />
                  ))}
                  <div className="rd-col-group-children"
                    role="group"
                    aria-label={t("reportTable.groupChildren")}>
                    {columns.filter((c) => c.visible !== false)
                      .map((column) => {
                        const checked = directLeaves
                          .includes(column.key);
                        return (
                        <Checkbox key={column.key} disabled={locked
                            || (checked && directLeaves.length <= 1
                              && nested.length === 0)}
                          checked={checked}
                          onChange={(e) => patchGroups(
                            updateColumnGroup(columnGroups,
                              group.key, { children: e.target.checked
                                ? [...directLeaves, column.key]
                                : directLeaves.filter(
                                    (k) => k !== column.key) },
                              columns))}>
                          {column.label}
                        </Checkbox>
                        );
                      })}
                  </div>
                  {depth < 2 && directLeaves.length >= 2 && (
                    <Button size="small" disabled={locked}
                      icon={<PlusOutlined aria-hidden />}
                      onClick={() => {
                        const seed = directLeaves.slice(0, 2);
                        const subKey = uniqueKeyFrom(new Set([
                          ...columns.map((c) => c.key),
                          ...columnGroups.map((g) => g.key),
                          group.key,
                          ...nested.map((n) => n.key),
                        ]), `${group.key}Sub${nested.length + 1}`);
                        patchGroups(updateColumnGroup(
                          columnGroups, group.key, {
                            children: [
                              ...directLeaves.slice(2),
                              ...nested,
                              { key: subKey,
                                label: t(
                                  "reportTable.groupDefaultLabel"),
                                children: seed },
                            ],
                          }, columns));
                      }}>
                      {t("reportTable.groupAddSub")}
                    </Button>
                  )}
                  {nested.map((child) =>
                    renderColumnGroup(child, depth + 1))}
                </div>
                );
              };
              return (
              <>
                {/* Minor vòng6: column chips were hidden inside
                    the closed Cột section, so the level switch
                    read as missing. The chip strip stays visible
                    above the accordion; picking a chip opens the
                    column level. */}
                {(!searching || propSearchMatches(
                  `${t("reportTable.levelColumn")} `
                  + columns.map((c) => c.label).join(" "),
                  propQuery)) && (
                <div className="rd-column-picker rd-column-picker-strip"
                  role="listbox" aria-label={t("reportTable.columns")}>
                  {columns.map((col, i) => (
                    <button key={col.key} type="button" role="option"
                      aria-label={`${i + 1}. ${col.label}`}
                      aria-selected={i === selectedIndex}
                      disabled={locked}
                      className={`rd-column-chip${i === selectedIndex ? " active" : ""}${col.visible === false ? " hidden-col" : ""}`}
                      title={`${col.label} · ${Math.round(
                        col.preferredWidth?.value
                        ?? col.width.value)} mm`}
                      onClick={() => {
                        setTableColumnKey(col.key);
                        setTableLevel("column");
                      }}>
                      <span className="rd-column-index">{i + 1}</span>
                      <span className="rd-column-chip-label">
                        {col.label}
                      </span>
                    </button>
                  ))}
                </div>
                )}
                <PropSection id="table-level-table" sub
                  searching={searching} query={propQuery} mode={propMode}
                  open={tableLevel === "table"}
                  onOpenChange={(open) => {
                    if (open) setTableLevel("table");
                  }}
                  title={t("reportTable.levelTable")}>
                <div className="rd-inline rd-prop-actions">
                  <Button size="small" disabled={locked}
                    icon={<TableOutlined aria-hidden />}
                    onClick={() => setWizardOpen(true)}>
                    {t("reportTable.columnsAndGroups")}
                  </Button>
                  <Button size="small" disabled={locked}
                    icon={<CalculatorOutlined aria-hidden />}
                    onClick={() => setTotalOpen(true)}>
                    {t("reportTable.addTotal")}
                  </Button>
                  {/* R8 BLIND-12: computed-column action lives at
                      table level, visible without opening the
                      collapsed column section. */}
                  <Button size="small" disabled={locked}
                    icon={<CalculatorOutlined aria-hidden />}
                    onClick={() => {
                      const result = addComputedTableColumn(
                        value, primaryRef!.bandKey, primary.key,
                        selected?.key);
                      if (!result.ok) {
                        setDesignerNotice({ text: t(
                          'reportDesigner.computedColumnRefused') });
                        return;
                      }
                      // Escape/cancel must not leave the column
                      // behind: only emit on modal OK below.
                      const created = result.def.bands
                        .find((b) => b.key === primaryRef!.bandKey)
                        ?.elements.find(
                          (e) => e.key === primary.key)
                        ?.table?.columns.find(
                          (c) => c.key === result.columnKey);
                      if (created) {
                        setExprTarget({
                          title: t(
                            'reportDesigner.computedColumnTitle'),
                          initial: created.expression,
                          apply: (expr) => {
                            if (!expr) return;
                            setTableColumnKey(result.columnKey ?? null);
                            emit(updateElement(result.def,
                              primaryRef!.bandKey, primary.key, {
                                table: {
                                  ...primary.table!,
                                  columns: (result.def.bands
                                    .find((b) => b.key
                                      === primaryRef!.bandKey)
                                    ?.elements.find((e) => e.key
                                      === primary.key)
                                    ?.table?.columns ?? [])
                                    .map((c) => c.key
                                        === result.columnKey
                                      ? { ...c, expression: expr,
                                          footerExpression: {
                                            kind: "FUNCTION" as const,
                                            function: "SUM",
                                            args: [expr] } }
                                      : c),
                                },
                              }));
                          },
                        });
                      }
                    }}>
                    {t('reportDesigner.addComputedColumn')}
                  </Button>
                </div>
                {issues.filter((i) => i.elementKey === primary.key
                  && i.code === "CONTENT_UNDERFUNDED").map((i, n) => (
                  <div key={n} className="rd-prop-warning" role="status">
                    <WarningOutlined aria-hidden /> {i.message}
                  </div>
                ))}
                <PropSection id="table-style" sub searching={searching} query={propQuery} mode={propMode}
                  title={t("reportTable.style")}>
                  {primary.table.style
                    && Object.keys(primary.table.style).length > 0 && (
                    <span data-ui-gate-prop-section-reset="">
                      {resetButton(t("reportTable.resetStyle"),
                        () => patchTable({ style: undefined }),
                        t("reportTable.resetAll"))}
                    </span>
                  )}
                <div className="rd-style-gallery" role="radiogroup"
                  aria-label={t('reportDesigner.styleGallery')}>
                  {TABLE_STYLE_GALLERY.map((item) => (
                    <button key={item.key} type="button" role="radio"
                      aria-checked={tStyle.headerBackgroundColor
                        === item.style.headerBackgroundColor
                        && tStyle.borderPreset === item.style.borderPreset
                        && tStyle.zebra === item.style.zebra}
                      disabled={locked}
                      className="rd-style-gallery-item"
                      onClick={() => primaryRef && emit(
                        applyTableStyleGallery(
                          value, primaryRef, item.key))}>
                      <span className="rd-style-swatch" aria-hidden
                        style={{
                          background: item.style.headerBackgroundColor,
                          color: item.style.headerColor,
                        }}>Aa</span>
                      <span>{item.key === "classic"
                          ? t('reportDesigner.styleGalleryClassic')
                          : item.key === "minimal"
                            ? t('reportDesigner.styleGalleryMinimal')
                            : item.key === "zebra"
                              ? t('reportDesigner.styleGalleryZebra')
                              : t('reportDesigner.styleGalleryContrast')}</span>
                    </button>
                  ))}
                </div>
                <div className="rd-border-presets" role="radiogroup"
                  aria-label={t("reportTable.borderPreset")}>
                  {([
                    ["GRID", t("reportTable.borderGrid")],
                    ["HORIZONTAL", t("reportTable.borderHorizontal")],
                    ["OUTER", t("reportTable.borderOuter")],
                    ["NONE", t("reportTable.borderNone")],
                  ] as [TableBorderPreset, string][]).map(([preset, label]) => (
                    <button key={preset} type="button" role="radio"
                      aria-checked={tStyle.borderPreset === preset}
                      disabled={locked}
                      className={`rd-border-preset${tStyle.borderPreset === preset ? " active" : ""}`}
                      onClick={() => patchTableStyle({ borderPreset: preset })}>
                      <span className={`rd-mini-table ${preset.toLowerCase()}`}
                        aria-hidden>
                        <i /><i /><i /><i /><i /><i />
                      </span>
                      {label}
                    </button>
                  ))}
                </div>
                <details className="rd-advanced">
                  <summary>{t("reportTable.borderDetail")}</summary>
                  {propRow(t("reportTable.borderStyle"), (
                    <span className="rd-composite">
                    <Select size="small" className="rd-grow"
                      disabled={locked}
                      title={t("reportTable.borderStyle")}
                      aria-label={t("reportTable.borderStyle")}
                      value={tStyle.borderStyle}
                      options={[
                        { value: "SOLID",
                          label: t("reportTable.borderSolid") },
                        { value: "DASHED",
                          label: t("reportTable.borderDashed") },
                        { value: "DOTTED",
                          label: t("reportTable.borderDotted") },
                        { value: "DOUBLE",
                          label: t("reportTable.borderDouble") },
                      ]}
                      onChange={(borderStyle) =>
                        patchTableStyle({ borderStyle })} />
                    <InputNumber size="small" className="rd-mini-num"
                      min={0.25} max={3} step={0.25}
                      disabled={locked}
                      aria-label={t("reportTable.borderWidth")}
                      title={t("reportTable.borderWidth")}
                      value={tStyle.borderWidthPt} addonAfter="pt"
                      onChange={(v) => patchTableStyle({
                        borderWidthPt: v ?? 0.5 })} />
                    {colorField(t("reportTable.borderColor"),
                      tStyle.borderColor,
                      (hex) => patchTableStyle({ borderColor: hex }),
                      true)}
                    </span>
                  ), undefined,
                  { id: "table.border-style",
                    searchText: `${t("reportTable.borderStyle")} `
                      + `${t("reportTable.borderWidth")} `
                      + t("reportTable.borderColor"),
                    changed: tStyle.borderStyle !== "SOLID"
                      || tStyle.borderWidthPt !== 0.5
                      || tStyle.borderColor.toLowerCase()
                        !== "#94a3b8",
                    menu: { onReset: (tStyle.borderStyle !== "SOLID"
                        || tStyle.borderWidthPt !== 0.5
                        || tStyle.borderColor.toLowerCase()
                          !== "#94a3b8")
                      ? () => patchTableStyle({
                          borderStyle: "SOLID",
                          borderWidthPt: 0.5,
                          borderColor: "#94a3b8" })
                      : undefined } })}
                  {propRow(t('reportDesigner.borderSidesGroup'), (
                    <span className="rd-composite">
                    {BORDER_SIDE_ROWS.map(([side, key, short]) =>
                      miniSwitch(t(`reportDesigner.${key}` as never),
                        t(`reportDesigner.${short}` as never),
                        tStyle.borderSides?.[side]
                          ?? tStyle.borderPreset !== "NONE",
                        (on) => patchTableStyle({
                          borderSides: {
                            ...tStyle.borderSides,
                            [side]: on } })))}
                    </span>
                  ), undefined,
                  { id: "table.border-sides",
                    searchText: ["borderSideTop", "borderSideBottom",
                      "borderSideLeft", "borderSideRight"]
                      .map((k) => t(`reportDesigner.${k}` as never))
                      .join(" "),
                    changed: !!tStyle.borderSides
                      && Object.values(tStyle.borderSides)
                        .some((v) => v === false),
                    menu: { onReset: tStyle.borderSides
                      ? () => patchTableStyle({
                          borderSides: undefined })
                      : undefined } })}
                </details>
                {switchRow(t("reportTable.zebra"), tStyle.zebra,
                  (zebra) => patchTableStyle({ zebra }),
                  { id: "table.zebra",
                    changed: switchChanged(tStyle.zebra, false) })}
                {tStyle.zebra && (<>
                  {colorRow(t("reportTable.oddRow"), tStyle.oddRowColor,
                    (hex) => patchTableStyle({ oddRowColor: hex }),
                    "#ffffff")}
                  {colorRow(t("reportTable.evenRow"), tStyle.evenRowColor,
                    (hex) => patchTableStyle({ evenRowColor: hex }),
                    "#f6f9fb")}
                </>)}
                {/* No mm addon on the captioned padding fields: caption+input+addon x2 starved the horizontal input to 0px in the 159px control column; unit lives in the row label. */}
                {propRow(t('reportDesigner.cellPaddingGroup'), (
                  <span className="rd-composite">
                  {miniCaption(
                    t('reportDesigner.paddingHorizontalShort'), (
                    <InputNumber size="small" className="rd-mini-num"
                      min={0} max={4.2} step={0.1} disabled={locked}
                      aria-label={t("reportTable.cellPadding")}
                      title={t("reportTable.cellPadding")}
                      value={paddingPtToMm(tStyle.cellPaddingPt)}
                      onChange={(v) => patchTableStyle({
                        cellPaddingPt: paddingMmToPt(v ?? 1.4) })} />
                  ))}
                  {miniCaption(
                    t('reportDesigner.paddingVerticalShort'), (
                    <InputNumber size="small" className="rd-mini-num"
                      min={0} max={2.8} step={0.1} disabled={locked}
                      aria-label={t("reportTable.cellPaddingVertical")}
                      title={t("reportTable.cellPaddingVertical")}
                      value={paddingPtToMm(
                        tStyle.cellPaddingVerticalPt)}
                      onChange={(v) => patchTableStyle({
                        cellPaddingVerticalPt:
                          paddingMmToPt(v ?? 0.7) })} />
                  ))}
                  </span>
                ), undefined,
                { id: "table.cell-padding",
                  searchText: `${t("reportTable.cellPadding")} `
                    + t("reportTable.cellPaddingVertical"),
                  changed: tStyle.cellPaddingPt !== 4
                    || tStyle.cellPaddingVerticalPt !== 2,
                  menu: { onReset: (tStyle.cellPaddingPt !== 4
                      || tStyle.cellPaddingVerticalPt !== 2)
                    ? () => patchTableStyle({
                        cellPaddingPt: 4,
                        cellPaddingVerticalPt: 2 })
                    : undefined } })}
                {propRow(t('reportDesigner.fontFamily'), (
                  <Select size="small"
                    className={`rd-grow${primary.table.style?.fontFamily == null ? " rd-inherited" : ""}`}
                    disabled={locked}
                    aria-label={t('reportDesigner.fontFamily')}
                    title={primary.table.style?.fontFamily
                      ?? t('reportDesigner.fontFamilyDefault')}
                    value={primary.table.style?.fontFamily ?? ""}
                    options={[
                      { value: "",
                        label: t(
                          'reportDesigner.fontFamilyDefault') },
                      ...REPORT_FONT_FAMILIES
                        .filter((family) => family !== "Noto Emoji")
                        .map((family) => ({
                          value: family,
                          label: family === "Arial"
                            ? t('reportDesigner.fontArialMetric')
                            : family,
                          style: {
                            fontFamily: reportFontCss(family) },
                        })),
                    ]}
                    onChange={(fontFamily) => patchTableStyle({
                      fontFamily: fontFamily || undefined })} />
                ), undefined,
                { id: "table.font-family",
                  changed: primary.table.style?.fontFamily != null
                    && primary.table.style.fontFamily
                      !== "Report Sans",
                  menu: { resetLabel:
                      t('reportDesigner.propResetToInherited'),
                    bound: primary.table.style?.fontFamily != null,
                    onReset:
                      primary.table.style?.fontFamily != null
                        ? () => patchTableStyle({
                            fontFamily: undefined })
                        : undefined } })}
                </PropSection>
                <PropSection id="table-structure" sub
                  searching={searching} query={propQuery} mode={propMode}
                  title={t("reportTable.structure")}>
                <TableSemanticsPanel value={value}
                  bandKey={primaryBand!.key} element={primary}
                  locked={locked} emit={emit} propQuery={propQuery} />
                {propRow(t("reportTable.overflow"), (
                  <Select size="small" className="rd-grow" disabled={locked}
                    aria-label={t("reportTable.overflow")}
                    value={primary.table.overflowPolicy ?? "DESIGN_ERROR"}
                    options={OVERFLOW_POLICIES.map((policy) => ({
                      value: policy.value,
                      label: t(({
                        DESIGN_ERROR: "reportTable.overflowDesignError",
                        SHRINK_PROPORTIONAL: "reportTable.overflowShrink",
                        HEADER_WRAP: "reportTable.overflowHeaderWrap",
                        LANDSCAPE: "reportTable.overflowLandscape",
                        SPLIT_HORIZONTAL: "reportTable.overflowSplit",
                      } as const)[policy.value]),
                    }))}
                    onChange={(overflowPolicy) =>
                      patchTable({ overflowPolicy })} />
                ))}
                {propRow(t("reportTable.widthMode"), (
                  <Select size="small" className="rd-grow" disabled={locked}
                    aria-label={t("reportTable.widthMode")}
                    value={primary.table.widthMode ?? "CONTENT"}
                    options={[
                      { value: "CONTENT",
                        label: t("reportTable.widthModeContent") },
                      { value: "AUTHORED",
                        label: t("reportTable.widthModeAuthored") },
                    ]}
                    onChange={(widthMode) =>
                      patchTable({ widthMode })} />
                ))}
                {propRow(t("reportTable.engine"), (
                  <Select size="small" className="rd-grow" disabled={locked}
                    aria-label={t("reportTable.engine")}
                    value={primary.table.engine ?? "NATIVE"}
                    options={[
                      { value: "NATIVE",
                        label: t("reportTable.engineNative") },
                      { value: "FLATTEN",
                        label: t("reportTable.engineFlatten") },
                      // S12: DYNAMICJASPER deprecated — never
                      // offered for a new table; a legacy table
                      // already on it keeps the option visible
                      // (render-only) so its state is not hidden
                      // or silently rewritten.
                      ...(primary.table.engine === "DYNAMICJASPER"
                        ? [{ value: "DYNAMICJASPER",
                            label: t("reportTable.engineDynamic") }]
                        : []),
                    ]}
                    onChange={(engine) =>
                      patchTable({ engine })} />
                ))}
                </PropSection>
                <PropSection id="table-interactive" sub
                  searching={searching} query={propQuery} mode={propMode}
                  title={t("reportTable.interactive")}>
                {switchRow(t("reportTable.interactiveFilter"),
                  primary.table.interactive?.filter !== false,
                  (filter) => patchTable({ interactive: {
                    ...primary.table!.interactive, filter } }),
                  { id: "table.interactive-filter",
                    changed: switchChanged(primary.table.interactive?.filter !== false, true) })}
                {switchRow(t("reportTable.interactiveToggle"),
                  primary.table.interactive?.toggleGroups !== false,
                  (toggleGroups) => patchTable({ interactive: {
                    ...primary.table!.interactive,
                    toggleGroups } }),
                  { id: "table.interactive-toggle",
                    changed: switchChanged(
                      primary.table.interactive?.toggleGroups
                        !== false, true) })}
                {switchRow(t("reportTable.interactiveSortable"),
                  primary.table.interactive?.sortable !== false,
                  (sortable) => patchTable({ interactive: {
                    ...primary.table!.interactive, sortable } }),
                  { id: "table.interactive-sortable",
                    changed: switchChanged(
                      primary.table.interactive?.sortable
                        !== false, true) })}
                {switchRow(t("reportTable.interactiveFreezeHeader"),
                  primary.table.interactive?.freezeHeader !== false,
                  (freezeHeader) => patchTable({ interactive: {
                    ...primary.table!.interactive,
                    freezeHeader } }),
                  { id: "table.interactive-freeze-header",
                    searchText:
                      SEARCH_KEYWORDS.freeze,
                    changed: switchChanged(
                      primary.table.interactive?.freezeHeader
                        !== false, true) })}
                {propRow(t("reportTable.interactiveFreezeColumns"), (
                  <InputNumber size="small" className="rd-grow"
                    min={0} max={5} step={1} disabled={locked}
                    aria-label={t(
                      "reportTable.interactiveFreezeColumns")}
                    value={primary.table.interactive
                      ?.freezeColumns ?? 0}
                    onChange={(v) => patchTable({ interactive: {
                      ...primary.table!.interactive,
                      freezeColumns: v ?? 0 } })} />
                ))}
                {propRow(t("reportTable.interactiveSortField"), (
                  <Select size="small" className="rd-grow"
                    disabled={locked}
                    aria-label={t(
                      "reportTable.interactiveSortField")}
                    value={primary.table.interactive?.sort?.[0]
                      ?.field ?? ""}
                    options={[
                      { value: "",
                        label: t("reportTable.interactiveSortNone") },
                      ...primary.table.columns
                        .filter((column) =>
                          column.expression.kind === "FIELD"
                          && column.expression.ref)
                        .map((column) => ({
                          value: column.expression.ref!,
                          label: column.label,
                        })),
                    ]}
                    onChange={(field) => patchTable({
                      interactive: {
                        ...primary.table!.interactive,
                        sort: field ? [{
                          field,
                          direction: primary.table!.interactive
                            ?.sort?.[0]?.direction ?? "ASC",
                        }] : undefined,
                      } })} />
                ))}
                {primary.table.interactive?.sort?.[0] && propRow(
                  t("reportTable.interactiveSortDirection"), (
                  <Select size="small" className="rd-grow"
                    disabled={locked}
                    aria-label={t(
                      "reportTable.interactiveSortDirection")}
                    value={primary.table.interactive.sort[0]
                      .direction}
                    options={[
                      { value: "ASC",
                        label: t("reportTable.sortAsc") },
                      { value: "DESC",
                        label: t("reportTable.sortDesc") },
                    ]}
                    onChange={(direction) => patchTable({
                      interactive: {
                        ...primary.table!.interactive,
                        sort: [{
                          field: primary.table!.interactive!
                            .sort![0].field,
                          direction,
                        }],
                      } })} />
                ))}
                </PropSection>
                <PropSection id="table-rows" sub searching={searching} query={propQuery} mode={propMode}
                  title={t("reportTable.row")}>
                {propRow(t("reportTable.rowMinHeight"), (
                  <InputNumber size="small" className="rd-grow"
                    min={REPORT_LIMITS.tableRowMinHeightMm.min}
                    max={REPORT_LIMITS.tableRowMinHeightMm.max}
                    step={1} disabled={locked}
                    aria-label={t("reportTable.rowMinHeight")}
                    value={primary.table.rows?.detail?.minHeightMm}
                    placeholder={t("reportTable.auto")} addonAfter="mm"
                    onChange={(v) => patchTable({ rows: {
                      ...primary.table!.rows,
                      detail: { ...primary.table!.rows?.detail,
                        minHeightMm: v ?? undefined },
                    } })} />
                ))}
                {propRow(t("reportTable.rowSplit"), (
                  <Select size="small" className="rd-grow"
                    disabled={locked}
                    aria-label={t("reportTable.rowSplit")}
                    value={primary.table.rows?.detail?.splitPolicy
                      ?? "PREVENT"}
                    options={[
                      { value: "PREVENT",
                        label: t("reportTable.rowSplitPrevent") },
                    ]}
                    onChange={(splitPolicy) => patchTable({ rows: {
                      ...primary.table!.rows,
                      detail: { ...primary.table!.rows?.detail,
                        splitPolicy },
                    } })} />
                ))}
                {propRow(t("reportTable.orphanRows"), (
                  <InputNumber size="small" className="rd-grow"
                    min={0} max={10} step={1} disabled={locked}
                    aria-label={t("reportTable.orphanRows")}
                    value={primary.table.rows?.detail
                      ?.minRowsAtPageStart ?? 1}
                    onChange={(v) => patchTable({ rows: {
                      ...primary.table!.rows,
                      detail: { ...primary.table!.rows?.detail,
                        minRowsAtPageStart: v ?? 1 },
                    } })} />
                ))}
                {propRow(t("reportTable.widowRows"), (
                  <InputNumber size="small" className="rd-grow"
                    min={0} max={10} step={1} disabled={locked}
                    aria-label={t("reportTable.widowRows")}
                    value={primary.table.rows?.detail
                      ?.minRowsAtPageEnd ?? 1}
                    onChange={(v) => patchTable({ rows: {
                      ...primary.table!.rows,
                      detail: { ...primary.table!.rows?.detail,
                        minRowsAtPageEnd: v ?? 1 },
                    } })} />
                ))}
                {switchRow(t("reportTable.rowNumber"),
                  primary.table.rowNumber?.enabled ?? false,
                  (enabled) => patchTable({ rowNumber: {
                    scope: "REPORT", label: "STT", widthMm: 12,
                    ...primary.table!.rowNumber, enabled,
                  } }),
                  { id: "table.row-number",
                    changed: switchChanged(primary.table.rowNumber?.enabled ?? false, false) })}
                {primary.table.rowNumber?.enabled && (<>
                  {propRow(t("reportTable.rowNumberScope"), (
                    <Segmented size="small" block disabled={locked}
                      aria-label={t('reportDesigner.rowNumberScope')}
                      value={primary.table.rowNumber.scope ?? "REPORT"}
                      onChange={(scope) => patchTable({ rowNumber: {
                        ...primary.table!.rowNumber!, enabled: true,
                        scope: scope as "REPORT" | "GROUP",
                      } })}
                      options={[
                        { value: "REPORT",
                          label: t("reportTable.scopeReport") },
                        { value: "GROUP",
                          label: t("reportTable.scopeGroup") },
                      ]} />
                  ))}
                  {propRow(t("reportTable.rowNumberLabel"), (
                    <Input size="small" className="rd-grow" disabled={locked}
                      aria-label={t("reportTable.rowNumberLabel")}
                      maxLength={REPORT_LIMITS.tableRowNumberLabelMaxLength}
                      value={primary.table.rowNumber.label ?? "STT"}
                      onChange={(e) => patchTable({ rowNumber: {
                        ...primary.table!.rowNumber!, enabled: true,
                        label: e.target.value,
                      } })} />
                  ))}
                  {propRow(t("reportTable.rowNumberWidth"), (
                    <InputNumber size="small" className="rd-grow"
                      min={4} max={50} step={1} disabled={locked}
                      aria-label={t("reportTable.rowNumberWidth")}
                      value={primary.table.rowNumber.widthMm ?? 12}
                      addonAfter="mm"
                      onChange={(v) => patchTable({ rowNumber: {
                        ...primary.table!.rowNumber!, enabled: true,
                        widthMm: v ?? 12,
                      } })} />
                  ))}
                </>) }
                </PropSection>
                {groupSortEditor}
                </PropSection>
                {selected && (
                <PropSection id="table-level-column" sub
                  searching={searching} query={propQuery} mode={propMode}
                  open={tableLevel === "column"}
                  onOpenChange={(open) => {
                    if (open) {
                      setTableLevel("column");
                      // R9: make the level switch visible —
                      // bring the column picker into view.
                      requestAnimationFrame(() => document
                        .querySelector('[data-ui-gate-prop-section="table-level-column"]')
                        ?.scrollIntoView({ block: "start" }));
                    }
                  }}
                  title={`${t("reportTable.levelColumn")} (${columns.length})`}>
                <div className="rd-column-head">
                  <Input size="small" value={selected.label}
                    disabled={locked}
                    aria-label={t("reportTable.columnLabel")}
                    title={fieldLabel(value, selected.expression.ref)}
                    onChange={(e) => patchColumn(selectedIndex,
                      { label: e.target.value })} />
                  {fxButton(t("reportTable.columnExpression"),
                    selected.expression,
                    (expr) => expr && patchColumn(selectedIndex,
                      withColumnExpression(selected, expr)))}
                </div>
                <div className="rd-column-meta">
                  <span title={fieldLabel(value,
                    selected.expression.ref)}>
                    {fieldLabel(value, selected.expression.ref)
                      || t("reportTable.expression")}
                  </span>
                </div>
                {propRow(t("reportTable.align"), (
                  <Select size="small" className="rd-grow"
                    disabled={locked}
                    aria-label={t("reportTable.align")}
                    value={effectiveAlign(selected, selectedField)}
                    options={[
                      { value: "LEFT",
                        label: t('reportDesigner.alignLeft') },
                      { value: "CENTER",
                        label: t('reportDesigner.alignCenter') },
                      { value: "RIGHT",
                        label: t('reportDesigner.alignRight') },
                      { value: "JUSTIFY",
                        label: t('reportDesigner.alignJustify') },
                    ]}
                    onChange={(align) => patchColumn(selectedIndex, {
                      align: align as
                        "LEFT" | "CENTER" | "RIGHT" | "JUSTIFY",
                    })} />
                ), undefined, { id: "column.align",
                  searchText: SEARCH_KEYWORDS.columnAlign })}
                {propRow(t("reportTable.format"), (
                  <AutoComplete size="small" className="rd-grow"
                    disabled={locked}
                    aria-label={t("reportTable.format")}
                    placeholder={t('reportDesigner.formatCustomHint')}
                    filterOption={false}
                    value={selected.format ?? ""}
                    options={FORMAT_PRESETS.filter((option) => {
                      if (!option.value) return true;
                      const field = allDatasetFields(value).find(
                        (f) => f.key === selected.key);
                      const type = field?.type;
                      if (type === "NUMBER" || type === "MONEY") {
                        return option.value.includes("#")
                          || option.value.includes("%");
                      }
                      if (type === "DATE") {
                        return option.value === "dd/MM/yyyy";
                      }
                      if (type === "DATETIME") {
                        return option.value.startsWith("dd/MM/yyyy");
                      }
                      return !field;
                    })}
                    onChange={(format) => patchColumn(selectedIndex, {
                      format: format || undefined })} />
                ))}
                {propRow(t("reportTable.cellContent"), (
                  <Select size="small" className="rd-grow"
                    disabled={locked}
                    aria-label={t("reportTable.cellContent")}
                    value={selected.contentType ?? "TEXT"}
                    options={[
                      { value: "TEXT",
                        label: t("reportTable.cellText") },
                      { value: "IMAGE",
                        label: t("reportTable.cellImage") },
                    ]}
                    onChange={(contentType) => patchColumn(
                      selectedIndex, contentType === "IMAGE"
                        ? { contentType,
                            format: undefined,
                            footerExpression: undefined,
                            groupFooterExpression: undefined }
                        : { contentType: undefined })} />
                ))}
                {propRow(t("reportTable.width"), (
                  <span className="rd-composite">
                  <InputNumber size="small" className="rd-mini-num"
                    changeOnBlur
                    min={5} max={Math.max(5, usableMm)} step={1}
                    disabled={locked || selected.fixed}
                    value={selected.preferredWidth?.value
                      ?? selected.width.value}
                    aria-label={t("reportTable.width")}
                    addonAfter="mm"
                    onChange={(v) => v && patchTable({
                      // Team F width: a typed width is authored
                      // geometry; CONTENT solver must not silently
                      // redistribute it (paired C3 width drift).
                      widthMode: "AUTHORED",
                      columns: setColumnWidth(columns, selectedIndex,
                        v, usableMm, value.dataset.fields),
                    })} />
                  {miniSwitch(t("reportTable.fixed"),
                    t('reportDesigner.fixedShort'),
                    selected.fixed ?? false,
                    (fixed) => patchColumn(selectedIndex, { fixed }))}
                  {miniSwitch(t("reportTable.allowShrink"),
                    t('reportDesigner.allowShrinkShort'),
                    selected.allowShrink !== false,
                    (allowShrink) => patchColumn(selectedIndex,
                      { allowShrink }))}
                  </span>
                ), undefined,
                { id: "column.width",
                  searchText: `${t("reportTable.width")} `
                    + `${t("reportTable.fixed")} `
                    + t("reportTable.allowShrink"),
                  changed: !!selected.fixed
                    || selected.allowShrink === false,
                  menu: { onReset: (!!selected.fixed
                      || selected.allowShrink === false)
                    ? () => patchColumn(selectedIndex, {
                        fixed: false, allowShrink: true })
                    : undefined } })}
                <PropSection id="table-column-advanced" sub
                  searching={searching} query={propQuery} mode={propMode}
                  title={t('reportDesigner.columnDetail')}>
                <div className="rd-column-actions" role="toolbar"
                  aria-label={t("reportTable.columnActions")}>
                  {([
                    ["addColumnBefore", <InsertRowLeftOutlined aria-hidden />,
                      () => runColumnOp(addTableColumn(value,
                        primaryRef!.bandKey, primary.key, "before",
                        selected.key)), false],
                    ["addColumnAfter", <InsertRowRightOutlined aria-hidden />,
                      () => runColumnOp(addTableColumn(value,
                        primaryRef!.bandKey, primary.key, "after",
                        selected.key)), false],
                    ["moveColumnLeft", <LeftOutlined aria-hidden />,
                      () => runColumnOp(moveTableColumn(value,
                        primaryRef!.bandKey, primary.key, selected.key,
                        -1)), selectedIndex === 0],
                    ["moveColumnRight", <RightOutlined aria-hidden />,
                      () => runColumnOp(moveTableColumn(value,
                        primaryRef!.bandKey, primary.key, selected.key,
                        1)), selectedIndex === columns.length - 1],
                  ] as const).map(([key, icon, onClick, disabled]) => (
                    <Tooltip key={key}
                      title={t(`reportTable.${key}`)}>
                      <Button size="small" type="text" icon={icon}
                        disabled={locked || disabled}
                        aria-label={t(`reportTable.${key}`)}
                        onClick={onClick} />
                    </Tooltip>
                  ))}
                  <Tooltip title={columns.length <= 1
                    ? t("reportTable.deleteLastColumn")
                    : t("reportTable.deleteColumn")}>
                    <Button size="small" type="text" danger
                      icon={<DeleteColumnOutlined aria-hidden />}
                      disabled={locked || columns.length <= 1}
                      aria-label={t("reportTable.deleteColumn")}
                      onClick={() => runColumnOp(deleteTableColumn(
                        value, primaryRef!.bandKey, primary.key,
                        selected.key))} />
                  </Tooltip>
                </div>
                {propRow(t("reportTable.columnSizing"), (
                  <Select size="small" className="rd-grow"
                    disabled={locked}
                    aria-label={t("reportTable.columnSizing")}
                    value={selected.fixed ? "FIXED"
                      : selected.wrapMode === "SCALE_FONT" ? "SCALE"
                      : selected.shrinkPriority === 2
                        && (selected.wrapMode ?? "WRAP") === "WRAP"
                        ? "WRAP" : "AUTO"}
                    options={[
                      { value: "AUTO",
                        label: t("reportTable.sizingAuto") },
                      { value: "FIXED",
                        label: t("reportTable.sizingFixed") },
                      { value: "WRAP",
                        label: t("reportTable.sizingWrap") },
                      { value: "SCALE",
                        label: t("reportTable.sizingScale") },
                    ]}
                    onChange={(sizing: string) => {
                      // One clear choice over the existing
                      // contract fields (widthMode + fixed +
                      // wrapMode + shrinkPriority); no new
                      // schema field for the server to learn.
                      if (sizing === "FIXED") {
                        patchColumn(selectedIndex, { fixed: true });
                      } else if (sizing === "SCALE") {
                        patchColumn(selectedIndex, {
                          fixed: false, wrapMode: "SCALE_FONT",
                          allowWrap: true });
                      } else if (sizing === "WRAP") {
                        patchColumn(selectedIndex, {
                          fixed: false, wrapMode: "WRAP",
                          allowWrap: true, shrinkPriority: 2 });
                      } else {
                        patchTable({
                          widthMode: "CONTENT",
                          columns: columns.map((c, j) =>
                            j === selectedIndex ? { ...c,
                              fixed: false, wrapMode: "WRAP" as const,
                              allowWrap: true,
                              shrinkPriority: undefined } : c),
                        });
                      }
                    }} />
                ))}
                {(() => {
                  const authoredMm = selected.preferredWidth?.value
                    ?? selected.width.value;
                  const minMm = columnContentMinMm(
                    selected, selectedField);
                  const fixedNarrow = (selected.fixed
                      || primary.table.widthMode === "AUTHORED")
                    && authoredMm < minMm - 0.05;
                  const numericCut = isFormattedValueColumn(
                      selected, selectedField)
                    && (selected.wrapMode === "ELLIPSIS"
                      || selected.wrapMode === "CLIP");
                  return (<>
                    {fixedNarrow && (
                      <p className="rd-prop-warning" role="alert">
                        {t("reportTable.fixedTooNarrow",
                          [minMm.toFixed(0)])}
                      </p>
                    )}
                    {numericCut && (
                      <p className="rd-prop-warning" role="alert">
                        {t("reportTable.numericCutWarning")}
                      </p>
                    )}
                  </>);
                })()}
                {propRow(t('reportDesigner.columnMinMaxFlex'), (
                  <span className="rd-composite">
                  {miniCaption(t('reportDesigner.minShort'), (
                    <InputNumber size="small"
                      className={`rd-mini-num${selected.minWidth ? "" : " rd-inherited"}`}
                      min={1} max={Math.max(1, usableMm)} step={1}
                      disabled={locked} value={selected.minWidth?.value}
                      placeholder="—"
                      aria-label={t("reportTable.minWidth")}
                      title={selected.minWidth
                        ? t("reportTable.minWidth")
                        : `${t("reportTable.minWidth")}: `
                          + `${t("reportTable.auto")} — `
                          + t('reportDesigner.propInherited')}
                      onChange={(v) => patchColumn(selectedIndex, {
                        minWidth: v ? mm(v) : undefined })} />
                  ))}
                  {miniCaption(t('reportDesigner.maxShort'), (
                    <InputNumber size="small"
                      className={`rd-mini-num${selected.maxWidth ? "" : " rd-inherited"}`}
                      min={1} max={Math.max(1, usableMm)} step={1}
                      disabled={locked} value={selected.maxWidth?.value}
                      placeholder="—"
                      aria-label={t("reportTable.maxWidth")}
                      title={selected.maxWidth
                        ? t("reportTable.maxWidth")
                        : `${t("reportTable.maxWidth")}: `
                          + `${t("reportTable.auto")} — `
                          + t('reportDesigner.propInherited')}
                      onChange={(v) => patchColumn(selectedIndex, {
                        maxWidth: v ? mm(v) : undefined })} />
                  ))}
                  {miniCaption(t('reportDesigner.flexShort'), (
                    <InputNumber size="small" className="rd-mini-num"
                      min={0} max={100} step={1} disabled={locked}
                      value={selected.flexWeight ?? 0}
                      aria-label={t("reportTable.flex")}
                      title={t("reportTable.flex")}
                      onChange={(v) => patchColumn(selectedIndex, {
                        flexWeight: v ?? undefined })} />
                  ))}
                  </span>
                ), undefined,
                { id: "column.min-max-flex",
                  searchText: `${t("reportTable.minWidth")} `
                    + `${t("reportTable.maxWidth")} `
                    + t("reportTable.flex"),
                  changed: !!selected.minWidth || !!selected.maxWidth
                    || (selected.flexWeight != null
                      && selected.flexWeight !== 1),
                  inherited: !selected.minWidth && !selected.maxWidth,
                  // Blank-table seed flexWeight=1 is a default,
                  // not a user change: do not surface for it.
                  surfaceInBasic: !!selected.minWidth
                    || !!selected.maxWidth
                    || (selected.flexWeight != null
                      && selected.flexWeight !== 1),
                  menu: { onReset: (!!selected.minWidth
                      || !!selected.maxWidth || !!selected.flexWeight)
                    ? () => patchColumn(selectedIndex, {
                        minWidth: undefined, maxWidth: undefined,
                        flexWeight: undefined })
                    : undefined } })}
                {propRow(t('reportDesigner.columnColSpan'), (
                  <InputNumber size="small" className="rd-grow"
                    min={1} step={1} precision={0}
                    max={Math.max(1,
                      columns.length - selectedIndex)}
                    disabled={locked}
                    value={selected.colSpan ?? 1}
                    aria-label={t('reportDesigner.columnColSpan')}
                    onChange={(v) => patchColumn(selectedIndex, {
                      colSpan: v && v > 1 ? v : undefined })} />
                ))}
                {propRow(t('reportDesigner.columnShrinkWrap'), (
                  <span className="rd-composite">
                  <Select size="small" className="rd-grow"
                    disabled={locked
                      || primary.table.widthMode === "AUTHORED"}
                    aria-label={t("reportTable.shrinkPriority")}
                    title={t("reportTable.shrinkPriority")}
                    value={selected.shrinkPriority ?? -1}
                    options={[
                      { value: -1,
                        label: t("reportTable.auto") },
                      { value: 0,
                        label: t("reportTable.shrinkLast") },
                      { value: 1,
                        label: t("reportTable.shrinkMiddle") },
                      { value: 2,
                        label: t("reportTable.shrinkFirst") },
                    ]}
                    onChange={(v) => patchColumn(selectedIndex, {
                      shrinkPriority: v < 0 ? undefined
                        : v as 0 | 1 | 2 })} />
                  <Select size="small" className="rd-grow"
                    disabled={locked}
                    aria-label={t("reportTable.wrapMode")}
                    title={t("reportTable.wrapMode")}
                    value={selected.wrapMode
                      ?? (selected.allowWrap === false
                        ? "CLIP" : "WRAP")}
                    options={[
                      { value: "WRAP",
                        label: t("reportTable.wrapWrap") },
                      { value: "CLIP",
                        label: t("reportTable.wrapClip") },
                      { value: "ELLIPSIS",
                        label: t("reportTable.wrapEllipsis") },
                      { value: "SCALE_FONT",
                        label: t("reportTable.wrapScale") },
                    ]}
                    onChange={(wrapMode) => patchColumn(
                      selectedIndex, { wrapMode,
                        allowWrap: wrapMode !== "CLIP" })} />
                  </span>
                ), undefined,
                { id: "column.shrink-wrap",
                  searchText: `${t("reportTable.shrinkPriority")} `
                    + t("reportTable.wrapMode"),
                  changed: selected.shrinkPriority != null
                    || selected.wrapMode != null,
                  // Blank-table seed shrinkPriority=2 likewise.
                  surfaceInBasic: (selected.shrinkPriority != null
                      && selected.shrinkPriority !== 2)
                    || selected.wrapMode != null,
                  menu: { onReset: (selected.shrinkPriority != null
                      || selected.wrapMode != null)
                    ? () => patchColumn(selectedIndex, {
                        shrinkPriority: undefined,
                        wrapMode: undefined })
                    : undefined } })}
                {propRow(t("reportTable.headerWrapMode"), (
                  <Select size="small" className="rd-grow"
                    disabled={locked}
                    aria-label={t("reportTable.headerWrapMode")}
                    value={selected.headerWrapMode ?? ""}
                    options={[
                      { value: "",
                        label: t("reportTable.headerWrapAuto") },
                      { value: "WRAP",
                        label: t("reportTable.wrapWrap") },
                      { value: "CLIP",
                        label: t("reportTable.wrapClip") },
                      { value: "ELLIPSIS",
                        label: t("reportTable.wrapEllipsis") },
                      { value: "SCALE_FONT",
                        label: t("reportTable.wrapScale") },
                    ]}
                    onChange={(headerWrapMode: TableWrapMode | "") =>
                      patchColumn(selectedIndex, {
                        headerWrapMode: headerWrapMode || undefined,
                      })} />
                ))}
                {propRow(t("reportTable.headerAlign"), (
                  <Segmented size="small" block disabled={locked}
                    aria-label={t("reportTable.headerAlign")}
                    value={selected.headerAlign ?? "CENTER"}
                    onChange={(headerAlign) => patchColumn(
                      selectedIndex, { headerAlign: headerAlign as
                        "LEFT" | "CENTER" | "RIGHT" })}
                    options={[
                      { value: "LEFT",
                        icon: <AlignLeftOutlined aria-hidden /> },
                      { value: "CENTER",
                        icon: <AlignCenterOutlined aria-hidden /> },
                      { value: "RIGHT",
                        icon: <AlignRightOutlined aria-hidden /> },
                    ]} />
                ))}
                {propRow(t("reportTable.verticalAlign"), (
                  <Segmented size="small" block disabled={locked}
                    aria-label={t("reportTable.verticalAlign")}
                    value={selected.verticalAlign ?? "MIDDLE"}
                    onChange={(verticalAlign) => patchColumn(
                      selectedIndex, { verticalAlign: verticalAlign as
                        "TOP" | "MIDDLE" | "BOTTOM" })}
                    options={[
                      { value: "TOP",
                        icon: <VerticalAlignTopOutlined aria-hidden /> },
                      { value: "MIDDLE",
                        icon: <VerticalAlignMiddleOutlined
                          aria-hidden /> },
                      { value: "BOTTOM",
                        icon: <VerticalAlignBottomOutlined
                          aria-hidden /> },
                    ]} />
                ))}
                {propRow(t('reportDesigner.cellPaddingOverride'), (
                  <InputNumber size="small"
                    className={`rd-grow${selected.cell?.paddingPt == null ? " rd-inherited" : ""}`}
                    min={0} max={4.2} step={0.1} disabled={locked}
                    aria-label={t('reportDesigner.cellPaddingOverride')}
                    value={paddingPtToMm(selected.cell?.paddingPt)}
                    placeholder={t("reportTable.auto")} addonAfter="mm"
                    onChange={(v) => patchColumn(selectedIndex, {
                      cell: { ...selected.cell,
                        paddingPt: v == null ? undefined
                          : paddingMmToPt(v) } })} />
                ), undefined, { id: "column.padding-override",
                  changed: selected.cell?.paddingPt != null,
                  inherited: selected.cell?.paddingPt == null,
                  menu: { bound: selected.cell?.paddingPt != null,
                    onReset: selected.cell?.paddingPt != null
                      ? () => patchColumn(selectedIndex, {
                          cell: { ...selected.cell,
                            paddingPt: undefined } })
                      : undefined } })}
                {propRow(t("reportTable.cellFontSize"), (
                  <InputNumber size="small"
                    className={`rd-grow${selected.cell?.fontSizePt == null ? " rd-inherited" : ""}`}
                    min={6} max={24} step={1} disabled={locked}
                    aria-label={t("reportTable.cellFontSize")}
                    value={selected.cell?.fontSizePt}
                    placeholder={t(
                      'reportDesigner.inheritedFromTable',
                      [tStyle.fontSizePt])}
                    title={selected.cell?.fontSizePt == null
                      ? t('reportDesigner.inheritedFromTable',
                          [tStyle.fontSizePt])
                      : undefined}
                    addonAfter="pt"
                    onChange={(v) => patchColumn(selectedIndex, {
                      cell: { ...selected.cell,
                        fontSizePt: v ?? undefined } })} />
                ), undefined, { id: "column.font-size-override",
                  changed: fontSizeOverrideChanged(
                    selected.cell?.fontSizePt, tStyle.fontSizePt),
                  inherited: selected.cell?.fontSizePt == null,
                  // Seed cell font equals the table font: only a
                  // value differing from inherited surfaces.
                  surfaceInBasic: selected.cell?.fontSizePt != null
                    && selected.cell.fontSizePt
                      !== tStyle.fontSizePt,
                  menu: { resetLabel:
                      t('reportDesigner.propResetToInherited'),
                    bound: selected.cell?.fontSizePt != null,
                    onReset: selected.cell?.fontSizePt != null
                      ? () => patchColumn(selectedIndex, {
                          cell: { ...selected.cell,
                            fontSizePt: undefined } })
                      : undefined } })}
                {propRow(t('reportDesigner.headerCellFontSize'), (
                  <InputNumber size="small"
                    className={`rd-grow${selected.headerCell?.fontSizePt == null ? " rd-inherited" : ""}`}
                    min={6} max={24} step={1} disabled={locked}
                    aria-label={t('reportDesigner.headerCellFontSize')}
                    value={selected.headerCell?.fontSizePt}
                    placeholder={t(
                      'reportDesigner.inheritedFromTable',
                      [tStyle.fontSizePt])}
                    title={selected.headerCell?.fontSizePt == null
                      ? t('reportDesigner.inheritedFromTable',
                          [tStyle.fontSizePt])
                      : undefined}
                    addonAfter="pt"
                    onChange={(v) => patchTable(withHeaderFontSize(
                      primary.table!, v ?? undefined))} />
                ), undefined,
                { id: "column.header-font-size-override",
                  changed: fontSizeOverrideChanged(
                    selected.headerCell?.fontSizePt,
                    tStyle.fontSizePt),
                  inherited: selected.headerCell?.fontSizePt == null,
                  menu: { resetLabel:
                      t('reportDesigner.propResetToInherited'),
                    bound: selected.headerCell?.fontSizePt != null,
                    onReset:
                      selected.headerCell?.fontSizePt != null
                        ? () => patchTable(withHeaderFontSize(
                            primary.table!, undefined))
                        : undefined } })}
                {Math.max(selected.cell?.fontSizePt ?? 0, selected.headerCell?.fontSizePt ?? 0, selected.footerCell?.fontSizePt ?? 0, tStyle.fontSizePt ?? 0) >= 12 && (
                  <p className="rd-prop-warning" role="alert">
                    {t('reportDesigner.cellFontSizePageWarning')}
                  </p>
                )}
                {switchRow(t("reportTable.cellBold"),
                  selected.cell?.bold ?? false,
                  (bold) => patchColumn(selectedIndex, {
                    cell: { ...selected.cell, bold } }),
                  { id: "column.cell-bold",
                    searchText: SEARCH_KEYWORDS.headerBold,
                    changed: switchChanged(
                      selected.cell?.bold ?? false, false) })}
                {switchRow(t("reportTable.cellItalic"),
                  selected.cell?.italic ?? false,
                  (italic) => patchColumn(selectedIndex, {
                    cell: { ...selected.cell, italic } }),
                  { id: "column.cell-italic",
                    searchText: SEARCH_KEYWORDS.headerItalic,
                    changed: switchChanged(
                      selected.cell?.italic ?? false, false) })}
                {propRow(t("reportTable.cellLineSpacing"), (
                  <InputNumber size="small" className="rd-grow"
                    min={0.8} max={3} step={0.1} disabled={locked}
                    aria-label={t("reportTable.cellLineSpacing")}
                    value={selected.cell?.lineSpacing}
                    placeholder={t("reportTable.auto")}
                    onChange={(v) => patchColumn(selectedIndex, {
                      cell: { ...selected.cell,
                        lineSpacing: v ?? undefined } })} />
                ), undefined, { id: "column.line-spacing",
                  searchText: SEARCH_KEYWORDS.lineSpacing,
                  changed: selected.cell?.lineSpacing != null })}
                {colorRow(t('reportDesigner.cellBackground'),
                  selected.cell?.backgroundColor ?? "#ffffff",
                  (hex) => patchColumn(selectedIndex, {
                    cell: { ...selected.cell,
                      backgroundColor: hex } }),
                  "#ffffff")}
                {switchRow(t('reportDesigner.headerCellBold'),
                  selected.headerCell?.bold ?? true,
                  (bold) => patchTable(withHeaderCellStyle(
                    primary.table!, { bold })),
                  { id: "column.header-bold",
                    searchText: SEARCH_KEYWORDS.headerTitleBold,
                    changed: selected.headerCell?.bold === false })}
                {switchRow(t('reportDesigner.footerCellBold'),
                  selected.footerCell?.bold ?? false,
                  (bold) => patchColumn(selectedIndex, {
                    footerCell: { ...selected.footerCell, bold } }),
                  { id: "column.footer-bold",
                    searchText: SEARCH_KEYWORDS.footerBold,
                    changed: selected.footerCell?.bold === true })}
                {colorRow(t('reportDesigner.cellTextColor'),
                  selected.cell?.color ?? "#1f2937",
                  (hex) => patchColumn(selectedIndex, {
                    cell: { ...selected.cell, color: hex } }),
                  "#1f2937")}
                {colorRow(t('reportDesigner.headerCellColor'),
                  selected.headerCell?.color ?? tStyle.headerColor,
                  (hex) => patchTable(withHeaderCellStyle(
                    primary.table!, { color: hex })),
                  tStyle.headerColor)}
                {colorRow(t('reportDesigner.headerCellBackground'),
                  selected.headerCell?.backgroundColor
                    ?? tStyle.headerBackgroundColor,
                  (hex) => patchTable(withHeaderCellStyle(
                    primary.table!, { backgroundColor: hex })),
                  tStyle.headerBackgroundColor)}
                {colorRow(t('reportDesigner.footerCellColor'),
                  selected.footerCell?.color ?? "#1f2937",
                  (hex) => patchColumn(selectedIndex, {
                    footerCell: { ...selected.footerCell,
                      color: hex } }),
                  "#1f2937")}
                {colorRow(t('reportDesigner.footerCellBackground'),
                  selected.footerCell?.backgroundColor
                    ?? tStyle.footerBackgroundColor,
                  (hex) => patchColumn(selectedIndex, {
                    footerCell: { ...selected.footerCell,
                      backgroundColor: hex } }),
                  tStyle.footerBackgroundColor)}
                {propRow(t('reportDesigner.cellBorderPreset'), (
                  <Select size="small" className="rd-grow"
                    disabled={locked}
                    aria-label={t('reportDesigner.cellBorderPreset')}
                    value={selected.cell?.borderPreset ?? ""}
                    options={[
                      { value: "", label: t("reportTable.auto") },
                      { value: "GRID",
                        label: t("reportTable.borderGrid") },
                      { value: "HORIZONTAL",
                        label: t("reportTable.borderHorizontal") },
                      { value: "OUTER",
                        label: t("reportTable.borderOuter") },
                      { value: "NONE",
                        label: t("reportTable.borderNone") },
                    ]}
                    onChange={(borderPreset: string) =>
                      patchColumn(selectedIndex, {
                        cell: { ...selected.cell,
                          borderPreset: (borderPreset
                            || undefined) as never } })} />
                ))}
                {propRow(t('reportDesigner.borderSidesGroup'), (
                  <span className="rd-composite">
                  {CELL_EDGE_ROWS.map(([edge, short]) => miniSwitch(
                      t(`reportDesigner.borderEdge_${edge}` as never),
                      t(`reportDesigner.${short}` as never),
                      selected.cell?.borderEdges?.[edge]
                        ?? (selected.cell?.borderPreset ?? "GRID")
                          !== "NONE",
                      (on) => patchColumn(selectedIndex, {
                        cell: { ...selected.cell,
                          borderEdges: {
                            ...selected.cell?.borderEdges,
                            [edge]: on } } })))}
                  </span>
                ), undefined,
                { id: "column.cell-border-edges",
                  searchText: ["top", "right", "bottom", "left"]
                    .map((e) => t(
                      `reportDesigner.borderEdge_${e}` as never))
                    .join(" "),
                  changed: !!selected.cell?.borderEdges
                    && Object.values(selected.cell.borderEdges)
                      .some((v) => v === false),
                  menu: { onReset: selected.cell?.borderEdges
                    ? () => patchColumn(selectedIndex, {
                        cell: { ...selected.cell,
                          borderEdges: undefined } })
                    : undefined } })}
                {switchRow(t("reportTable.visible"),
                  selected.visible !== false,
                  (visible) => patchColumn(selectedIndex, { visible }),
                  { id: "column.visible",
                    changed: switchChanged(selected.visible !== false, true) })}
                {switchRow(t('reportDesigner.dynamicColumn'),
                  selected.dynamic ?? false,
                  (dynamic) => patchColumn(selectedIndex,
                    setDynamicColumn(selected, dynamic,
                      value.dataset.fields[0]?.key)),
                  { id: "column.dynamic",
                    changed: switchChanged(selected.dynamic ?? false, false) })}
                {selected.dynamic && (
                  <p className="rd-muted rd-prop-note">
                    {t('reportDesigner.dynamicColumnNote')}
                  </p>
                )}
                </PropSection>
                </PropSection>
                )}
                <PropSection id="table-level-header-footer" sub
                  searching={searching} query={propQuery} mode={propMode}
                  open={tableLevel === "headerFooter"}
                  onOpenChange={(open) => {
                    if (open) setTableLevel("headerFooter");
                  }}
                  title={t("reportTable.levelHeaderFooter")}>
                <div className="rd-group-title">
                  {t("reportTable.sectionHeading")}
                </div>
                {propRow(t("reportTable.sectionHeadingText"), (
                  <Input size="small" className="rd-grow"
                    disabled={locked} maxLength={200}
                    aria-label={t(
                      "reportTable.sectionHeadingText")}
                    value={primary.table.sectionHeading?.text
                      ?? ""}
                    onChange={(e) => patchTable({
                      sectionHeading: e.target.value ? {
                        bold: true, fontSizePt: 11,
                        heightMm: 6, spacingBeforeMm: 4,
                        spacingAfterMm: 2,
                        ...primary.table!.sectionHeading,
                        text: e.target.value,
                      } : undefined })} />
                ))}
                {primary.table.sectionHeading?.text && (<>
                {switchRow(t("reportTable.sectionHeadingBold"),
                  primary.table.sectionHeading.bold !== false,
                  (bold) => patchTable({ sectionHeading: {
                    ...primary.table!.sectionHeading!, bold } }),
                  { id: "table.section-heading-bold",
                    changed: switchChanged(
                      primary.table.sectionHeading.bold !== false,
                      true) })}
                {switchRow(t("reportTable.sectionHeadingItalic"),
                  primary.table.sectionHeading.italic ?? false,
                  (italic) => patchTable({ sectionHeading: {
                    ...primary.table!.sectionHeading!,
                    italic } }),
                  { id: "table.section-heading-italic",
                    changed: switchChanged(
                      primary.table.sectionHeading.italic
                        ?? false, false) })}
                {propRow(t("reportTable.sectionHeadingSize"), (
                  <InputNumber size="small" className="rd-grow"
                    min={6} max={24} step={1} disabled={locked}
                    aria-label={t(
                      "reportTable.sectionHeadingSize")}
                    value={primary.table.sectionHeading
                      .fontSizePt ?? 11} addonAfter="pt"
                    onChange={(v) => patchTable({
                      sectionHeading: {
                        ...primary.table!.sectionHeading!,
                        fontSizePt: v ?? 11 } })} />
                ))}
                {colorRow(t("reportTable.sectionHeadingColor"),
                  primary.table.sectionHeading.color ?? "#1f2937",
                  (hex) => patchTable({ sectionHeading: {
                    ...primary.table!.sectionHeading!,
                    color: hex } }), "#1f2937")}
                {colorRow(
                  t("reportTable.sectionHeadingBackground"),
                  primary.table.sectionHeading.backgroundColor
                    ?? "#ffffff",
                  (hex) => patchTable({ sectionHeading: {
                    ...primary.table!.sectionHeading!,
                    backgroundColor: hex } }), "#ffffff")}
                {propRow(t("reportTable.sectionHeadingAlign"), (
                  <Select size="small" className="rd-grow"
                    disabled={locked}
                    aria-label={t(
                      "reportTable.sectionHeadingAlign")}
                    value={primary.table.sectionHeading.align
                      ?? "LEFT"}
                    options={[
                      { value: "LEFT",
                        label: t("reportTable.alignLeft") },
                      { value: "CENTER",
                        label: t("reportTable.alignCenter") },
                      { value: "RIGHT",
                        label: t("reportTable.alignRight") },
                    ]}
                    onChange={(align) => patchTable({
                      sectionHeading: {
                        ...primary.table!.sectionHeading!,
                        align } })} />
                ))}
                {([
                  ["heightMm", "reportTable.sectionHeadingHeight",
                    3, 40, 6],
                  ["spacingBeforeMm",
                    "reportTable.sectionHeadingSpacingBefore",
                    0, 40, 4],
                  ["spacingAfterMm",
                    "reportTable.sectionHeadingSpacingAfter",
                    0, 40, 2],
                ] as const).map(([prop, labelKey, min, max,
                  fallback]) => propRow(t(labelKey), (
                  <InputNumber size="small" className="rd-grow"
                    min={min} max={max} step={0.5}
                    disabled={locked} aria-label={t(labelKey)}
                    value={primary.table!.sectionHeading![prop]
                      ?? fallback} addonAfter="mm"
                    onChange={(v) => patchTable({
                      sectionHeading: {
                        ...primary.table!.sectionHeading!,
                        [prop]: v ?? fallback } })} />
                )))}
                </>)}
                {switchRow(t("reportTable.summaryRow"),
                  !!primary.table.summaryRow,
                  (on) => patchTable({ summaryRow: on ? {
                    backgroundColor: "#f5f0dc", bold: true,
                  } : undefined }),
                  { id: "table.summary-row",
                    changed: switchChanged(
                      !!primary.table.summaryRow, false) })}
                {primary.table.summaryRow && (<>
                {colorRow(t("reportTable.summaryRowBackground"),
                  primary.table.summaryRow.backgroundColor
                    ?? "#f5f0dc",
                  (hex) => patchTable({ summaryRow: {
                    ...primary.table!.summaryRow!,
                    backgroundColor: hex } }), "#f5f0dc")}
                {colorRow(t("reportTable.summaryRowColor"),
                  primary.table.summaryRow.color ?? "#1f2937",
                  (hex) => patchTable({ summaryRow: {
                    ...primary.table!.summaryRow!,
                    color: hex } }), "#1f2937")}
                {switchRow(t("reportTable.summaryRowBold"),
                  primary.table.summaryRow.bold ?? false,
                  (bold) => patchTable({ summaryRow: {
                    ...primary.table!.summaryRow!, bold } }),
                  { id: "table.summary-row-bold",
                    changed: switchChanged(
                      primary.table.summaryRow.bold ?? false,
                      false) })}
                {switchRow(t("reportTable.summaryRowItalic"),
                  primary.table.summaryRow.italic ?? false,
                  (italic) => patchTable({ summaryRow: {
                    ...primary.table!.summaryRow!, italic } }),
                  { id: "table.summary-row-italic",
                    changed: switchChanged(
                      primary.table.summaryRow.italic ?? false,
                      false) })}
                {propRow(t("reportTable.summaryRowSize"), (
                  <InputNumber size="small" className="rd-grow"
                    min={6} max={24} step={1} disabled={locked}
                    aria-label={t("reportTable.summaryRowSize")}
                    value={primary.table.summaryRow.fontSizePt}
                    placeholder={t("reportTable.auto")}
                    addonAfter="pt"
                    onChange={(v) => patchTable({ summaryRow: {
                      ...primary.table!.summaryRow!,
                      fontSizePt: v ?? undefined } })} />
                ))}
                </>)}
                <div className="rd-group-title">
                  {t("reportTable.header")}
                </div>
                {propRow(t("reportTable.headerMode"), (
                  <Select size="small" className="rd-grow" disabled={locked}
                    aria-label={t("reportTable.headerMode")}
                    value={primary.table.headerMode
                      ?? (primary.table.repeatHeader ? "REPEAT" : "FIRST")}
                    options={[
                      { value: "REPEAT",
                        label: t("reportTable.headerRepeat") },
                      { value: "FIRST",
                        label: t("reportTable.headerFirst") },
                      { value: "NONE",
                        label: t("reportTable.headerNone") },
                    ]}
                    onChange={(headerMode) => patchTable({
                      headerMode,
                      repeatHeader: headerMode === "REPEAT",
                    })} />
                ))}
                {colorRow(t("reportTable.headerBackground"),
                  tStyle.headerBackgroundColor,
                  (hex) => patchTableStyle(
                    { headerBackgroundColor: hex }), "#ffffff")}
                {colorRow(t("reportTable.headerColor"),
                  tStyle.headerColor,
                  (hex) => patchTableStyle({ headerColor: hex }),
                  "#0f172a")}
                {switchRow(t("reportTable.headerBold"),
                  tStyle.headerBold,
                  (headerBold) => patchTableStyle({ headerBold }),
                  { id: "table.header-bold",
                    changed: switchChanged(tStyle.headerBold, true) })}
                {switchRow(t("reportTable.headerItalic"),
                  tStyle.headerItalic,
                  (headerItalic) => patchTableStyle({ headerItalic }),
                  { id: "table.header-italic",
                    searchText: SEARCH_KEYWORDS.headerTitleItalic,
                    changed: switchChanged(
                      tStyle.headerItalic, false) })}
                {switchRow(t("reportTable.headerBorder"),
                  tStyle.borderSides?.top
                    ?? tStyle.borderPreset !== "NONE",
                  (on) => patchTableStyle({ borderSides: {
                    ...tStyle.borderSides, top: on } }),
                  { id: "table.header-border",
                    searchText: SEARCH_KEYWORDS.headerBorder,
                    changed: switchChanged(
                      tStyle.borderSides?.top
                        ?? tStyle.borderPreset !== "NONE",
                      true) })}
                <PropSection id="table-footer" sub
                  searching={searching} query={propQuery} mode={propMode}
                  title={t("reportTable.footer")}>
                {colorRow(t("reportTable.footerBackground"),
                  tStyle.footerBackgroundColor,
                  (hex) => patchTableStyle(
                    { footerBackgroundColor: hex }), "#ffffff")}
                {colorRow(t("reportTable.groupBackground"),
                  tStyle.groupBackgroundColor
                    ?? tStyle.footerBackgroundColor,
                  (hex) => patchTableStyle(
                    { groupBackgroundColor: hex }), "#ffffff",
                  SEARCH_KEYWORDS.groupColor)}
                {switchRow(t("reportTable.footerBold"),
                  tStyle.footerBold,
                  (footerBold) => patchTableStyle({ footerBold }),
                  { id: "table.footer-bold",
                    changed: switchChanged(tStyle.footerBold, true) })}
                {switchRow(t("reportTable.footerBorder"),
                  tStyle.borderSides?.bottom
                    ?? tStyle.borderPreset !== "NONE",
                  (on) => patchTableStyle({ borderSides: {
                    ...tStyle.borderSides, bottom: on } }),
                  { id: "table.footer-border",
                    searchText: SEARCH_KEYWORDS.footerBorder,
                    changed: switchChanged(
                      tStyle.borderSides?.bottom
                        ?? tStyle.borderPreset !== "NONE",
                      true) })}
                {propRow(t("reportTable.footerSpacing"), (
                  <InputNumber size="small" className="rd-grow"
                    min={0} max={20} step={1} disabled={locked}
                    aria-label={t("reportTable.footerSpacing")}
                    value={tStyle.footerSpacingMm} addonAfter="mm"
                    onChange={(v) => patchTableStyle({
                      footerSpacingMm: v ?? 0 })} />
                ))}
                {propRow(t("reportTable.footerMode"), (
                  <Select size="small" className="rd-grow"
                    disabled={locked}
                    aria-label={t("reportTable.footerMode")}
                    value={primary.table.footerMode ?? "SUMMARY"}
                    options={[
                      { value: "SUMMARY",
                        label: t("reportTable.footerSummary") },
                      { value: "PAGE",
                        label: t("reportTable.footerPage") },
                      { value: "NONE",
                        label: t("reportTable.footerNone") },
                    ]}
                    onChange={(footerMode) =>
                      patchTable({ footerMode })} />
                ))}
                {(primary.table.footerMode ?? "SUMMARY") !== "NONE"
                  && propRow(t("reportTable.footerLabel"), (
                  <Input size="small" className="rd-grow"
                    disabled={locked}
                    maxLength={REPORT_LIMITS.tableFooterLabelMaxLength}
                    aria-label={t("reportTable.footerLabel")}
                    value={primary.table.footerLabel?.text ?? ""}
                    onChange={(e) => patchTable({
                      footerLabel: e.target.value ? {
                        ...primary.table!.footerLabel,
                        text: e.target.value,
                        ...(primary.table!.footerLabel?.colSpan
                          != null ? { colSpan: primary.table!
                            .footerLabel.colSpan } : {}),
                      } : undefined })} />
                ))}
                {primary.table.footerLabel?.text && (
                propRow(t("reportTable.footerLabelSpan"), (
                  <InputNumber size="small" className="rd-grow"
                    min={1} max={Math.max(1, columns.length)} step={1}
                    disabled={locked}
                    aria-label={t("reportTable.footerLabelSpan")}
                    value={footerLabelSpan(columns,
                      primary.table.footerLabel, false,
                      primary.table.columnGroups)}
                    onChange={(v) => patchTable({
                      footerLabel: {
                        ...primary.table!.footerLabel!,
                        colSpan: v ?? 1,
                      } })} />
                )))}
                {(value.groups ?? []).length > 0
                  && propRow(t("reportTable.groupFooterLabel"), (
                  <Input size="small" className="rd-grow"
                    disabled={locked}
                    maxLength={REPORT_LIMITS.tableFooterLabelMaxLength}
                    aria-label={t("reportTable.groupFooterLabel")}
                    value={primary.table.groupFooterLabel?.text ?? ""}
                    onChange={(e) => patchTable({
                      groupFooterLabel: e.target.value ? {
                        ...primary.table!.groupFooterLabel,
                        text: e.target.value,
                        ...(primary.table!.groupFooterLabel
                          ?.colSpan != null ? { colSpan: primary
                            .table!.groupFooterLabel.colSpan }
                          : {}),
                      } : undefined })} />
                ))}
                {primary.table.groupFooterLabel?.text && (
                propRow(t("reportTable.footerLabelSpan"), (
                  <InputNumber size="small" className="rd-grow"
                    min={1} max={Math.max(1, columns.length)} step={1}
                    disabled={locked}
                    aria-label={t("reportTable.footerLabelSpan")}
                    value={footerLabelSpan(columns,
                      primary.table.groupFooterLabel, true,
                      primary.table.columnGroups)}
                    onChange={(v) => patchTable({
                      groupFooterLabel: {
                        ...primary.table!.groupFooterLabel!,
                        colSpan: v ?? 1,
                      } })} />
                )))}
                {([
                  ["header", "reportTable.headerMinHeight"],
                  ["groupHeader", "reportTable.groupHeaderMinHeight"],
                  ["groupFooter", "reportTable.groupFooterMinHeight"],
                  ["footer", "reportTable.footerMinHeight"],
                ] as const).map(([rowKey, labelKey]) => propRow(
                  t(labelKey), (
                  <InputNumber size="small" className="rd-grow"
                    min={REPORT_LIMITS.tableRowMinHeightMm.min}
                    max={REPORT_LIMITS.tableRowMinHeightMm.max}
                    step={1} disabled={locked}
                    aria-label={t(labelKey)}
                    value={primary.table!.rows?.[rowKey]?.minHeightMm}
                    placeholder={t("reportTable.auto")} addonAfter="mm"
                    onChange={(v) => patchTable({ rows: {
                      ...primary.table!.rows,
                      [rowKey]: {
                        ...primary.table!.rows?.[rowKey],
                        minHeightMm: v ?? undefined },
                    } })} />
                )))}
                {([
                  ["footerLabel", "reportTable.footerLabelAlign"],
                  ["groupFooterLabel",
                    "reportTable.groupFooterLabelAlign"],
                ] as const).map(([labelKey, textKey]) =>
                  primary.table![labelKey]?.text ? propRow(t(textKey), (
                  <Select size="small" className="rd-grow"
                    disabled={locked} aria-label={t(textKey)}
                    value={primary.table![labelKey]?.align ?? "LEFT"}
                    options={[
                      { value: "LEFT", label: t("reportTable.alignLeft") },
                      { value: "CENTER",
                        label: t("reportTable.alignCenter") },
                      { value: "RIGHT",
                        label: t("reportTable.alignRight") },
                    ]}
                    onChange={(align) => patchTable({
                      [labelKey]: {
                        ...primary.table![labelKey]!, align },
                    })} />
                )) : null)}
                {propRow(t("reportTable.emptyDetail"), (
                  <Select size="small" className="rd-grow"
                    disabled={locked}
                    aria-label={t("reportTable.emptyDetail")}
                    value={primary.table.emptyDetailRow ?? "HIDE"}
                    options={[
                      { value: "HIDE",
                        label: t("reportTable.emptyHide") },
                      { value: "SHOW",
                        label: t("reportTable.emptyShow") },
                    ]}
                    onChange={(emptyDetailRow) =>
                      patchTable({ emptyDetailRow })} />
                ))}
                </PropSection>
                <PropSection id="table-groups" sub
                  searching={searching} query={propQuery} mode={propMode}
                  title={`${t("reportTable.groups")} (${(primary.table.columnGroups ?? []).length})`}>
                {(primary.table.columnGroups ?? []).map((group) =>
                  renderColumnGroup(group, 0))}
                <Button size="small" disabled={locked}
                  icon={<PlusOutlined aria-hidden />}
                  onClick={() => patchGroups(addColumnGroup(
                    primary.table!.columnGroups ?? [], columns,
                    t("reportTable.groupDefaultLabel")))}>
                  {t("reportTable.groupAdd")}
                </Button>
                </PropSection>
                </PropSection>
              </>
              );
            })()}
            {primary.type === "RICH_TEXT" && (
              <div className="rd-inline rd-prop-actions"
                role="toolbar" aria-label={t('reportDesigner.richTextFormat')}>
                {(["b", "i", "u"] as const).map((tag) => (
                  <Button key={tag} size="small" disabled={locked}
                    aria-label={tag === "b" ? t('reportDesigner.bold')
                      : tag === "i" ? t('reportDesigner.italic') : t('reportDesigner.underline')}
                    onMouseDown={(e) => e.preventDefault()}
                    onClick={() => {
                      const area = document.getElementById(
                        "rd-rich-text") as HTMLTextAreaElement | null;
                      const text = primary.text ?? "";
                      const start = area?.selectionStart ?? text.length;
                      const end = area?.selectionEnd ?? text.length;
                      const selected = text.slice(start, end) || t('reportDesigner.textWord');
                      patchPrimary({ text: clampLength(
                        text.slice(0, start)
                        + "<" + tag + ">" + selected + "</" + tag + ">"
                        + text.slice(end),
                        REPORT_LIMITS.textMaxLength) });
                    }}>
                    {tag === "b" ? t('reportDesigner.bold') : tag === "i" ? t('reportDesigner.italic')
                      : t('reportDesigner.underline')}
                  </Button>
                ))}
                <Button size="small" disabled={locked}
                  aria-label={t('reportDesigner.lineBreak')}
                    onClick={() => patchPrimary({
                      text: clampLength((primary.text ?? "") + "<br>",
                        REPORT_LIMITS.textMaxLength) })}>
                  {t('reportDesigner.lineBreak')}
                </Button>
              </div>
            )}
            {(primary.type === "RICH_TEXT" || primary.type === "HYPERLINK")
              && (
                <label className="rd-row rd-row-col">
                  <span>{t('reportDesigner.content')}</span>
                  <Input.TextArea size="small" className="rd-full"
                    maxLength={primary.type === "HYPERLINK"
                      ? REPORT_LIMITS.hyperlinkTextMaxLength
                      : REPORT_LIMITS.textMaxLength}
                    id={primary.type === "RICH_TEXT"
                      ? "rd-rich-text" : undefined}
                    disabled={locked} rows={3} value={primary.text ?? ""}
                    placeholder={t('reportDesigner.enterContent')} aria-label={t('reportDesigner.content')}
                    onChange={(e) =>
                      patchPrimary({ text: e.target.value })} />
                </label>
              )}
            {primary.type === "HYPERLINK" && propRow(t('reportDesigner.address'), (
              <span className="rd-hyperlink-field">
                <Input size="small" className="rd-grow" disabled={locked}
                  maxLength={REPORT_LIMITS.hyperlinkUrlMaxLength}
                  status={hyperlinkUrlIssue(primary.hyperlink?.url)
                    ? "error" : undefined}
                  value={primary.hyperlink?.url ?? ""}
                  placeholder="https://…"
                  aria-label={t('reportDesigner.address')}
                  onChange={(e) => patchPrimary({
                    hyperlink: { url: e.target.value },
                  }, `hyperlink:${primary.key}`)} />
                {hyperlinkUrlIssue(primary.hyperlink?.url) && (
                  <small className="rd-field-error" role="alert">
                    {t('reportDesigner.hyperlinkSchemeHint')}
                  </small>
                )}
              </span>
            ))}
            {((primary.type === "DATE_TIME" && primary.expression)
              || primary.type === "BARCODE" || primary.type === "QR_CODE"
              || primary.type === "GAUGE" || primary.type === "CHECKBOX")
              && expressionRow(t('reportDesigner.data'), primary.expression,
                (expr) => patchPrimary({ expression: expr }))}
            {primary.type === "IMAGE" && (<>
              {propRow(t('reportDesigner.imageSource'), (
                <Segmented size="small" block disabled={locked}
                  aria-label={t('reportDesigner.imageSource')}
                  value={primary.expression?.kind === "FIELD"
                    ? "DATA" : "UPLOAD"}
                  onChange={(mode) => {
                    const ref = firstFieldKeyOfTypes(
                      value.dataset.fields, ["IMAGE_REF"]);
                    if (mode !== "UPLOAD" && !ref) return;
                    patchPrimary({
                      expression: mode === "UPLOAD" ? undefined
                        : { kind: "FIELD", ref: ref! },
                    });
                  }}
                  options={[
                    { value: "UPLOAD",
                      label: t('reportDesigner.imageSourceUpload') },
                    { value: "DATA",
                      disabled: !firstFieldKeyOfTypes(
                        value.dataset.fields, ["IMAGE_REF"]),
                      label: t('reportDesigner.imageSourceData') },
                  ]} />
              ))}
              {primary.expression?.kind === "FIELD"
                && expressionRow(t('reportDesigner.data'),
                  primary.expression,
                  (expr) => patchPrimary({ expression: expr }))}
            </>)}
            {primary.type === "IMAGE"
              && primary.expression?.kind !== "FIELD" && (
              <label className="rd-row">
                <span>{t('reportDesigner.imageFile')}</span>
                <button type="button" className="rd-file-btn"
                  disabled={locked}
                  onClick={(e) => e.currentTarget.parentElement
                    ?.querySelector<HTMLInputElement>(
                      "input[type=file]")?.click()}
                  aria-label={t('reportDesigner.uploadLogo')}>
                  <UploadOutlined aria-hidden />
                  {t('reportDesigner.uploadLogo')}</button>
                <input type="file" className="rd-file-input"
                  disabled={locked}
                  aria-label={t('reportDesigner.uploadLogo')}
                  accept="image/png,image/jpeg,image/gif"
                  onChange={(e) => {
                    const file = e.target.files?.[0];
                    if (!file) return;
                    if (file.size > 150 * 1024
                        || !["image/png", "image/jpeg",
                          "image/gif"].includes(file.type)) {
                      window.alert(t('reportDesigner.logoTooLarge'));
                      return;
                    }
                    const reader = new FileReader();
                    reader.onload = () => {
                      if (typeof reader.result === "string"
                          && primaryRef) {
                        emit(setStaticImage(value,
                          primaryRef.bandKey, primary.key,
                          reader.result));
                      }
                    };
                    reader.readAsDataURL(file);
                  }} />
              </label>
            )}
            {primary.type === "IMAGE" && (
              <>
                {propRow(t('reportDesigner.imageSizing'), (
                  <Select size="small" className="rd-grow" disabled={locked}
                    aria-label={t('reportDesigner.imageSizing')}
                    value={primary.image?.sizing ?? "FIT_PROPORTIONAL"}
                    options={[
                      { value: "FIT_PROPORTIONAL",
                        label: t('reportDesigner.imageSizingFitProportional') },
                      { value: "FIT",
                        label: t('reportDesigner.imageSizingFit') },
                      { value: "STRETCH",
                        label: t('reportDesigner.imageSizingStretch') },
                      { value: "CLIP",
                        label: t('reportDesigner.imageSizingClip') },
                    ]}
                    onChange={(sizing) => patchPrimary({
                      image: { ...primary.image, sizing },
                    })} />
                ))}
                <label className="rd-switch-row">
                  <span>{t('reportDesigner.imageKeepRatio')}</span>
                  <Switch size="small" disabled={locked}
                    aria-label={t('reportDesigner.imageKeepRatio')}
                    title={t('reportDesigner.imageKeepRatio')}
                    checked={primary.image?.sizing !== "STRETCH"}
                    onChange={(keep) => patchPrimary({
                      image: { ...primary.image,
                        sizing: keep ? "FIT_PROPORTIONAL" : "STRETCH" },
                    })} />
                </label>
                {propRow(t('reportDesigner.imageAlignH'), (
                  <Select size="small" className="rd-grow" disabled={locked}
                    aria-label={t('reportDesigner.imageAlignH')}
                    value={primary.image?.alignH ?? "CENTER"}
                    options={[
                      { value: "LEFT",
                        label: t('reportDesigner.imageAlignLeft') },
                      { value: "CENTER",
                        label: t('reportDesigner.imageAlignCenter') },
                      { value: "RIGHT",
                        label: t('reportDesigner.imageAlignRight') },
                    ]}
                    onChange={(alignH) => patchPrimary({
                      image: { ...primary.image, alignH },
                    })} />
                ))}
                {propRow(t('reportDesigner.imageAlignV'), (
                  <Select size="small" className="rd-grow" disabled={locked}
                    aria-label={t('reportDesigner.imageAlignV')}
                    value={primary.image?.alignV ?? "MIDDLE"}
                    options={[
                      { value: "TOP",
                        label: t('reportDesigner.imageAlignTop') },
                      { value: "MIDDLE",
                        label: t('reportDesigner.imageAlignMiddle') },
                      { value: "BOTTOM",
                        label: t('reportDesigner.imageAlignBottom') },
                    ]}
                    onChange={(alignV) => patchPrimary({
                      image: { ...primary.image, alignV },
                    })} />
                ))}
                {propRow(t('reportDesigner.imageAltText'), (
                  <Input size="small" className="rd-grow"
                    disabled={locked}
                    aria-label={t('reportDesigner.imageAltText')}
                    placeholder={t(
                      'reportDesigner.imageAltTextPlaceholder')}
                    maxLength={REPORT_LIMITS.imageAltTextMaxLength}
                    value={primary.image?.altText ?? ""}
                    onChange={(e) => patchPrimary({
                      image: mergeBag(primary.image,
                        { altText: e.target.value || undefined }),
                    }, `image-alt:${primary.key}`)} />
                ), undefined,
                { id: "image.altText",
                  searchText: `${t('reportDesigner.imageAltText')} `
                    + `${t('reportDesigner.imageAlt')} alt` })}
              </>
            )}
            {primary.type === "SPI" && (
              <>
                {propRow(t('reportDesigner.amountWordsField'), (
                  <Select size="small" className="rd-grow" disabled={locked}
                    aria-label={t('reportDesigner.amountWordsField')}
                    value={primary.spi?.properties?.expression
                      ? `total:${String(
                          primary.spi.properties.field ?? "")}`
                      : typeof primary.spi?.properties?.field
                          === "string"
                        ? primary.spi.properties.field : undefined}
                    placeholder={t('reportDesigner.chooseField')}
                    options={[
                      // PAIRED28-C3 F3: table grand totals
                      // (aggregate over the computed column)
                      // are bindable, not only raw fields.
                      ...amountWordsTotalColumns(value)
                        .map((c) => ({
                          value: `total:${c.key}`,
                          label: t(
                            'reportDesigner.amountWordsTotalOption',
                            [c.label]),
                        })),
                      ...value.dataset.fields
                        .filter((fld) => !fld.sensitive
                          && (fld.type === "MONEY"
                            || fld.type === "NUMBER")
                          && !isIndexLikeField(fld)
                          && !isQuantityLikeField(fld)
                          && !SYSTEM_FIELD_KEYS.has(fld.key))
                        .map((fld) => ({
                          value: fld.key,
                          label: fieldDisplayLabel(fld),
                        })),
                    ]}
                    onChange={(selected: string) => {
                      const totalColumn = selected
                        .startsWith("total:")
                        ? value.bands.flatMap((b) => b.elements)
                            .flatMap((e) => e.table?.columns ?? [])
                            .find((c) => c.key
                              === selected.slice(6))
                        : undefined;
                      patchPrimary({
                        spi: {
                          key: primary.spi?.key
                            ?? "amount-words-vi",
                          version: primary.spi?.version ?? 1,
                          properties: {
                            ...primary.spi?.properties,
                            field: totalColumn
                              ? totalColumn.key : selected,
                            expression: totalColumn
                              ? amountWordsTotalExpression(
                                  totalColumn)
                              : undefined,
                          },
                        },
                      });
                    }} />
                ))}
                {propRow(t('reportDesigner.amountWordsFactor'), (
                  <Input size="small" className="rd-grow"
                    disabled={locked} inputMode="decimal"
                    aria-label={t('reportDesigner.amountWordsFactor')}
                    placeholder="1"
                    key={`${primary.key}:${
                      primary.spi?.properties?.factor ?? ""}`}
                    defaultValue={typeof primary.spi?.properties?.factor
                        === "number"
                      ? String(primary.spi.properties.factor)
                          .replace(".", ",")
                      : ""}
                    onBlur={(e) => {
                      const raw = e.target.value.trim()
                        .replace(",", ".");
                      const factor = raw === "" ? undefined
                        : Number(raw);
                      if (factor !== undefined
                          && (!Number.isFinite(factor)
                            || factor === 0)) return;
                      patchPrimary({
                        spi: {
                          key: primary.spi?.key
                            ?? "amount-words-vi",
                          version: primary.spi?.version ?? 1,
                          properties: {
                            ...primary.spi?.properties,
                            factor,
                          },
                        },
                      }, `spi-factor:${primary.key}`);
                    }}
                    onPressEnter={(e) => e.currentTarget.blur()} />
                ))}
                {propRow(t('reportDesigner.amountWordsSuffixLabel'), (
                  <Input size="small" className="rd-grow"
                    disabled={locked}
                    aria-label={t('reportDesigner.amountWordsSuffixLabel')}
                    value={typeof primary.spi?.properties?.suffix === "string"
                      ? primary.spi.properties.suffix : ""}
                    onChange={(e) => patchPrimary({
                      spi: { key: primary.spi?.key ?? "amount-words-vi",
                        version: primary.spi?.version ?? 1,
                        properties: { ...primary.spi?.properties,
                          suffix: e.target.value } },
                    }, `spi-suffix:${primary.key}`)} />
                ))}
              </>
            )}
            {primary.type === "QR_CODE" && propRow(
              t('reportDesigner.qrFreeValue'), (
              <Input size="small" className="rd-grow" disabled={locked}
                maxLength={REPORT_LIMITS.qrValueMaxLength}
                aria-label={t('reportDesigner.qrFreeValue')}
                placeholder={t('reportDesigner.qrFreeValuePlaceholder')}
                value={primary.expression?.kind === "LITERAL"
                  ? String(primary.expression.value ?? "") : ""}
                onChange={(e) => patchPrimary({
                  expression: e.target.value
                    ? { kind: "LITERAL" as const, value: e.target.value }
                    : undefined,
                }, `qr-value:${primary.key}`)} />
            ))}
            {primary.type === "BARCODE" && (
              <>
                {propRow(t('reportDesigner.barcodeFreeValue'), (
                  <Input size="small" className="rd-grow" disabled={locked}
                    maxLength={barcodeLiteralMaxLength(
                      primary.barcode?.symbology)}
                    aria-label={t('reportDesigner.barcodeFreeValue')}
                    placeholder={t('reportDesigner.barcodeFreeValuePlaceholder')}
                    value={primary.expression?.kind === "LITERAL"
                      ? String(primary.expression.value ?? "") : ""}
                    onChange={(e) => patchPrimary({
                      expression: e.target.value
                        ? { kind: "LITERAL" as const, value: e.target.value }
                        : undefined,
                    }, `barcode-value:${primary.key}`)} />
                ))}
                {propRow(t('reportDesigner.barcodeSymbology'), (
                  <Select size="small" className="rd-grow" disabled={locked}
                    value={primary.barcode?.symbology ?? "CODE128"}
                    options={BARCODE_SYMBOLOGIES.map((x) => ({
                      value: x, label: BARCODE_SYMBOLOGY_LABELS[x],
                    }))}
                    onChange={(symbology) => patchPrimary({
                      barcode: mergeBag(primary.barcode, {
                        symbology,
                        showText: primary.barcode?.showText ?? true,
                      }),
                      ...(primary.expression?.kind === "LITERAL"
                        ? { expression: { kind: "LITERAL" as const,
                            value: clampLength(
                              String(primary.expression.value ?? ""),
                              barcodeLiteralMaxLength(symbology)) } }
                        : {}),
                    })} />
                ))}
                <label className="rd-switch-row">
                  <span>{t('reportDesigner.showTextUnderBarcode')}</span>
                  <Switch size="small" disabled={locked} aria-label={t('reportDesigner.showTextUnderBarcode')} title={t('reportDesigner.showTextUnderBarcode')}
                    checked={primary.barcode?.showText ?? true}
                    onChange={(showText) => patchPrimary({
                      barcode: mergeBag(primary.barcode, {
                        symbology: primary.barcode?.symbology ?? "CODE128",
                        showText,
                      }),
                    })} />
                </label>
              </>
            )}
            {primary.type === "CHECKBOX" && propRow(t('reportDesigner.label'), (
              <Input size="small" className="rd-grow" disabled={locked}
                maxLength={REPORT_LIMITS.checkboxLabelMaxLength}
                value={primary.checkbox?.label ?? ""}
                onChange={(e) => patchPrimary({
                  checkbox: mergeBag(primary.checkbox,
                    { label: e.target.value }),
                  text: undefined,
                })} />
            ))}
            {primary.type === "GAUGE" && (
              <>
                {propRow(t('reportDesigner.label'), (
                  <Input size="small" className="rd-grow" disabled={locked}
                    maxLength={REPORT_LIMITS.gaugeLabelMaxLength}
                    aria-label={t('reportDesigner.gaugeLabelAria')}
                    value={primary.gauge?.label ?? ""}
                    onChange={(e) => patchPrimary({
                      gauge: mergeBag(primary.gauge, {
                        min: primary.gauge?.min ?? 0,
                        max: primary.gauge?.max ?? 100,
                        label: e.target.value }),
                    })} />
                ))}
                {propRow(t('reportDesigner.minimum'), (
                  <InputNumber size="small" className="rd-grow"
                    disabled={locked} value={primary.gauge?.min ?? 0}
                    max={(primary.gauge?.max ?? 100) - 1}
                    onChange={(v) => patchPrimary({
                      gauge: mergeBag(primary.gauge, {
                        min: clampGaugeMin(v ?? 0,
                          primary.gauge?.max ?? 100),
                        max: primary.gauge?.max ?? 100 }),
                    })} />
                ))}
                {propRow(t('reportDesigner.maximum'), (
                  <InputNumber size="small" className="rd-grow"
                    disabled={locked} value={primary.gauge?.max ?? 100}
                    min={(primary.gauge?.min ?? 0) + 1}
                    onChange={(v) => patchPrimary({
                      gauge: mergeBag(primary.gauge, {
                        min: primary.gauge?.min ?? 0,
                        max: clampGaugeMax(v ?? 100,
                          primary.gauge?.min ?? 0) }),
                    })} />
                ))}
              </>
            )}
            {primary.type === "CHART" && (
              <>
                {propRow(t('reportDesigner.chartType'), (
                  <Select size="small" className="rd-grow" disabled={locked}
                    value={primary.chart?.chartType ?? "COLUMN"}
                    options={CHART_TYPES.map((x) => ({
                      value: x, label: CHART_TYPE_LABEL[x] ?? x,
                    }))}
                    onChange={(chartType) => patchPrimary({
                      chart: withChartType(primary.chart, chartType),
                    })} />
                ))}
                {propRow(t('reportDesigner.title'), (
                  <Input size="small" className="rd-grow" disabled={locked}
                    maxLength={REPORT_LIMITS.chartTitleMaxLength}
                    value={primary.chart?.title ?? ""}
                    onChange={(e) => patchPrimary({
                      chart: {
                        chartType: primary.chart?.chartType ?? "COLUMN",
                        ...primary.chart, title: e.target.value,
                      },
                    })} />
                ))}
                {propRow(t('reportDesigner.chartTitleAlign'), (
                  <Select size="small" className="rd-grow" disabled={locked}
                    aria-label={t('reportDesigner.chartTitleAlign')}
                    value={primary.chart?.titleAlign ?? "CENTER"}
                    onChange={(titleAlign) => patchPrimary({
                      chart: {
                        chartType: primary.chart?.chartType ?? "COLUMN",
                        ...primary.chart,
                        titleAlign: titleAlign as
                          "LEFT" | "CENTER" | "RIGHT",
                      },
                    })}
                    options={[
                      { value: "LEFT",
                        label: t('reportDesigner.alignLeft') },
                      { value: "CENTER",
                        label: t('reportDesigner.alignCenter') },
                      { value: "RIGHT",
                        label: t('reportDesigner.alignRight') },
                    ]} />
                ))}
                {expressionRow(primary.chart?.chartType === "SCATTER"
                    ? t('reportDesigner.chartAxisX')
                    : primary.chart?.chartType === "TIME_SERIES"
                      ? t('reportDesigner.chartDateAxis')
                      : primary.chart?.chartType === "GANTT"
                        ? t('reportDesigner.chartTask')
                        : t('reportDesigner.groupBy'),
                  primary.chart?.categoryExpression,
                  (expr) => patchPrimary({
                    chart: {
                      chartType: primary.chart?.chartType ?? "COLUMN",
                      ...primary.chart, categoryExpression: expr,
                    },
                  }))}
                {primary.chart?.chartType === "GANTT" ? (<>
                  {expressionRow(t('reportDesigner.chartStart'),
                    primary.chart?.startExpression,
                    (expr) => patchPrimary({
                      chart: {
                        chartType: "GANTT", ...primary.chart,
                        startExpression: expr,
                      },
                    }))}
                  {expressionRow(t('reportDesigner.chartEnd'),
                    primary.chart?.endExpression,
                    (expr) => patchPrimary({
                      chart: {
                        chartType: "GANTT", ...primary.chart,
                        endExpression: expr,
                      },
                    }))}
                  {expressionRow(t('reportDesigner.chartProgress'),
                    primary.chart?.progressExpression,
                    (expr) => patchPrimary({
                      chart: {
                        chartType: "GANTT", ...primary.chart,
                        progressExpression: expr,
                      },
                    }))}
                </>) : expressionRow(
                  primary.chart?.chartType === "SCATTER"
                    ? t('reportDesigner.chartAxisY')
                    : t('reportDesigner.value'),
                  primary.chart?.valueExpression,
                  (expr) => patchPrimary({
                    chart: {
                      chartType: primary.chart?.chartType ?? "COLUMN",
                      ...primary.chart, valueExpression: expr,
                    },
                  }))}
                {/* R6 tasks-first: series is dependent — shown
                    only once added, so Basic stays <=7 controls. */}
                {primary.chart?.seriesExpression
                  ? expressionRow(t('reportDesigner.chartSeries'),
                      primary.chart.seriesExpression,
                      (expr) => patchPrimary({
                        chart: {
                          chartType: primary.chart?.chartType
                            ?? "COLUMN",
                          ...primary.chart, seriesExpression: expr,
                        },
                      }))
                  : (
                    <div className="rd-inline rd-prop-actions">
                      <Button size="small" disabled={locked
                          || !firstFieldKeyOfTypes(
                            value.dataset.fields, ["STRING"])}
                        icon={<PlusOutlined aria-hidden />}
                        onClick={() => patchPrimary({
                          chart: {
                            chartType: primary.chart?.chartType
                              ?? "COLUMN",
                            ...primary.chart,
                            seriesExpression: { kind: "FIELD",
                              ref: firstFieldKeyOfTypes(
                                value.dataset.fields, ["STRING"])! },
                          },
                        })}>
                        {t('reportDesigner.chartAddSeries')}
                      </Button>
                    </div>
                  )}
              </>
            )}
            {primary.type === "SPARKLINE" && (
              <>
                {expressionRow(t('reportDesigner.groupBy'),
                  primary.sparkline?.categoryExpression,
                  (expr) => patchPrimary({
                    sparkline: { ...primary.sparkline,
                      categoryExpression: expr },
                  }))}
                {expressionRow(t('reportDesigner.value'),
                  primary.sparkline?.valueExpression,
                  (expr) => patchPrimary({
                    sparkline: { ...primary.sparkline,
                      valueExpression: expr },
                  }))}
              </>
            )}
            {primary.type === "MATRIX" && (
              <>
                {propRow(t('reportDesigner.rowField'), (
                  <Select size="small" className="rd-grow" showSearch
                    disabled={locked}
                    value={primary.matrix?.rowField || undefined}
                    placeholder={t('reportDesigner.chooseField')}
                    options={excludeUsedOptions(
                      value.dataset.fields.map((f) => ({
                        value: f.key, label: fieldDisplayLabel(f),
                      })), [primary.matrix?.colField ?? ""],
                      primary.matrix?.rowField)}
                    onChange={(rowField) => patchPrimary({
                      matrix: mergeBag(primary.matrix, { rowField }),
                    })} />
                ))}
                {propRow(t('reportDesigner.columnField'), (
                  <Select size="small" className="rd-grow" showSearch
                    disabled={locked}
                    value={primary.matrix?.colField || undefined}
                    placeholder={t('reportDesigner.chooseField')}
                    options={excludeUsedOptions(
                      value.dataset.fields.map((f) => ({
                        value: f.key, label: fieldDisplayLabel(f),
                      })), [primary.matrix?.rowField ?? ""],
                      primary.matrix?.colField)}
                    onChange={(colField) => patchPrimary({
                      matrix: mergeBag(primary.matrix, { colField }),
                    })} />
                ))}
                {propRow(t('reportDesigner.aggregation'), (
                  <Select size="small" className="rd-grow" disabled={locked}
                    value={primary.matrix?.aggregation ?? "SUM"}
                    options={MATRIX_AGGREGATIONS.map((x) => ({
                      value: x, label: AGGREGATION_LABEL[x] ?? x,
                    }))}
                    onChange={(aggregation) => patchPrimary({
                      matrix: mergeBag(primary.matrix, { aggregation }),
                    })} />
                ))}
                {expressionRow(t('reportDesigner.value'),
                  primary.matrix?.valueExpression,
                  (expr) => patchPrimary({
                    matrix: mergeBag(primary.matrix,
                      { valueExpression: expr }),
                  }))}
              </>
            )}
            {primary.type === "CROSSTAB" && (
              <>
                {propRow(t('reportDesigner.rowField'), (
                  <Select size="small" className="rd-grow" showSearch
                    disabled={locked} aria-label={t('reportDesigner.crosstabRowFieldAria')}
                    value={primary.crosstab?.rowField || undefined}
                    placeholder={t('reportDesigner.chooseField')}
                    options={excludeUsedOptions(
                      value.dataset.fields.map((f) => ({
                        value: f.key, label: fieldDisplayLabel(f) })),
                      [primary.crosstab?.columnField ?? "",
                        ...(primary.crosstab?.aggregation === "COUNT"
                          ? [] : [primary.crosstab?.measureField ?? ""])],
                      primary.crosstab?.rowField)}
                    onChange={(rowField) => patchPrimary({
                      crosstab: mergeBag(primary.crosstab, { rowField }),
                    })} />
                ))}
                {propRow(t('reportDesigner.columnField'), (
                  <Select size="small" className="rd-grow" showSearch
                    disabled={locked} aria-label={t('reportDesigner.crosstabColumnFieldAria')}
                    value={primary.crosstab?.columnField || undefined}
                    placeholder={t('reportDesigner.chooseField')}
                    options={excludeUsedOptions(
                      value.dataset.fields.map((f) => ({
                        value: f.key, label: fieldDisplayLabel(f) })),
                      [primary.crosstab?.rowField ?? "",
                        ...(primary.crosstab?.aggregation === "COUNT"
                          ? [] : [primary.crosstab?.measureField ?? ""])],
                      primary.crosstab?.columnField)}
                    onChange={(columnField) => patchPrimary({
                      crosstab: mergeBag(primary.crosstab,
                        { columnField }),
                    })} />
                ))}
                {propRow(t('reportDesigner.measureField'), (
                  <Select size="small" className="rd-grow" showSearch
                    disabled={locked} aria-label={t('reportDesigner.crosstabMeasureFieldAria')}
                    value={primary.crosstab?.measureField || undefined}
                    placeholder={t('reportDesigner.chooseNumberField')}
                    options={excludeUsedOptions(
                      value.dataset.fields
                        .filter((f) => f.type === "NUMBER"
                          || f.type === "MONEY")
                        .map((f) => ({ value: f.key,
                          label: fieldDisplayLabel(f) })),
                      primary.crosstab?.aggregation === "COUNT" ? []
                        : [primary.crosstab?.rowField ?? "",
                            primary.crosstab?.columnField ?? ""],
                      primary.crosstab?.measureField)}
                    onChange={(measureField) => patchPrimary({
                      crosstab: mergeBag(primary.crosstab,
                        { measureField }),
                    })} />
                ))}
                {propRow(t('reportDesigner.aggregation'), (
                  <Select size="small" className="rd-grow" disabled={locked}
                    aria-label={t('reportDesigner.crosstabAggregationAria')}
                    value={primary.crosstab?.aggregation ?? "SUM"}
                    options={CROSSTAB_AGGREGATIONS.map((x) => ({
                      value: x, label: AGGREGATION_LABEL[x] ?? x }))}
                    onChange={(aggregation) => patchPrimary({
                      crosstab: mergeBag(primary.crosstab,
                        { aggregation }),
                    })} />
                ))}
                {propRow(t('reportDesigner.rowLabel'), (
                  <Input size="small" className="rd-grow" disabled={locked}
                    maxLength={REPORT_LIMITS.crosstabRowLabelMaxLength}
                    aria-label={t('reportDesigner.crosstabRowLabelAria')}
                    value={primary.crosstab?.rowLabel ?? ""}
                    onChange={(e) => patchPrimary({
                      crosstab: mergeBag(primary.crosstab,
                        { rowLabel: e.target.value }),
                    })} />
                ))}
                <label className="rd-switch-row">
                  <span>{t('reportDesigner.showTotals')}</span>
                  <Switch size="small" disabled={locked}
                    aria-label={t('reportDesigner.showCrosstabTotals')}
                    checked={primary.crosstab?.showTotals !== false}
                    onChange={(showTotals) => patchPrimary({
                      crosstab: mergeBag(primary.crosstab,
                        { showTotals }),
                    })} />
                </label>
              </>
            )}
            {primary.type === "MAP" && (
              <>
                {propRow(t('reportDesigner.mode'), (
                  <Segmented size="small" block disabled={locked}
                    aria-label={t('reportDesigner.mapMode')}
                    value={primary.map?.regionField ? "REGION" : "POINT"}
                    onChange={(mode) => patchPrimary({
                      map: mode === "REGION"
                        ? { regionField: value.dataset.fields
                              .find((f) => f.type === "STRING")?.key ?? "",
                            valueField: value.dataset.fields
                              .find((f) => f.type === "NUMBER"
                                || f.type === "MONEY")?.key,
                            aggregation: "SUM" }
                        : { latitudeField: value.dataset.fields
                              .filter((f) => f.type === "NUMBER" || f.type === "MONEY")[0]?.key ?? "",
                            longitudeField: value.dataset.fields
                              .filter((f) => f.type === "NUMBER" || f.type === "MONEY")[1]?.key ?? "" },
                    })}
                    options={[
                      { value: "POINT", label: t('reportDesigner.coordinates') },
                      { value: "REGION", label: t('reportDesigner.region') },
                    ]} />
                ))}
                {primary.map?.regionField !== undefined
                  && primary.map?.latitudeField === undefined ? (
                  <>
                    {propRow(t('reportDesigner.regionField'), (
                      <Select size="small" className="rd-grow" showSearch
                        disabled={locked} aria-label={t('reportDesigner.regionField')}
                        value={primary.map?.regionField || undefined}
                        placeholder={t('reportDesigner.chooseField')}
                        options={value.dataset.fields.map((f) => ({
                          value: f.key, label: fieldDisplayLabel(f) }))}
                        onChange={(regionField) => patchPrimary({
                          map: mergeBag(primary.map, { regionField }) })} />
                    ))}
                    {propRow(t('reportDesigner.valueField'), (
                      <Select size="small" className="rd-grow" showSearch
                        allowClear disabled={locked}
                        aria-label={t('reportDesigner.mapValueFieldAria')}
                        value={primary.map?.valueField || undefined}
                        placeholder={t('reportDesigner.noValue')}
                        options={value.dataset.fields
                          .filter((f) => f.type === "NUMBER"
                            || f.type === "MONEY")
                          .map((f) => ({ value: f.key, label: fieldDisplayLabel(f) }))}
                        onChange={(valueField) => patchPrimary({
                          map: mergeBag(primary.map, { valueField }) })} />
                    ))}
                    {propRow(t('reportDesigner.aggregation'), (
                      <Select size="small" className="rd-grow"
                        disabled={locked} aria-label={t('reportDesigner.mapAggregationAria')}
                        value={primary.map?.aggregation ?? "SUM"}
                        options={[
                          { value: "SUM", label: t('reportDesigner.total') },
                          { value: "COUNT", label: t('reportDesigner.count') },
                        ]}
                        onChange={(aggregation) => patchPrimary({
                          map: mergeBag(primary.map, { aggregation }) })} />
                    ))}
                  </>
                ) : (
                  <>
                    {propRow(t('reportDesigner.latitude'), (
                      <Select size="small" className="rd-grow" showSearch
                        disabled={locked} aria-label={t('reportDesigner.latitudeField')}
                        value={primary.map?.latitudeField || undefined}
                        placeholder={t('reportDesigner.chooseNumberField')}
                        options={excludeUsedOptions(
                          value.dataset.fields
                            .filter((f) => f.type === "NUMBER"
                              || f.type === "MONEY")
                            .map((f) => ({ value: f.key,
                              label: fieldDisplayLabel(f) })),
                          [primary.map?.longitudeField ?? ""],
                          primary.map?.latitudeField)}
                        onChange={(latitudeField) => patchPrimary({
                          map: mergeBag(primary.map, { latitudeField }) })} />
                    ))}
                    {propRow(t('reportDesigner.longitude'), (
                      <Select size="small" className="rd-grow" showSearch
                        disabled={locked} aria-label={t('reportDesigner.longitudeField')}
                        value={primary.map?.longitudeField || undefined}
                        placeholder={t('reportDesigner.chooseNumberField')}
                        options={excludeUsedOptions(
                          value.dataset.fields
                            .filter((f) => f.type === "NUMBER"
                              || f.type === "MONEY")
                            .map((f) => ({ value: f.key,
                              label: fieldDisplayLabel(f) })),
                          [primary.map?.latitudeField ?? ""],
                          primary.map?.longitudeField)}
                        onChange={(longitudeField) => patchPrimary({
                          map: mergeBag(primary.map, { longitudeField }) })} />
                    ))}
                    {propRow(t('reportDesigner.pointLabel'), (
                      <Select size="small" className="rd-grow" showSearch
                        allowClear disabled={locked} aria-label={t('reportDesigner.pointLabel')}
                        value={primary.map?.labelField || undefined}
                        placeholder={t('reportDesigner.noLabel')}
                        options={value.dataset.fields.map((f) => ({
                          value: f.key, label: fieldDisplayLabel(f) }))}
                        onChange={(labelField) => patchPrimary({
                          map: mergeBag(primary.map, { labelField }) })} />
                    ))}
                  </>
                )}
              </>
            )}
            {primary.type === "TOC" && (
              <>
                {propRow(t('reportDesigner.maxLevel'), (
                  <InputNumber size="small" className="rd-grow"
                    min={REPORT_LIMITS.tocMaxLevel.min}
                    max={REPORT_LIMITS.tocMaxLevel.max} disabled={locked}
                    aria-label={t('reportDesigner.tocMaxLevelAria')}
                    value={primary.toc?.maxLevel ?? 3}
                    onChange={(v) => patchPrimary({
                      toc: mergeBag(primary.toc, { maxLevel: v ?? 3 }),
                    })} />
                ))}
                <div className="rd-prop-list">
                  {(primary.toc?.entries ?? []).map((entry, i) => (
                    <div key={i} className="rd-prop-list-row">
                      <Input size="small" className="rd-grow"
                        disabled={locked}
                        maxLength={REPORT_LIMITS.tocLabelMaxLength}
                        aria-label={t('reportDesigner.tocEntryN', [i + 1])}
                        value={entry.label}
                        onChange={(e) => patchPrimary({
                          toc: mergeBag(primary.toc, {
                            entries: (primary.toc?.entries ?? [])
                              .map((x, j) => j === i
                                ? { ...x, label: e.target.value } : x) }),
                        })} />
                      <Select size="small" disabled={locked}
                        aria-label={t('reportDesigner.tocEntryLevel', [i + 1])}
                        value={entry.level ?? 1}
                        options={[1, 2, 3].map((n) => ({
                          value: n, label: t('reportDesigner.levelN', [n]) }))}
                        onChange={(level) => patchPrimary({
                          toc: mergeBag(primary.toc, {
                            entries: (primary.toc?.entries ?? [])
                              .map((x, j) => j === i
                                ? { ...x, level: level as 1 | 2 | 3 } : x) }),
                        })} />
                      <Select size="small" allowClear showSearch
                        disabled={locked} className="rd-grow"
                        aria-label={t('reportDesigner.tocAnchor')}
                        placeholder={t('reportDesigner.tocNoAnchor')}
                        value={entry.anchorKey || undefined}
                        options={value.bands.flatMap((band) =>
                          band.elements)
                          .filter((el) => el.key !== primary.key)
                          .map((el) => ({ value: el.key,
                            label: elementDisplayName(value, el) }))}
                        onChange={(anchorKey) => patchPrimary({
                          toc: mergeBag(primary.toc, {
                            entries: (primary.toc?.entries ?? [])
                              .map((x, j) => j === i
                                ? { ...x, anchorKey } : x) }),
                        })} />
                      <Button size="small" type="text" danger
                        disabled={locked || !canRemove(
                          (primary.toc?.entries ?? []).length,
                          REPORT_LIMITS.tocEntries.min)}
                        aria-label={t('reportDesigner.removeTocEntryN', [i + 1])}
                        icon={<DeleteOutlined aria-hidden />}
                        onClick={() => patchPrimary({
                          toc: mergeBag(primary.toc, {
                            entries: (primary.toc?.entries ?? [])
                              .filter((_x, j) => j !== i) }),
                        })} />
                    </div>
                  ))}
                  <Button size="small" disabled={locked || !canAdd(
                      (primary.toc?.entries ?? []).length,
                      REPORT_LIMITS.tocEntries.max)}
                    icon={<PlusOutlined aria-hidden />}
                    onClick={() => patchPrimary({
                      toc: mergeBag(primary.toc, {
                        entries: [...(primary.toc?.entries ?? []),
                          { label: clampLength(
                              t('reportDesigner.newTocEntry'),
                              REPORT_LIMITS.tocLabelMaxLength),
                            level: 1 }] }),
                    })}>
                    {t('reportDesigner.addTocEntry')}
                  </Button>
                </div>
              </>
            )}
            {primary.type === "SUBREPORT" && (
              <>
                {propRow(t('reportDesigner.subreportLabel'), subreportOptions.length > 0 || subreportOptionsLoading ? (
                  <Select size="small" className="rd-grow" showSearch
                    optionFilterProp="label"
                    loading={subreportOptionsLoading}
                    notFoundContent={subreportOptionsLoading
                      ? t('reportDesigner.subreportLoading')
                      : undefined}
                    disabled={locked} aria-label={t('reportDesigner.chooseSubreport')}
                    value={primary.subreport?.placeholder ? undefined
                      : primary.subreport?.reportKey || undefined}
                    placeholder={t('reportDesigner.choosePublishedReport')}
                    options={subreportOptions
                      .filter((o) => o.key !== value.key)
                      .map((o) => ({ value: o.key, label: o.label }))}
                    onChange={(reportKey) => {
                      const known = subreportOptions
                        .find((o) => o.key === reportKey)?.parameters;
                      const apply = (params:
                        { key: string; label: string }[]) =>
                        patchPrimary({ subreport: { reportKey,
                          parameters: params.slice(0,
                            REPORT_LIMITS.subreportParametersMax)
                            .map((p) => ({
                            key: p.key,
                            expression: { kind: "LITERAL" as const,
                              value: "" } })) } });
                      apply(known ?? []);
                      if (!known && onLoadSubreportParameters) {
                        void onLoadSubreportParameters(reportKey)
                          .then(apply).catch(() => undefined);
                      }
                    }} />
                ) : (
                  <span className="rd-muted">
                    {t('reportDesigner.noPublishedSubreport')}
                  </span>
                ))}
                <div className="rd-prop-list">
                  {(primary.subreport?.parameters ?? []).map((param, i) => (
                    <div key={i} className="rd-prop-list-row">
                      <Select size="small" className="rd-grow" showSearch
                        disabled={locked}
                        aria-label={t('reportDesigner.chooseSubParam')}
                        placeholder={t('reportDesigner.chooseSubParam')}
                        value={param.key || undefined}
                        options={excludeUsedOptions(
                          (subreportOptions.find((o) =>
                            o.key === primary.subreport?.reportKey)
                            ?.parameters ?? [])
                            .map((p) => ({ value: p.key,
                              label: p.label })),
                          (primary.subreport?.parameters ?? [])
                            .filter((_x, j) => j !== i)
                            .map((x) => x.key),
                          param.key)}
                        onChange={(key) => patchPrimary({
                          subreport: mergeBag(primary.subreport, {
                            parameters: (primary.subreport?.parameters ?? [])
                              .map((x, j) => j === i
                                ? { ...x, key } : x) }),
                        })} />
                      <span className="rd-expr-chip"
                        title={expressionLabel(value, param.expression)}>
                        {expressionLabel(value, param.expression)}
                      </span>
                      {fxButton(t('reportDesigner.editSubParamValue'),
                        param.expression, (expr) => patchPrimary({
                          subreport: mergeBag(primary.subreport, {
                            parameters: (primary.subreport?.parameters ?? [])
                              .map((x, j) => j === i
                                ? { ...x, expression: expr } : x) }),
                        }))}
                      <Button size="small" type="text" danger
                        disabled={locked}
                        aria-label={t('reportDesigner.removeSubParamN', [i + 1])}
                        icon={<DeleteOutlined aria-hidden />}
                        onClick={() => patchPrimary({
                          subreport: mergeBag(primary.subreport, {
                            parameters: (primary.subreport?.parameters ?? [])
                              .filter((_x, j) => j !== i) }),
                        })} />
                    </div>
                  ))}
                  <Button size="small" disabled={locked
                      || !canAdd(
                        (primary.subreport?.parameters ?? []).length,
                        REPORT_LIMITS.subreportParametersMax)
                      || !(subreportOptions.find((o) =>
                        o.key === primary.subreport?.reportKey)
                        ?.parameters ?? []).some((p) =>
                          !(primary.subreport?.parameters ?? [])
                            .some((x) => x.key === p.key))}
                    icon={<PlusOutlined aria-hidden />}
                    onClick={() => {
                      const next = (subreportOptions.find((o) =>
                        o.key === primary.subreport?.reportKey)
                        ?.parameters ?? []).find((p) =>
                          !(primary.subreport?.parameters ?? [])
                            .some((x) => x.key === p.key));
                      if (!next) return;
                      patchPrimary({
                        subreport: mergeBag(primary.subreport, {
                          parameters: [
                            ...(primary.subreport?.parameters ?? []),
                            { key: next.key,
                              expression: { kind: "LITERAL" as const,
                                value: "" } }] }),
                      });
                    }}>
                    {t('reportDesigner.addParameter')}
                  </Button>
                </div>
              </>
            )}
            {primary.type === "CONTAINER" && (<>
              <p className="rd-muted">
                {t('reportDesigner.childElementCount', [primary.container?.children?.length ?? 0])}
              </p>
              <div className="rd-prop-list">
                {(primary.container?.children ?? []).map((child, i) => (
                  <div key={child.key}
                    data-container-child-row={child.key}
                    className={"rd-prop-list-row"
                      + (containerChild?.elementKey === primary.key
                        && containerChild.childKey === child.key
                        ? " child-selected" : "")}>
                    {child.type === "FIELD" ? (
                      <Select size="small" className="rd-grow" showSearch
                        disabled={locked}
                        aria-label={t('reportDesigner.childFieldN', [i + 1])}
                        value={child.expression?.ref}
                        options={value.dataset.fields.map((f) => ({
                          value: f.key, label: fieldDisplayLabel(f) }))}
                        onChange={(ref) => patchPrimary({
                          container: mergeBag(primary.container, {
                            children:
                            (primary.container?.children ?? [])
                              .map((x, j) => j === i
                                ? { ...x, expression:
                                    { kind: "FIELD" as const, ref } }
                                : x) }),
                        })} />
                    ) : (
                      <Input size="small" className="rd-grow"
                        disabled={locked}
                        maxLength={
                          REPORT_LIMITS.containerChildTextMaxLength}
                        aria-label={t('reportDesigner.childContentN', [i + 1])}
                        value={child.text ?? ""}
                        onChange={(e) => patchPrimary({
                          container: mergeBag(primary.container, {
                            children:
                            (primary.container?.children ?? [])
                              .map((x, j) => j === i
                                ? { ...x, text: e.target.value } : x) }),
                        })} />
                    )}
                    <Button size="small" type="text" disabled={locked || i === 0}
                      aria-label={t('reportDesigner.moveChildUp')}
                      icon={<ArrowUpOutlined aria-hidden />}
                      onClick={() => {
                        const children = [...(primary.container?.children ?? [])];
                        [children[i - 1], children[i]] =
                          [children[i], children[i - 1]];
                        patchPrimary({ container: mergeBag(primary.container,
                          { children }) });
                      }} />
                    <Button size="small" type="text"
                      disabled={locked
                        || i >= (primary.container?.children?.length ?? 0) - 1}
                      aria-label={t('reportDesigner.moveChildDown')}
                      icon={<ArrowDownOutlined aria-hidden />}
                      onClick={() => {
                        const children = [...(primary.container?.children ?? [])];
                        [children[i + 1], children[i]] =
                          [children[i], children[i + 1]];
                        patchPrimary({ container: mergeBag(primary.container,
                          { children }) });
                      }} />
                    {(["x", "y", "width", "height"] as const).map((dim) => (
                      <InputNumber key={dim} size="small" min={0}
                        max={containerChildGeometryMax(dim, {
                          x: child.x.value, y: child.y.value,
                          width: child.width.value,
                          height: child.height.value,
                        }, { width: primary.width.value,
                          height: primary.height.value })}
                        style={{ width: 58 }} disabled={locked}
                        aria-label={`${dim} ${i + 1}`}
                        value={child[dim]?.value ?? 0}
                        onChange={(v) => patchPrimary({
                          container: mergeBag(primary.container, {
                            children:
                            (primary.container?.children ?? [])
                              .map((x, j) => j === i
                                ? { ...x, [dim]: mm(
                                    clampContainerChildGeometry(dim,
                                      v ?? 0, {
                                        x: child.x.value,
                                        y: child.y.value,
                                        width: child.width.value,
                                        height: child.height.value,
                                      }, { width: primary.width.value,
                                        height: primary.height.value })) }
                                : x) }),
                        })} />
                    ))}
                    <Button size="small" type="text" danger
                      disabled={locked || !canRemove(
                        (primary.container?.children ?? []).length,
                        REPORT_LIMITS.containerChildren.min)}
                      aria-label={t('reportDesigner.removeChildN', [i + 1])}
                      icon={<DeleteOutlined aria-hidden />}
                      onClick={() => patchPrimary({
                        container: mergeBag(primary.container, {
                          children:
                          (primary.container?.children ?? [])
                            .filter((_x, j) => j !== i) }),
                      })} />
                  </div>
                ))}
                <div className="rd-inline rd-prop-actions">
                  <Button size="small" disabled={locked || !canAdd(
                      (primary.container?.children ?? []).length,
                      REPORT_LIMITS.containerChildren.max)}
                    icon={<PlusOutlined aria-hidden />}
                    onClick={() => {
                      const children = primary.container?.children ?? [];
                      patchPrimary({ container: mergeBag(
                        primary.container, { children: [...children, {
                        // Unique in the whole definition, not only
                        // among siblings: another container may
                        // already hold childN (B2 duplicate identity).
                        key: uniqueKey(value, `child${children.length + 1}`),
                        type: "TEXT" as const,
                        text: t('reportDesigner.content'), x: mm(4),
                        y: mm(4 + children.length * 9),
                        width: mm(80), height: mm(8),
                      }] }) });
                    }}>
                    {t('reportDesigner.addLabel')}
                  </Button>
                  <Button size="small" disabled={locked || !canAdd(
                      (primary.container?.children ?? []).length,
                      REPORT_LIMITS.containerChildren.max)
                      || value.dataset.fields.length === 0}
                    icon={<PlusOutlined aria-hidden />}
                    onClick={() => {
                      const children = primary.container?.children ?? [];
                      patchPrimary({ container: mergeBag(
                        primary.container, { children: [...children, {
                        key: uniqueKey(value, `child${children.length + 1}`),
                        type: "FIELD" as const,
                        expression: { kind: "FIELD" as const,
                          ref: value.dataset.fields[0].key },
                        x: mm(4), y: mm(4 + children.length * 9),
                        width: mm(80), height: mm(8),
                      }] }) });
                    }}>
                    {t('reportDesigner.addField')}
                  </Button>
                </div>
              </div>
            </>)}
            {primary.type === "PAGE_NUMBER" && propRow(t('reportDesigner.pageNumber'), (
              <Segmented size="small" block disabled={locked}
                aria-label={t('reportDesigner.pageNumberStyle')}
                value={primary.pageNumber?.mode ?? "CURRENT"}
                onChange={(mode) => patchPrimary({ pageNumber: {
                  mode: mode as "CURRENT" | "CURRENT_TOTAL",
                } })}
                options={[
                  { value: "CURRENT", label: t('reportDesigner.currentPage') },
                  { value: "CURRENT_TOTAL", label: t('reportDesigner.pageOfTotal') },
                ]} />
            ))}
            {primary.type === "LINE" && propRow(t('reportDesigner.direction'), (
              <Segmented size="small" block disabled={locked}
                aria-label={t('reportDesigner.lineDirection')}
                value={primary.direction ?? "HORIZONTAL"}
                onChange={(direction) => patchPrimary({
                  direction: direction as "HORIZONTAL" | "VERTICAL" })}
                options={[
                  { value: "HORIZONTAL", label: "Ngang" },
                  { value: "VERTICAL", label: t('reportDesigner.vertical') },
                ]} />
            ))}
            {primary.type === "SHAPE" && propRow(t('reportDesigner.shapeKind'), (
              <Select size="small" className="rd-grow" disabled={locked}
                aria-label={t('reportDesigner.shapeKind')}
                value={primary.shapeKind ?? "RECTANGLE"}
                options={[
                  { value: "RECTANGLE", label: t('reportDesigner.shapeRectangle') },
                  { value: "ROUNDED_RECTANGLE", label: t('reportDesigner.shapeRounded') },
                  { value: "ELLIPSE", label: "Elip" },
                ]}
                onChange={(shapeKind) => patchPrimary({ shapeKind })} />
            ))}
            {primary.type === "QR_CODE" && (
              <label className="rd-switch-row">
                <span>{t('reportDesigner.showCodeText')}</span>
                <Switch size="small" disabled={locked}
                  aria-label={t('reportDesigner.showQrText')}
                  checked={primary.barcode?.showText ?? false}
                  onChange={(showText) => patchPrimary({
                    barcode: mergeBag(primary.barcode,
                      { symbology: "QR", showText }) })} />
              </label>
            )}
            {primary.type === "DATE_TIME" && propRow(t('reportDesigner.source'), (
              <Segmented size="small" block disabled={locked}
                aria-label={t('reportDesigner.dateTimeSource')}
                value={primary.expression ? "FIELD" : "NOW"}
                onChange={(mode) => {
                  const ref = firstFieldKeyOfTypes(
                    value.dataset.fields, ["DATETIME", "DATE"]);
                  if (mode !== "NOW" && !ref) return;
                  patchPrimary({
                    expression: mode === "NOW" ? undefined
                      : { kind: "FIELD", ref: ref! },
                  });
                }}
                options={[
                  { value: "NOW", label: t('reportDesigner.printTime') },
                  { value: "FIELD",
                    disabled: !firstFieldKeyOfTypes(
                      value.dataset.fields, ["DATETIME", "DATE"]),
                    label: t('reportDesigner.dataField') },
                ]} />
            ))}
            {primary.type === "SIGNATURE"
              && expressionRow(t('reportDesigner.signerName'), primary.expression,
                (expr) => patchPrimary({ expression: expr }))}
            {TEXT_BEARING_TYPES.includes(primary.type)
              && basicTextRows}
      </PropSection>
      {displaySectionApplies(primary.type) && (
      <PropSection id="display" searching={searching} query={propQuery} mode={propMode}
        title={t('reportDesigner.display')}>
            {(primary.styleKey || primary.format) && (
              <div className="rd-inline rd-prop-actions">
                <span data-ui-gate-prop-section-reset="">
                  {resetButton(t('reportDesigner.resetAllFormatting'), () => {
                    emit(resetElementStyle(value, primaryRef.bandKey,
                      primaryRef.elementKey));
                    patchPrimary({ format: undefined });
                  }, t('reportDesigner.resetAll'))}
                </span>
              </div>
            )}
            {primary.type === "FIELD" && boundField
              && formatOptions.length > 1 && (
              <div className="rd-format-preview" aria-live="polite"
                data-ui-gate-prop-format-preview="">
                <span>{t('reportDesigner.example')}</span>
                <strong>{formatPreview}</strong>
              </div>
            )}
            {TEXT_BEARING_TYPES.includes(primary.type) && (<>
            {propRow(t('reportDesigner.textStyleGroup'), (
              <span className="rd-composite">
                {miniToggle(t('reportDesigner.underline'),
                  <UnderlineOutlined aria-hidden />,
                  !!primaryStyle?.underline,
                  () => patchStyle({
                    underline: !primaryStyle?.underline }))}
                {miniToggle(t("reportPanels.gapStrikethrough"),
                  <StrikethroughOutlined aria-hidden />,
                  !!primaryStyle?.strikethrough,
                  () => patchStyle({
                    strikethrough: !primaryStyle?.strikethrough }))}
                {miniCaption(t('reportDesigner.lineSpacingShort'), (
                  <InputNumber size="small" className="rd-mini-num"
                    disabled={locked} min={0.8} max={3} step={0.1}
                    aria-label={t("reportPanels.gapLineSpacing")}
                    title={t("reportPanels.gapLineSpacing")}
                    value={primaryStyle?.lineSpacing ?? 1}
                    onChange={(v) => patchStyle({
                      lineSpacing: typeof v === "number"
                        ? v : undefined,
                    })} />
                ))}
              </span>
            ), undefined,
            { id: "text.underline",
              searchText: `${t('reportDesigner.underline')} `
                + `${t("reportPanels.gapStrikethrough")} `
                + t("reportPanels.gapLineSpacing"),
              changed: !!primaryStyle?.underline
                || !!primaryStyle?.strikethrough
                || (primaryStyle?.lineSpacing ?? 1) !== 1,
              menu: { onReset: (!!primaryStyle?.underline
                  || !!primaryStyle?.strikethrough
                  || (primaryStyle?.lineSpacing ?? 1) !== 1)
                ? () => patchStyle({ underline: false,
                    strikethrough: false,
                    lineSpacing: undefined })
                : undefined } })}
            </>)}
            {colorRow(t('reportDesigner.backgroundColor'),
              primaryStyle?.backgroundColor ?? "#ffffff",
              (hex) => patchStyle({ backgroundColor: hex }), "#ffffff")}
            {elementBorderRow}
      </PropSection>
      )}
      {primary.type === "CHART" && (<>
      <PropSection id="chart-legend" searching={searching} query={propQuery} mode={propMode}
        title={t('reportDesigner.chartLegend')}>
        {propRow(t('reportDesigner.chartShowLegend'), (
          <Switch size="small" disabled={locked}
            aria-label={t('reportDesigner.chartShowLegend')}
            checked={primary.chart?.showLegend
              ?? chartShowLegendDefault(primary.chart)}
            onChange={(showLegend) => patchPrimary({
              chart: { chartType: primary.chart?.chartType
                  ?? "COLUMN", ...primary.chart, showLegend },
            })} />
        ), undefined,
        { id: "chart.show-legend",
          changed: chartLegendShowChanged(primary.chart) })}
        {(primary.chart?.showLegend
          ?? chartShowLegendDefault(primary.chart))
          && propRow(t('reportDesigner.chartLegendPosition'), (
          <Select size="small" className="rd-grow" disabled={locked}
            aria-label={t('reportDesigner.chartLegendPosition')}
            value={primary.chart?.legendPosition ?? "BOTTOM"}
            onChange={(legendPosition) => patchPrimary({
              chart: { chartType: primary.chart?.chartType
                  ?? "COLUMN", ...primary.chart,
                legendPosition: legendPosition as
                  "TOP" | "BOTTOM" | "LEFT" | "RIGHT" },
            })}
            options={[
              { value: "TOP", label: t('reportDesigner.alignTop') },
              { value: "BOTTOM",
                label: t('reportDesigner.alignBottom') },
              { value: "LEFT", label: t('reportDesigner.alignLeft') },
              { value: "RIGHT",
                label: t('reportDesigner.alignRight') },
            ]} />
        ), undefined,
        { id: "chart.legend-position",
          changed: chartLegendPositionChanged(primary.chart) })}
      </PropSection>
      {chartHasAxisSection(primary.chart?.chartType) && (
      <PropSection id="chart-axis" searching={searching} query={propQuery} mode={propMode}
        title={t('reportDesigner.chartAxis')}>
        {propRow(t('reportDesigner.chartShowGridlines'), (
          <Switch size="small" disabled={locked}
            aria-label={t('reportDesigner.chartShowGridlines')}
            checked={primary.chart?.showGridlines ?? false}
            onChange={(showGridlines) => patchPrimary({
              chart: { chartType: primary.chart?.chartType
                  ?? "COLUMN", ...primary.chart, showGridlines },
            })} />
        ), undefined,
        { id: "chart.show-gridlines",
          changed: chartGridlinesChanged(primary.chart) })}
        {propRow(t('reportDesigner.chartCategoryAxisTitle'), (
          <Input size="small" className="rd-grow" disabled={locked}
            maxLength={REPORT_LIMITS.chartAxisTitleMaxLength}
            aria-label={t('reportDesigner.chartCategoryAxisTitle')}
            value={primary.chart?.categoryAxisTitle ?? ""}
            onChange={(e) => patchPrimary({
              chart: { chartType: primary.chart?.chartType
                  ?? "COLUMN", ...primary.chart,
                categoryAxisTitle: e.target.value || undefined },
            })} />
        ), undefined,
        { id: "chart.category-axis-title",
          changed: chartAxisTitleChanged(
            primary.chart?.categoryAxisTitle) })}
        {propRow(t('reportDesigner.chartCategoryLabelAngle'), (
          <Select size="small" className="rd-grow" disabled={locked}
            aria-label={t('reportDesigner.chartCategoryLabelAngle')}
            value={primary.chart?.categoryLabelAngle == null
              ? "AUTO" : String(primary.chart.categoryLabelAngle)}
            onChange={(v) => patchPrimary({
              chart: { chartType: primary.chart?.chartType
                  ?? "COLUMN", ...primary.chart,
                categoryLabelAngle: v === "AUTO"
                  ? undefined : Number(v) },
            })}
            options={[
              { value: "AUTO",
                label: t('reportDesigner.chartLabelAngleAuto') },
              { value: "0",
                label: t('reportDesigner.chartLabelAngle0') },
              { value: "45",
                label: t('reportDesigner.chartLabelAngle45') },
              { value: "90",
                label: t('reportDesigner.chartLabelAngle90') },
            ]} />
        ))}
        {propRow(t('reportDesigner.chartValueAxisTitle'), (
          <Input size="small" className="rd-grow" disabled={locked}
            maxLength={REPORT_LIMITS.chartAxisTitleMaxLength}
            aria-label={t('reportDesigner.chartValueAxisTitle')}
            value={primary.chart?.valueAxisTitle ?? ""}
            onChange={(e) => patchPrimary({
              chart: { chartType: primary.chart?.chartType
                  ?? "COLUMN", ...primary.chart,
                valueAxisTitle: e.target.value || undefined },
            })} />
        ), undefined,
        { id: "chart.value-axis-title",
          changed: chartAxisTitleChanged(
            primary.chart?.valueAxisTitle) })}
        {([["chartValueAxisStep", "valueAxisStep"],
          ["chartValueAxisMin", "valueAxisMin"],
          ["chartValueAxisMax", "valueAxisMax"]] as const).map(
          ([labelKey, prop]) => propRow(
            t(`reportDesigner.${labelKey}`), (
            <InputNumber size="small" className="rd-grow"
              disabled={locked} min={prop === "valueAxisStep" ? 0 : undefined}
              aria-label={t(`reportDesigner.${labelKey}`)}
              value={primary.chart?.[prop]}
              onChange={(v) => patchPrimary({
                chart: { chartType: primary.chart?.chartType
                    ?? "COLUMN", ...primary.chart,
                  [prop]: v ?? undefined },
              })} />
          ), undefined,
          { id: `chart.${prop}`,
            changed: chartAxisScaleChanged(
              primary.chart?.[prop]) }))}
        {propRow(t('reportDesigner.chartValueAxisFormat'), (
          <Input size="small" className="rd-grow" disabled={locked}
            maxLength={40}
            aria-label={t('reportDesigner.chartValueAxisFormat')}
            value={primary.chart?.valueAxisFormat ?? ""}
            onChange={(e) => patchPrimary({
              chart: { chartType: primary.chart?.chartType
                  ?? "COLUMN", ...primary.chart,
                valueAxisFormat: e.target.value || undefined },
            })} />
        ), undefined,
        { id: "chart.valueAxisFormat",
          changed: !!primary.chart?.valueAxisFormat })}
        {propRow(t('reportDesigner.chartValueAxisDivisor'), (
          <InputNumber size="small" className="rd-grow"
            disabled={locked} min={0}
            aria-label={t('reportDesigner.chartValueAxisDivisor')}
            value={primary.chart?.valueAxisDivisor}
            onChange={(v) => patchPrimary({
              chart: { chartType: primary.chart?.chartType
                  ?? "COLUMN", ...primary.chart,
                valueAxisDivisor: v ?? undefined },
            })} />
        ), undefined,
        { id: "chart.valueAxisDivisor",
          changed: primary.chart?.valueAxisDivisor != null })}
        {propRow(t('reportDesigner.chartBarWidthRatio'), (
          <InputNumber size="small" className="rd-grow"
            disabled={locked} min={0.1} max={1} step={0.05}
            aria-label={t('reportDesigner.chartBarWidthRatio')}
            value={primary.chart?.barWidthRatio}
            onChange={(v) => patchPrimary({
              chart: { chartType: primary.chart?.chartType
                  ?? "COLUMN", ...primary.chart,
                barWidthRatio: v ?? undefined },
            })} />
        ), undefined,
        { id: "chart.barWidthRatio",
          changed: primary.chart?.barWidthRatio != null })}
      </PropSection>
      )}
      <PropSection id="chart-labels" searching={searching} query={propQuery} mode={propMode}
        title={t('reportDesigner.chartLabelsColors')}>
        {propRow(t('reportDesigner.chartShowDataLabels'), (
          <Switch size="small" disabled={locked}
            aria-label={t('reportDesigner.chartShowDataLabels')}
            checked={primary.chart?.showDataLabels ?? true}
            onChange={(showDataLabels) => patchPrimary({
              chart: { chartType: primary.chart?.chartType
                  ?? "COLUMN", ...primary.chart, showDataLabels },
            })} />
        ), undefined,
        { id: "chart.show-data-labels",
          changed: chartDataLabelsChanged(primary.chart) })}
        {propRow(t('reportDesigner.chartDataLabelFormat'), (
          <Select size="small" className="rd-grow" disabled={locked}
            aria-label={t('reportDesigner.chartDataLabelFormat')}
            value={primary.chart?.dataLabelFormat
              ?? "CATEGORY_VALUE"}
            onChange={(dataLabelFormat) => patchPrimary({
              chart: { chartType: primary.chart?.chartType
                  ?? "COLUMN", ...primary.chart,
                dataLabelFormat: dataLabelFormat as
                  "VALUE" | "PERCENT" | "CATEGORY_VALUE"
                  | "CATEGORY_PERCENT" },
            })}
            options={[
              { value: "CATEGORY_VALUE", label: t('reportDesigner.chartDataLabelCategoryValue') },
              { value: "VALUE", label: t('reportDesigner.chartDataLabelValue') },
              { value: "PERCENT", label: t('reportDesigner.chartDataLabelPercent') },
              { value: "CATEGORY_PERCENT",
                label: t('reportDesigner.chartDataLabelCategoryPercent') },
            ]} />
        ), undefined,
        { id: "chart.dataLabelFormat",
          changed: !!primary.chart?.dataLabelFormat })}
        {primary.chart?.chartType === "DOUGHNUT"
          && propRow(t('reportDesigner.chartCenterLabel'), (
          <Input size="small" className="rd-grow" disabled={locked}
            maxLength={100}
            aria-label={t('reportDesigner.chartCenterLabel')}
            value={primary.chart?.centerLabel ?? ""}
            onChange={(e) => patchPrimary({
              chart: { chartType: primary.chart?.chartType
                  ?? "COLUMN", ...primary.chart,
                centerLabel: e.target.value || undefined },
            })} />
        ), undefined,
        { id: "chart.centerLabel",
          changed: !!primary.chart?.centerLabel })}
        {(primary.chart?.chartType === "DOUGHNUT"
          || primary.chart?.chartType === "PIE")
          && propRow(t('reportDesigner.chartStartAngle'), (
          <InputNumber size="small" className="rd-grow"
            disabled={locked} min={-360} max={360}
            aria-label={t('reportDesigner.chartStartAngle')}
            value={primary.chart?.startAngle}
            onChange={(v) => patchPrimary({
              chart: { chartType: primary.chart?.chartType
                  ?? "COLUMN", ...primary.chart,
                startAngle: v ?? undefined },
            })} />
        ), undefined,
        { id: "chart.startAngle",
          changed: primary.chart?.startAngle != null })}
        {[0, 1, 2].map((i) => colorRow(
          t('reportDesigner.chartSeriesColor', [i + 1]),
          primary.chart?.seriesColors?.[i]
            ?? CHART_SERIES_COLORS[i],
          (hex) => {
            const seriesColors = [0, 1, 2].map((j) =>
              j === i ? hex
                : primary.chart?.seriesColors?.[j]
                  ?? CHART_SERIES_COLORS[j]);
            patchPrimary({
              chart: { chartType: primary.chart?.chartType
                  ?? "COLUMN", ...primary.chart, seriesColors },
            });
          }, CHART_SERIES_COLORS[i]))}
      </PropSection>
      </>)}
      {frameSectionApplies(primary.type) && (
      <PropSection id="frame" searching={searching} query={propQuery} mode={propMode}
        title={t('reportDesigner.frame')}>
        {colorRow(t('reportDesigner.backgroundColor'),
          primaryStyle?.backgroundColor ?? "#ffffff",
          (hex) => patchStyle({ backgroundColor: hex }),
          "#ffffff")}
        {elementBorderRow}
      </PropSection>
      )}
      {(!searching || propSearchMatches(
        [t('reportDesigner.positionAndSize'),
         t('reportDesigner.unit'), t('reportDesigner.width'),
         t('reportDesigner.height'),
         t('reportDesigner.alignInBand'), "X Y"].join(" "),
        propQuery)) && (
      <PropSection id="layout" searching={searching} query={propQuery} mode={propMode}
        title={t('reportDesigner.positionAndSize')}>
            <div className="rd-inline rd-unit-row">
              <Segmented size="small" disabled={locked}
                aria-label={t('reportDesigner.unit')}
                value={unit}
                onChange={(v) => setUnit(v as "mm" | "pt")}
                options={[
                  { value: "mm", label: "mm" },
                  { value: "pt", label: "pt" },
                ]} />
            </div>
            <div className="rd-grid2">
              {([
                ["X", primary.x.value,
                  (v: number) => patchPrimary({ x: mm(v) })],
                ["Y", primary.y.value,
                  (v: number) => patchPrimary({ y: mm(v) })],
                [t('reportDesigner.width'), primary.width.value,
                  (v: number) => patchPrimary({ width: mm(v) })],
                [t('reportDesigner.height'), primary.height.value,
                  (v: number) => patchPrimary({ height: mm(v) })],
              ] as [string, number, (v: number) => void][])
                .map(([label, valMm, set]) => (
                  <label key={label} className="rd-row rd-row-col">
                    <span>{label}</span>
                    <InputNumber size="small" min={0}
                      step={unit === "pt" ? 1 : 0.5}
                      disabled={locked}
                      value={unit === "pt" ? mmToPt(valMm) : valMm}
                      addonAfter={unit}
                      aria-label={`${label} (${unit})`}
                      onChange={(v) => set(unit === "pt"
                        ? ptToMm(v ?? 0) : (v ?? 0))} />
                  </label>
                ))}
            </div>
            {propRow(t('reportDesigner.alignInBand'), (
              <span className="rd-align-band" role="group"
                aria-label={t('reportDesigner.alignInBand')}>
                {iconBtn(t('reportDesigner.alignTop'), <VerticalAlignTopOutlined aria-hidden />,
                  () => alignSelection("top"),
                  { disabled: locked,
                    active: primary.y.value <= 0.1 })}
                {iconBtn(t('reportDesigner.alignMiddle'),
                  <VerticalAlignMiddleOutlined aria-hidden />,
                  () => alignSelection("middle"),
                  { disabled: locked, active: !!primaryBand
                    && Math.abs(primary.y.value
                      - (primaryBand.height.value
                        - primary.height.value) / 2) <= 0.1 })}
                {iconBtn(t('reportDesigner.alignBottom'),
                  <VerticalAlignBottomOutlined aria-hidden />,
                  () => alignSelection("bottom"),
                  { disabled: locked, active: !!primaryBand
                    && Math.abs(primary.y.value + primary.height.value
                      - primaryBand.height.value) <= 0.1 })}
              </span>
            ), undefined, { id: "layout.align-band" })}
      </PropSection>
      )}
      {primary.type === "TABLE" && (
      <PropSection id="data" searching={searching} query={propQuery} mode={propMode}
        title={t('reportDesigner.bindData')}>
            {sampleRows && !value.dataset.sourceKey && (
              <span className="rd-sample-tag">{t('reportDesigner.sampleTag')}</span>
            )}
          <p className="rd-muted">
            {value.dataset.sourceKey
              ? t('reportDesigner.realSourceRecordType')
              : sampleRows
                ? t('reportDesigner.sampleDataRows', [sampleRows.length])
                : t('reportDesigner.noDataSourceSelected')}
          </p>
          {primary.type === "TABLE" && primary.table && (
            <>
              <div className="rd-bind-map-list">
              {primary.table.columns.map((col) => (
                <div key={col.key} className="rd-bind-map">
                  <span className="rd-field-name" title={col.label}>
                    {col.label}
                  </span>
                  <ArrowRightOutlined aria-hidden
                    className="rd-bind-arrow" />
                  <span className="rd-bind-chip"
                    title={fieldLabel(value, col.expression.ref)}>
                    {fieldLabel(value, col.expression.ref)}
                  </span>
                </div>
              ))}
              </div>
            </>
          )}
          {value.dataset.fields.length > 0 && (
            <>
              <div className="rd-group-title">
                {t('reportDesigner.addFieldToBand')}
              </div>
              <div className="rd-fields">
                {value.dataset.fields
                  .filter((fld) => !isSystemField(fld.key))
                  .map((fld) => (
                  <button key={fld.key} type="button"
                    className="rd-field rd-bind-field"
                    disabled={locked}
                    title={t('reportDesigner.addFieldNamed',
                      [fieldDisplayLabel(fld)])}
                    onClick={() => {
                      if (activeBandKey) {
                        addToBand(activeBandKey, "FIELD", fld.key);
                      }
                    }}>
                    <DatabaseOutlined aria-hidden />
                    <span className="rd-field-name">
                      {fieldDisplayLabel(fld)}
                    </span>
                    <span className="rd-field-type">
                      {FIELD_TYPE_LABEL[fld.type] ?? fld.type}
                    </span>
                    <PlusOutlined aria-hidden className="rd-bind-add" />
                  </button>
                ))}
              </div>
              {value.dataset.fields.some(
                (fld) => isSystemField(fld.key)) && (
                <details className="rd-advanced rd-system-fields">
                  <summary>
                    {t('reportDesigner.systemFields')} ({
                      value.dataset.fields.filter(
                        (fld) => isSystemField(fld.key)).length})
                  </summary>
                  <div className="rd-fields">
                {value.dataset.fields
                  .filter((fld) => isSystemField(fld.key))
                  .map((fld) => (
                  <button key={fld.key} type="button"
                    className="rd-field rd-bind-field"
                    disabled={locked}
                    title={t('reportDesigner.addFieldNamed',
                      [fieldDisplayLabel(fld)])}
                    onClick={() => {
                      if (activeBandKey) {
                        addToBand(activeBandKey, "FIELD", fld.key);
                      }
                    }}>
                    <DatabaseOutlined aria-hidden />
                    <span className="rd-field-name">
                      {fieldDisplayLabel(fld)}
                    </span>
                    <span className="rd-field-type">
                      {FIELD_TYPE_LABEL[fld.type] ?? fld.type}
                    </span>
                    <PlusOutlined aria-hidden className="rd-bind-add" />
                  </button>
                  ))}
                  </div>
                </details>
              )}
            </>
          )}
      </PropSection>
      )}
      <PropSection id="advanced" searching={searching} query={propQuery} mode={propMode}
        title={t('reportDesigner.advanced')}>
        {expressionRow(t('reportDesigner.printWhen'), primary.printWhen,
          (expr) => patchPrimary({ printWhen: expr }), false,
          t('reportDesigner.printWhenAlways'), true)}
        {propRow(t('reportDesigner.layerOrder'), (
          <>
            <Button size="small" disabled={locked}
              onClick={() => zOrder(true)}>
              {t('reportDesigner.bringForward')}
            </Button>
            <Button size="small" disabled={locked}
              onClick={() => zOrder(false)}>
              {t('reportDesigner.sendBackward')}
            </Button>
          </>
        ))}
      </PropSection>
    </>
  );

  const bandProps = selectedBand && (
    <>
      <PropSection id="band" searching={searching} query={propQuery} mode={propMode}
        title={t('reportDesigner.band')}>
        {propRow(t('reportDesigner.height'), (
          <InputNumber size="small"
            min={REPORT_LIMITS.bandHeightMm.min}
            max={REPORT_LIMITS.bandHeightMm.max}
            step={1} disabled={locked}
            className="rd-grow" value={selectedBand.height.value}
            addonAfter="mm"
            onChange={(v) => emit(updateBand(value, selectedBand.key,
              { height: mm(Math.min(REPORT_LIMITS.bandHeightMm.max,
                  Math.max(REPORT_LIMITS.bandHeightMm.min,
                    v ?? REPORT_LIMITS.bandHeightMm.min))) }))} />
        ))}
        {propRow(t('reportDesigner.repeatOnNewPageShort'), (
          <Switch size="small" disabled={locked}
            aria-label={t('reportDesigner.repeatAtTopOfPage')}
            checked={selectedBand.repeatOnNewPage ?? false}
            onChange={(repeatOnNewPage) => emit(updateBand(
              value, selectedBand.key, { repeatOnNewPage }))} />
        ))}
        {propRow(t('reportDesigner.keepTogetherShort'), (
          <Switch size="small" disabled={locked}
            aria-label={t('reportDesigner.keepOnSamePage')}
            checked={selectedBand.keepTogether ?? false}
            onChange={(keepTogether) => emit(updateBand(
              value, selectedBand.key, { keepTogether }))} />
        ))}
        {selectedBand.type === "GROUP_HEADER" && propRow(
          t('reportDesigner.keepWithNext'), (
          <Switch size="small" disabled={locked}
            aria-label={t('reportDesigner.keepWithNext')}
            checked={selectedBand.keepWithNext ?? true}
            onChange={(keepWithNext) => emit(updateBand(
              value, selectedBand.key, { keepWithNext }))} />
        ))}
        {selectedBand.type === "GROUP_FOOTER" && propRow(
          t('reportDesigner.keepWithPrevious'), (
          <Switch size="small" disabled={locked}
            aria-label={t('reportDesigner.keepWithPrevious')}
            checked={selectedBand.keepWithPrevious ?? true}
            onChange={(keepWithPrevious) => emit(updateBand(
              value, selectedBand.key, { keepWithPrevious }))} />
        ))}
        <div className="rd-inline rd-prop-actions">
          <Button size="small" disabled={locked}
            icon={<PlusOutlined aria-hidden />}
            onClick={() => addToBand(selectedBand.key, "TEXT")}>
            {t('reportDesigner.addLabel')}
          </Button>
          <Button size="small" disabled={locked}
            icon={<TableOutlined aria-hidden />}
            onClick={() => addToBand(selectedBand.key, "TABLE")}>
            {t('reportDesigner.table')}
          </Button>
          {selectedBand.type !== "DETAIL" && (
            <Button size="small" danger disabled={locked}
              icon={<DeleteOutlined aria-hidden />}
              onClick={() => {
                emit(removeBand(value, selectedBand.key));
                setBandKey(null);
              }}>
              {t('reportDesigner.deleteBand')}
            </Button>
          )}
        </div>
      </PropSection>
      <PropSection id="band-print" searching={searching} query={propQuery} mode={propMode}
        title={t('reportDesigner.printing')}>
          {propRow(t('reportDesigner.bandSplit'), (
            <Select size="small" className="rd-grow" disabled={locked}
              value={selectedBand.splitType ?? (["GROUP_HEADER", "GROUP_FOOTER", "SUMMARY", "TITLE"].includes(selectedBand.type) || (selectedBand.type === "DETAIL" && selectedBand.elements.some((e) => e.type === "TABLE")) ? "PREVENT" : "STRETCH")}
              options={[
                { value: "STRETCH", label: t('reportDesigner.splitStretch') },
                { value: "PREVENT", label: t('reportDesigner.splitPrevent') },
                { value: "IMMEDIATE", label: t('reportDesigner.splitImmediate') },
              ]}
              onChange={(splitType) => emit(updateBand(
                value, selectedBand.key, { splitType }))} />
          ))}
          <div className="rd-checks">
            <Checkbox disabled={locked}
              checked={selectedBand.breakBefore ?? false}
              onChange={(e) => emit(updateBand(value, selectedBand.key,
                { breakBefore: e.target.checked }))}>
              {t('reportDesigner.pageBreakBeforeBand')}
            </Checkbox>
            <Checkbox disabled={locked}
              checked={selectedBand.breakAfter ?? false}
              onChange={(e) => emit(updateBand(value, selectedBand.key,
                { breakAfter: e.target.checked }))}>
              {t('reportDesigner.pageBreakAfterBand')}
            </Checkbox>
          </div>
          {expressionRow(t('reportDesigner.printWhen'), selectedBand.printWhen,
            (expr) => emit(updateBand(value, selectedBand.key,
              { printWhen: expr })), false,
            t('reportDesigner.printWhenAlways'), true)}
      </PropSection>
      {selectedBand.elements.length > 0 && (
        <PropSection id="band-elements" searching={searching} query={propQuery} mode={propMode}
          title={t('reportDesigner.elementsInBand')}>
          <div className="rd-tree">
            {selectedBand.elements.map((element) => (
              <button key={element.key} type="button"
                className="rd-tree-row"
                title={elementDisplayName(value, element)}
                onClick={() => selectElement(
                  { bandKey: selectedBand.key,
                    elementKey: element.key }, false)}>
                <span className="rd-tile-icon" aria-hidden>
                  {ELEMENT_ICON[element.type]}
                </span>
                <span className="rd-field-name">
                  {elementDisplayName(value, element)}
                </span>
                <small>{ELEMENT_LABEL[element.type]}</small>
              </button>
            ))}
          </div>
        </PropSection>
      )}
    </>
  );

  const marginPreset = (() => {
    const m = value.page.margins;
    const vals = [m.top.value, m.right.value, m.bottom.value,
      m.left.value];
    if (vals.every((v) => v === 8)) return "NARROW";
    if (vals.every((v) => v === 12)) return "NORMAL";
    if (vals.every((v) => v === 20)) return "WIDE";
    return "CUSTOM";
  })();
  const setMarginPreset = (preset: string) => {
    const v = preset === "NARROW" ? 8 : preset === "WIDE" ? 20 : 12;
    emit({
      ...value,
      page: { ...value.page, margins: {
        top: mm(v), right: mm(v), bottom: mm(v), left: mm(v) } },
    });
  };

  // Phương án B (2026-12-31): một hàng tóm tắt Quyền trong
  // panel, dialog sửa đủ 5 quyền. Tóm tắt nêu hệ quả chặn
  // bằng ngôn ngữ nghiệp vụ; khác mặc định thì hàng hiện ở
  // Cơ bản + marker (changed của propRow), mặc định thì chỉ
  // ở Nâng cao/search như section advanced khác.
  const permissionState = permissionSummary(value.permissions);
  const permissionLabel = (action: ReportPermissionAction) =>
    t(PERMISSION_LABEL_KEYS[action] as never);
  const permissionSummaryText = !permissionState.changed
    ? t('reportDesigner.permissionSummaryDefault')
    : permissionState.denied.length === 0
      ? t('reportDesigner.permissionSummaryAllRestricted')
      : t('reportDesigner.permissionSummaryRestricted', [
          permissionState.restricted
            .map(permissionLabel).join(", ")]);
  const permissionNoteText = !permissionState.changed
    ? t('reportDesigner.permissionNoteDefault')
    : permissionState.denied.length === 0
      ? t('reportDesigner.permissionNoteAllRestricted')
      : t('reportDesigner.permissionNoteRestricted', [
          permissionState.denied
            .map(permissionLabel).join(", ")]);
  const closePermissionDialog = () => {
    setPermissionDraft(null);
    // Trả focus về hàng Quyền; sau reset ở Cơ bản hàng ẩn đi
    // nên rơi về ô tìm thuộc tính thay vì mất focus vào body.
    requestAnimationFrame(() => {
      const button = permissionButtonRef.current;
      if (button && button.offsetParent !== null) {
        button.focus();
      } else {
        rootRef.current?.querySelector<HTMLElement>(
          ".rd-prop-level input")?.focus();
      }
    });
  };

  const pageProps = !primary && !selectedBand && (
    <>
      <PropSection id="page" searching={searching} query={propQuery} mode={propMode}
        title={t('reportDesigner.page')}>
        {propRow(t('reportDesigner.paperSize'), (
          <Select size="small" className="rd-grow" disabled={locked}
            aria-label={t('reportDesigner.paperSize')}
            value={value.page.size}
            options={["A3", "A4", "A5", "LETTER", "LEGAL",
              "CUSTOM"].map((s) => ({
              value: s, label: s === "LETTER" ? "Letter"
                : s === "LEGAL" ? "Legal"
                : s === "CUSTOM"
                  ? t('reportDesigner.paperSizeCustom') : s,
            }))}
            onChange={(size) => emit(resizeTablesForPage({
              ...value, page: size === "CUSTOM"
                ? { ...value.page, size,
                    widthMm: value.page.widthMm ?? sheetWmm,
                    heightMm: value.page.heightMm ?? sheetHmm }
                : { ...value.page, size,
                    widthMm: undefined, heightMm: undefined },
            }, printable))} />
        ), value.page.size !== "A4"
          ? resetButton(t('reportDesigner.resetPaperSizeA4'), () => emit({
              ...value, page: { ...value.page, size: "A4",
                widthMm: undefined, heightMm: undefined } }))
          : undefined,
        { id: "layout.page-size", changed: value.page.size !== "A4" })}
        {value.page.size === "CUSTOM" && (
          <div className="rd-grid2 rd-margin-grid">
            {([["widthMm", 'reportDesigner.pageWidthMm'],
              ["heightMm", 'reportDesigner.pageHeightMm']] as const)
              .map(([prop, labelKey]) => (
              <label key={prop} className="rd-row rd-row-col">
                <span>{t(labelKey)}</span>
                <InputNumber size="small" min={30} max={1000}
                  disabled={locked} aria-label={t(labelKey)}
                  value={value.page[prop]}
                  onChange={(v) => emit(resizeTablesForPage({
                    ...value, page: { ...value.page,
                      [prop]: v ?? value.page[prop] },
                  }, printable))} />
              </label>
            ))}
          </div>
        )}
        {propRow(t('reportDesigner.orientation'), (
          <Segmented size="small" block disabled={locked}
            aria-label={t('reportDesigner.pageOrientation')}
            value={value.page.orientation}
            onChange={(orientation) => emit(resizeTablesForPage({
              ...value,
              page: {
                ...value.page,
                orientation: orientation as "PORTRAIT" | "LANDSCAPE",
              },
            }, printable))}
            options={[
              { value: "PORTRAIT", label: t('reportDesigner.portrait') },
              { value: "LANDSCAPE", label: t('reportDesigner.landscape') },
            ]} />
        ), value.page.orientation !== "PORTRAIT"
          ? resetButton(t('reportDesigner.resetPortrait'), () => emit({
              ...value,
              page: { ...value.page, orientation: "PORTRAIT" } }))
          : undefined,
        { id: "layout.orientation",
          changed: value.page.orientation !== "PORTRAIT" })}
        <div className="rd-stack-label">{t('reportDesigner.marginsMm')}</div>
        <Segmented size="small" block disabled={locked}
          aria-label={t('reportDesigner.marginPreset')} value={marginPreset}
          onChange={(preset) => setMarginPreset(String(preset))}
          options={[
            { value: "NARROW", label: t('reportDesigner.marginNarrow') },
            { value: "NORMAL", label: t('reportDesigner.marginNormal') },
            { value: "WIDE", label: t('reportDesigner.marginWide') },
            { value: "CUSTOM", label: t('reportDesigner.marginCustom'), disabled: true },
          ]} />
        <PropSection id="page-margins" sub searching={searching} query={propQuery} mode={propMode}
          title={t('reportDesigner.marginsMm')}>
        <div className="rd-grid2 rd-margin-grid"
          data-ui-gate-prop="layout.margins"
          data-ui-gate-prop-changed={
            marginPreset !== "NORMAL" ? "" : undefined}>
          {(["top", "bottom", "left", "right"] as const).map((side) => (
            <label key={side} className="rd-row rd-row-col">
              <span>
                {{ top: t('reportDesigner.marginTop'), bottom: t('reportDesigner.marginBottom'),
                  left: t('reportDesigner.marginLeft'), right: t('reportDesigner.marginRight') }[side]}
              </span>
              <InputNumber size="small"
                min={REPORT_LIMITS.marginMm.min}
                max={REPORT_LIMITS.marginMm.max} disabled={locked}
                aria-label={{ top: t('reportDesigner.marginTopAria'),
                  bottom: t('reportDesigner.marginBottomAria'), left: t('reportDesigner.marginLeftAria'),
                  right: t('reportDesigner.marginRightAria') }[side]}
                value={value.page.margins[side].value}
                onChange={(v) => emit({
                  ...value,
                  page: {
                    ...value.page,
                    margins: { ...value.page.margins, [side]: mm(v ?? 0) },
                  },
                })} />
            </label>
          ))}
          {marginPreset !== "NORMAL" && (
            <span className="rd-margin-reset">
              <i className="rd-prop-marker" aria-hidden
              title={t('reportDesigner.propChanged')}
                data-ui-gate-prop-marker="" />
              {resetButton(t('reportDesigner.resetNormalMargins'),
                () => setMarginPreset("NORMAL"))}
            </span>
          )}
        </div>
        {propRow(t('reportDesigner.fitToPage'), (
          <Tooltip title={t('reportDesigner.fitToPageHint')}>
            <Button size="small" disabled={locked} className="rd-fit-btn"
              title={t('reportDesigner.fitToPageHint')}
              aria-label={`${t('reportDesigner.fitToPage')}. ${t('reportDesigner.fitToPageHint')}`}
              onClick={() => emit(fitContentToPage(value))}>
              {t('reportDesigner.fitToPage')}
            </Button>
          </Tooltip>
        ), undefined,
        { id: "layout.fit-to-page", changed: false })}
        {propRow(t('reportDesigner.watermark'), (
          <Input size="small" className="rd-grow" disabled={locked}
            maxLength={REPORT_LIMITS.watermarkMaxLength}
            aria-label={t('reportDesigner.watermark')}
            placeholder={t('reportDesigner.nonePlaceholder')} value={value.page.watermark ?? ""}
            onChange={(e) => emit({
              ...value,
              page: {
                ...value.page,
                watermark: e.target.value || undefined,
              },
            }, false)} />
        ), value.page.watermark
          ? resetButton(t('reportDesigner.clearWatermark'), () => emit({
              ...value,
              page: { ...value.page, watermark: undefined } }), t('reportDesigner.delete'))
          : undefined,
        { id: "layout.watermark", changed: !!value.page.watermark })}
        {propRow(t('reportDesigner.pageBackground'), (
          <Select size="small" className="rd-grow" disabled={locked}
            aria-label={t('reportDesigner.pageBackground')}
            value={isGuillochePage(value.page) ? "GUILLOCHE" : "NONE"}
            onChange={(v: string) => emit({
              ...value,
              page: { ...value.page,
                backgroundPattern: v === "GUILLOCHE"
                  ? "GUILLOCHE" as const : undefined },
            })}
            options={[
              { value: "NONE",
                label: t('reportDesigner.pageBackgroundNone') },
              { value: "GUILLOCHE",
                label: t('reportDesigner.pageBackgroundGuilloche') },
            ]} />
        ), undefined,
        { id: "layout.page-background",
          changed: isGuillochePage(value.page) })}
        {isGuillochePage(value.page) && colorRow(
          t('reportDesigner.pageBackgroundColor'),
          pageBackgroundColor(value.page),
          (hex) => emit({ ...value, page: { ...value.page,
            backgroundPatternColor: hex } }),
          "#7fb3d9")}
        {propRow(t("reportPanels.pageColumns"), (
          <InputNumber size="small" min={1} max={8} disabled={locked}
            aria-label={t("reportPanels.pageColumns")}
            value={value.page.columnCount ?? 1}
            onChange={(v) => emit({
              ...value,
              page: { ...value.page,
                columnCount: v ?? 1 },
            })} />
        ), (value.page.columnCount ?? 1) !== 1
          ? resetButton(t("reportPanels.pageColumns"), () => emit({
              ...value,
              page: { ...value.page, columnCount: undefined,
                columnSpacingMm: undefined,
                printOrder: undefined } }))
          : undefined,
        { id: "layout.columns",
          changed: (value.page.columnCount ?? 1) !== 1 })}
        {(value.page.columnCount ?? 1) > 1 && propRow(
          t("reportPanels.pageColumnSpacing"), (
          <InputNumber size="small" min={0} max={20} disabled={locked}
            aria-label={t("reportPanels.pageColumnSpacing")}
            value={value.page.columnSpacingMm ?? 0}
            onChange={(v) => emit({
              ...value,
              page: { ...value.page,
                columnSpacingMm: v ?? 0 },
            })} />
        ), undefined,
        { id: "layout.column-spacing",
          changed: (value.page.columnSpacingMm ?? 0) !== 0 })}
        {(value.page.columnCount ?? 1) > 1 && propRow(
          t("reportPanels.pagePrintOrder"), (
          <Segmented size="small" block disabled={locked}
            aria-label={t("reportPanels.pagePrintOrder")}
            value={value.page.printOrder ?? "VERTICAL"}
            onChange={(printOrder) => emit({
              ...value,
              page: { ...value.page,
                printOrder: printOrder as
                  "VERTICAL" | "HORIZONTAL" },
            })}
            options={[
              { value: "VERTICAL",
                label: t("reportPanels.pagePrintVertical") },
              { value: "HORIZONTAL",
                label: t("reportPanels.pagePrintHorizontal") },
            ]} />
        ), undefined,
        { id: "layout.print-order",
          changed: (value.page.printOrder ?? "VERTICAL")
            !== "VERTICAL" })}
        {propRow(t("reportPanels.pageTitleNewPage"), (
          <Switch size="small" disabled={locked}
            aria-label={t("reportPanels.pageTitleNewPage")}
            checked={!!value.page.titleNewPage}
            onChange={(titleNewPage) => emit({
              ...value,
              page: { ...value.page,
                titleNewPage: titleNewPage || undefined },
            })} />
        ), value.page.titleNewPage
          ? resetButton(t("reportPanels.pageTitleNewPage"),
              () => emit({
                ...value,
                page: { ...value.page,
                  titleNewPage: undefined } }))
          : undefined,
        { id: "layout.title-new-page",
          changed: !!value.page.titleNewPage })}
        {propRow(t("reportPanels.pageSummaryNewPage"), (
          <Switch size="small" disabled={locked}
            aria-label={t("reportPanels.pageSummaryNewPage")}
            checked={!!value.page.summaryNewPage}
            onChange={(summaryNewPage) => emit({
              ...value,
              page: { ...value.page,
                summaryNewPage: summaryNewPage || undefined },
            })} />
        ), value.page.summaryNewPage
          ? resetButton(t("reportPanels.pageSummaryNewPage"),
              () => emit({
                ...value,
                page: { ...value.page,
                  summaryNewPage: undefined } }))
          : undefined,
        { id: "layout.summary-new-page",
          changed: !!value.page.summaryNewPage })}
        </PropSection>
      </PropSection>
      <PropSection id="report-info" searching={searching} query={propQuery} mode={propMode}
        title={t('reportDesigner.report')}>
        {propRow(t('reportDesigner.language'), (
          <Select size="small" className="rd-grow" disabled={locked}
            aria-label={t('reportDesigner.reportLanguage')}
            value={value.locale}
            options={[
              { value: "vi-VN", label: t('reportDesigner.languageVietnamese') },
              { value: "en-US", label: t('reportDesigner.languageEnglish') },
            ]}
            onChange={(locale) => emit({ ...value, locale })} />
        ), value.locale !== "vi-VN"
          ? resetButton(t('reportDesigner.resetLanguage'),
              () => emit({ ...value, locale: "vi-VN" }))
          : undefined,
        { id: "content.locale", changed: value.locale !== "vi-VN" })}
        {propRow(t('reportDesigner.description'), (
          <Input size="small" className="rd-grow" disabled={locked}
            aria-label={t('reportDesigner.reportDescription')}
            placeholder={t('reportDesigner.nonePlaceholder')} value={value.description ?? ""}
            onChange={(e) => emit({
              ...value, description: e.target.value || undefined,
            }, false)} />
        ), value.description
          ? resetButton(t('reportDesigner.clearDescription'),
              () => emit({ ...value, description: undefined }), t('reportDesigner.delete'))
          : undefined,
        { id: "content.description", changed: !!value.description })}
      </PropSection>
      <PropSection id="permissions" searching={searching} query={propQuery} mode={propMode}
        title={t('reportDesigner.permissions')}>
        {propRow(t('reportDesigner.permissionRow'), (
          <Button size="small" className="rd-grow rd-permission-summary"
            ref={permissionButtonRef}
            aria-label={t('reportDesigner.permissionEdit')}
            aria-haspopup="dialog"
            title={permissionNoteText}
            onClick={() => setPermissionDraft(
              permissionDraftFrom(value.permissions))}>
            <span className="rd-permission-summary-text">
              {permissionSummaryText}
            </span>
            <RightOutlined aria-hidden />
          </Button>
        ), undefined, {
          id: "permissions.summary",
          changed: permissionState.changed,
          searchText: REPORT_PERMISSION_ACTIONS
            .map((action) => permissionLabel(action)).join(" "),
          menu: permissionState.changed && canManageReportAcl
            && !locked ? {
              onReset: () => emit(applyPermissionDraft(
                value, emptyPermissionDraft())),
              resetLabel: t(
                'reportDesigner.permissionResetDefault'),
            } : undefined,
        })}
        <p className="rd-muted rd-prop-note">
          {canManageReportAcl
            ? permissionNoteText
            : t('reportDesigner.permissionsAdminOnly')}
        </p>
      </PropSection>
      <PropSection id="report-advanced" searching={searching} query={propQuery} mode={propMode}
        title={t('reportDesigner.advanced')}>
        {propRow(t('reportDesigner.maxRows'), (
          <InputNumber size="small" min={1} max={100000} disabled={locked}
            aria-label={t('reportDesigner.maxRows')}
            className="rd-grow" value={value.dataset.maxRows}
            formatter={(v) => `${v ?? ""}`.replace(
              /\B(?=(\d{3})+(?!\d))/g, ".")}
            parser={(v) => Number((v ?? "").replace(/\./g, ""))}
            onChange={(v) => emit({
              ...value,
              dataset: { ...value.dataset, maxRows: v ?? 10000 },
            })} />
        ), value.dataset.maxRows !== 10000
          ? resetButton(t('reportDesigner.resetMaxRows'), () => emit({
              ...value,
              dataset: { ...value.dataset, maxRows: 10000 } }))
          : undefined,
        { id: "advanced.max-rows",
          changed: value.dataset.maxRows !== 10000 })}
      </PropSection>
    </>
  );

  const multiProps = selection.length > 1 && (
    <PropSection id="multi-actions" searching={searching} query={propQuery} mode={propMode}
      title={t('reportDesigner.selectedElementCount', [selection.length])}>
      <div className="rd-inline rd-prop-actions">
        <Button size="small" disabled={locked}
          onClick={() => alignSelection("left")}>{t('reportDesigner.alignLeft')}</Button>
        <Button size="small" disabled={locked}
          onClick={() => alignSelection("center")}>{t('reportDesigner.alignCenter')}</Button>
        <Button size="small" disabled={locked}
          onClick={() => alignSelection("right")}>{t('reportDesigner.alignRight')}</Button>
        {selection.length >= 3 && (
          <Button size="small" disabled={locked}
            onClick={() => distributeSelection("x")}>{t('reportDesigner.distribute')}</Button>
        )}
        <Button size="small" disabled={locked}
          icon={<CopyOutlined aria-hidden />}
          onClick={duplicateSelection}>{t('reportDesigner.duplicate')}</Button>
        <Button size="small" danger disabled={locked}
          icon={<DeleteOutlined aria-hidden />}
          onClick={deleteSelection}>{t('reportDesigner.delete')}</Button>
      </div>
      <p className="rd-muted">
        {t('reportDesigner.arrowKeyHint')}
      </p>
    </PropSection>
  );

  const missingParams = (value.parameters ?? []).filter((p) =>
    isParameterMissing(p, paramValues[p.key]));

  // Preview is canvas + the one toolbar: print and the
  // design/preview toggle already live there, so no right panel,
  // no duplicate print/back buttons and no standing summary.
  // Parameters (when the report declares any) get one compact bar
  // above the canvas instead of a permanent side panel.
  const previewParamBar = (value.parameters ?? []).length > 0 && (
    <div className="rd-preview-params" aria-label={t('reportDesigner.previewParameters')}>
      {(value.parameters ?? []).length > 0 && (
        <div className="rd-prop-section">
          <div className="rd-group-title">{t('reportDesigner.parameters')}</div>
          {(value.parameters ?? []).map((param) => (
            <label key={param.key} className="rd-row rd-row-col">
              <span>{param.label}{param.required ? " *" : ""}</span>
              {param.type === "DATE_RANGE" ? (
                <DatePicker.RangePicker size="small"
                  className="rd-full" allowEmpty={[true, true]}
                  aria-label={param.label} format="DD/MM/YYYY"
                  value={(() => {
                    const range = paramValues[param.key] as
                      { from?: string | null;
                        to?: string | null } | null;
                    return range?.from || range?.to
                      ? [range.from ? dayjs(range.from) : null,
                          range.to ? dayjs(range.to) : null]
                      : null;
                  })()}
                  onChange={(dates) => setParamValues((s) =>
                    applyParameterChange(value.parameters ?? [],
                      s, param.key, dates
                        ? { from: dates[0]
                              ? dates[0].format("YYYY-MM-DD")
                              : null,
                            to: dates[1]
                              ? dates[1].format("YYYY-MM-DD")
                              : null }
                        : null))} />
              ) : param.options?.length ? (
                <Select size="small" className="rd-full" allowClear
                  mode={param.multiValue ? "multiple" : undefined}
                  aria-label={param.label}
                  value={param.multiValue
                    ? (Array.isArray(paramValues[param.key])
                        ? (paramValues[param.key] as unknown[])
                            .map(String) : [])
                    : (paramValues[param.key] as string)
                        || undefined}
                  options={visibleParameterOptions(param,
                    paramValues).map((o) => ({
                    value: String(o.value), label: o.label,
                  }))}
                  onChange={(v) => setParamValues((s) =>
                    applyParameterChange(value.parameters ?? [],
                      s, param.key,
                      param.multiValue ? (v ?? []) : (v ?? "")))} />
              ) : param.type === "DATE" || param.type === "DATETIME" ? (
                <DatePicker size="small" className="rd-full"
                  placeholder={param.type === "DATE"
                    ? t('reportDesigner.chooseDate') : t('reportDesigner.chooseDateTime')}
                  aria-label={param.label}
                  format={param.type === "DATE"
                    ? "DD/MM/YYYY" : "DD/MM/YYYY HH:mm"}
                  showTime={param.type === "DATETIME"}
                  value={paramValues[param.key]
                    ? dayjs(String(paramValues[param.key])) : null}
                  onChange={(date) => setParamValues((s) =>
                    applyParameterChange(value.parameters ?? [],
                      s, param.key, date
                        ? date.format(param.type === "DATE"
                            ? "YYYY-MM-DD" : "YYYY-MM-DDTHH:mm")
                        : ""))} />
              ) : param.type === "BOOLEAN" ? (
                <Switch size="small" aria-label={param.label}
                  checked={Boolean(paramValues[param.key])}
                  onChange={(v) => setParamValues((s) =>
                    applyParameterChange(value.parameters ?? [],
                      s, param.key, v))} />
              ) : (
                <Input size="small" aria-label={param.label}
                  type={param.type === "NUMBER" || param.type === "MONEY"
                    ? "number" : "text"}
                  value={String(paramValues[param.key] ?? "")}
                  onChange={(e) => setParamValues((s) =>
                    applyParameterChange(value.parameters ?? [],
                      s, param.key, e.target.value))} />
              )}
            </label>
          ))}
          {missingParams.length > 0 && (
            <p className="rd-param-missing" role="alert">
              {t('reportDesigner.missingParams', [missingParams.map((p) => p.label).join(', ')])}
            </p>
          )}
          <Button type="primary" block loading={previewLoading}
            disabled={missingParams.length > 0}
            icon={<EyeOutlined aria-hidden />}
            onClick={() => onPreview?.(value,
              parameterSubmitValues(value.parameters ?? [],
                paramValues))}>
            {t('reportDesigner.apply')}
          </Button>
        </div>
      )}
    </div>
  );

  const pagelessPanel = (
    <aside className="rd-panel rd-properties" aria-label={t('reportDesigner.modePageless')}
      data-ui-gate-properties="" data-ui-gate-prop-fill="">
      <div className="rd-panel-head" data-ui-gate-prop-identity="">
        {t('reportDesigner.modePageless')}
        <Tooltip title={t('reportDesigner.pagelessAbout')}>
          <QuestionCircleOutlined aria-label={t('reportDesigner.pagelessIntro')}
            className="rd-prop-help" />
        </Tooltip>
      </div>
      <div className="rd-prop-body">
        <div className="rd-prop-section"
          data-ui-gate-prop-section="content">
          <label className="rd-switch-line"
            data-ui-gate-prop="visibility.pageless">
            <span data-ui-gate-prop-label="">{t('reportDesigner.enablePageless')}</span>
            <span data-ui-gate-prop-control="">
            <Switch size="small" disabled={locked}
              aria-label={t('reportDesigner.enablePagelessView')} title={t('reportDesigner.enablePagelessView')}
              checked={value.views?.pageless?.enabled ?? true}
              onChange={(checked) =>
                emit(setPagelessEnabled(value, checked))} />
            </span>
          </label>
        </div>
        <div className="rd-prop-section"
          data-ui-gate-prop-section="visibility">
          <div className="rd-group-title"
            data-ui-gate-prop-section-heading="">{t('reportDesigner.visibleSections')}</div>
          {(value.views?.pageless?.sections ?? []).map((section) => (
            <label key={section.key} className="rd-switch-line"
              data-ui-gate-prop={`visibility.section-${section.key}`}>
              <span data-ui-gate-prop-label="">{section.title
              ?? BAND_LABEL[value.bands.find(
                (b) => b.key === section.bandKeys[0])?.type
                ?? "DETAIL"]}</span>
              <span data-ui-gate-prop-control="">
              <Switch size="small" disabled={locked}
                aria-label={t('reportDesigner.showSection', [section.title ?? ""]).trim()}
                title={t('reportDesigner.showSection', [section.title ?? ""]).trim()}
                checked={!section.hidden}
                onChange={(checked) => {
                  const view = value.views?.pageless;
                  if (!view) return;
                  emit({
                    ...value,
                    views: { ...value.views, pageless: {
                      ...view,
                      sections: view.sections.map((sec) =>
                        sec.key === section.key
                          ? { ...sec, hidden: !checked } : sec),
                    } },
                  });
                }} />
              </span>
            </label>
          ))}
        </div>
      </div>
    </aside>
  );

  const rightPanel = permissionDenied ? null
    : mode === "preview" ? null
    : mode === "pageless" ? pagelessPanel : (
    <aside className="rd-panel rd-properties" aria-label={t('reportDesigner.properties')}
      data-ui-gate-properties="" data-ui-gate-prop-fill="">
      <div className="rd-panel-head rd-prop-head">
        {primary && selection.length === 1 && (
          <span className="rd-prop-object-icon" aria-hidden>
            {ELEMENT_ICON[primary.type]}
          </span>
        )}
        <span className="rd-prop-object" data-ui-gate-prop-identity="">
          <strong title={primary ? elementDisplayName(value, primary)
            : selectedBand ? BAND_LABEL[selectedBand.type]
              : t('reportDesigner.page')}>
            {selection.length > 1 ? t('reportDesigner.elementCount', [selection.length])
              : primary ? elementDisplayName(value, primary)
                : selectedBand ? BAND_LABEL[selectedBand.type]
                  : t('reportDesigner.page')}
          </strong>
        </span>
        {selection.length > 0 && (
          <Dropdown trigger={["click"]} menu={{
            items: [
              { key: "duplicate", icon: <CopyOutlined aria-hidden />,
                label: t('reportDesigner.duplicate'), disabled: locked },
              { key: "delete", icon: <DeleteOutlined aria-hidden />,
                label: t('reportDesigner.delete'), danger: true, disabled: locked },
            ],
            onClick: ({ key }) => {
              if (key === "duplicate") duplicateSelection();
              if (key === "delete") deleteSelection();
            },
          }}>
            <Button type="text" size="small" className="rd-icon-btn"
              aria-label={t('reportDesigner.elementActions')} title={t('reportDesigner.elementActions')}
              icon={<MoreOutlined aria-hidden />} />
          </Dropdown>
        )}
      </div>
      <div className="rd-prop-level">
        <span data-ui-gate-prop-search="">
          <Input size="small"
            prefix={<SearchOutlined aria-hidden />}
            suffix={propQuery ? (
              <Button type="text" size="small" className="rd-search-clear"
                aria-label={t('reportDesigner.clearSearch')} title={t('reportDesigner.clearSearch')}
                icon={<CloseCircleOutlined aria-hidden />}
                onClick={() => setPropQuery("")} />
            ) : undefined}
            placeholder={t('reportDesigner.searchProperties')} aria-label={t('reportDesigner.searchProperties')}
            value={propQuery}
            onChange={(e) => setPropQuery(e.target.value)} />
        </span>
        <Segmented size="small" className="rd-prop-mode"
          aria-label={`${t('reportDesigner.propModeBasic')} / ${t('reportDesigner.propModeAdvanced')}`}
          value={propMode}
          onChange={(v) => setPropMode(v as PropMode)}
          options={[
            { value: "basic",
              label: t('reportDesigner.propModeBasic') },
            { value: "advanced",
              label: t('reportDesigner.propModeAdvanced') },
          ]} />
        {infoTip(t('reportDesigner.propModeHint'))}
      </div>
      <div key={propSelectionKey}
        className={`rd-prop-body${searching ? " searching" : ""}`}>
        {multiProps}
        {elementProps}
        {primary && styleBookmarkApplies(primary.type) && (
          <PropSection id="style-library" searching={searching} query={propQuery} mode={propMode}
            title={t("reportPanels.gapStyleLibrary")}
            extra={infoTip(t('reportPanels.styleLibraryHint'))}>
            <StyleBookmarkPanel value={value} emit={emit}
              primary={primary} patchPrimary={patchPrimary}
              surfaceChanged={styleKeyChanged(primary)}
              identity={identity}
              locked={locked} />
          </PropSection>
        )}
        {!primary && bandProps}
        {pageProps}
        {!primary && !selectedBand && (
          <PropSection id="style-library" searching={searching} query={propQuery} mode={propMode}
            title={t("reportPanels.gapStyleLibrary")}
            extra={infoTip(t('reportPanels.styleLibraryHint'))}>
            <StyleBookmarkPanel value={value} emit={emit}
              identity={identity}
              locked={locked} />
          </PropSection>
        )}
        {searching && (
          <div className="rd-empty rd-prop-empty" role="status">
            <SearchOutlined aria-hidden />
            <span>{t('reportDesigner.noMatchingProperties')}</span>
          </div>
        )}
        <div className="rd-prop-foot">
          <Button type="text" size="small"
            icon={<QuestionCircleOutlined aria-hidden />}
            onClick={() => setShortcutsOpen(true)}>
            {t('reportDesigner.shortcuts')}
          </Button>
        </div>
      </div>
    </aside>
  );

  const errorList = showErrors && issues.length > 0 && (
    <div className="rd-errors" role="region" aria-label={t('reportDesigner.errorList')}>
      <div className="rd-errors-head">
        <strong>
          {errorCount > 0 ? t(errorCount === 1 ? 'reportDesigner.errorCountOne' : 'reportDesigner.errorCount', [errorCount]) : t('reportDesigner.warnings')}
          {issues.length > errorCount
            ? t('reportDesigner.warningCountSuffix', [issues.length - errorCount]) : ""}
        </strong>
        <Button type="text" size="small" aria-label={t('reportDesigner.closeErrorList')}
          onClick={() => setShowErrors(false)}>
          {t('reportDesigner.close')}
        </Button>
      </div>
      <div className="rd-errors-list">
        {issues.map((issue, i) => (
          <button key={i} type="button" className="rd-error-row"
            onClick={() => focusIssue(issue)}>
            {issue.severity === "error"
              ? <CloseCircleOutlined aria-hidden className="rd-error-icon" />
              : <WarningOutlined aria-hidden className="rd-warn-icon" />}
            <span className="rd-field-name">{issue.message}</span>
            <small>{t('reportDesigner.goToFix')}</small>
          </button>
        ))}
      </div>
    </div>
  );

  const statusBar = permissionDenied ? (
    <div className="rd-status">
      <span className="rd-status-left">{t('reportDesigner.noPermission')}</span>
    </div>
  ) : (
    <div className="rd-status">
      <span className="rd-status-left">
        {primaryBand ? BAND_LABEL[primaryBand.type]
          : selectedBand ? BAND_LABEL[selectedBand.type] : t('reportDesigner.page')}
        {primary ? ` › ${elementDisplayName(value, primary)}` : ""}
        {selection.length > 1 ? ` (+${selection.length - 1})` : ""}
      </span>
      <span className="rd-status-mid">
        {primary
          ? (unit === "pt"
            ? `X ${mmToPt(primary.x.value)} · `
              + `Y ${mmToPt(primary.y.value)} · `
              + `${mmToPt(primary.width.value)}×`
              + `${mmToPt(primary.height.value)} pt`
            : `X ${primary.x.value} · Y ${primary.y.value} · `
              + `${primary.width.value}×${primary.height.value} mm`)
          : ""}
      </span>
      <span className="rd-status-toggles">
        {([
          [t('reportDesigner.grid5mm'), grid,
            () => setGrid((v) => !v), t('reportDesigner.grid5mm')],
          [t('reportDesigner.snap'), snap,
            () => setSnap((v) => !v), t('reportDesigner.snapHint')],
          [t('reportDesigner.rulers'), rulers,
            () => setRulers((v) => !v), t('reportDesigner.rulersHint')],
        ] as [string, boolean, () => void, string][]).map(
          ([label, on, toggle, hint]) => (
          <button key={label} type="button"
            className={`rd-status-toggle${on ? " on" : ""}`}
            aria-pressed={on} title={hint} aria-label={hint}
            onClick={toggle}>
            {label}
          </button>
        ))}
      </span>
      <span className="rd-status-right">
        {value.page.size === "LETTER" ? "Letter" : value.page.size}{" "}
        {value.page.orientation === "PORTRAIT" ? t('reportDesigner.portraitStatus') : t('reportDesigner.landscapeStatus')}
        {" · "}{t('reportDesigner.printableArea', [Math.round(printable)])}
      </span>
    </div>
  );

  const jumpItems = [
    ...value.bands.flatMap((band) => band.elements.map((element) => ({
      key: `el-${band.key}-${element.key}`,
      label: elementDisplayName(value, element),
      hint: BAND_LABEL[band.type],
      run: () => {
        setSelection([{ bandKey: band.key, elementKey: element.key }]);
        setBandKey(band.key);
      },
    }))),
    ...value.dataset.fields.map((field) => ({
      key: `field-${field.key}`,
      label: t('reportDesigner.addFieldJump', [field.label]),
      hint: t('reportDesigner.data'),
      run: () => activeBandKey && addToBand(activeBandKey, "FIELD", field.key),
    })),
    // R7 global search: a property hit first selects an element
    // that owns the property (from ANY current selection), then
    // opens the property panel on it. No owner on canvas ->
    // explicit notice, never a dead "no matching property".
    ...([
      [t('reportDesigner.fontFamily'), ["TEXT", "FIELD"]],
      [t('reportDesigner.fontSize'), ["TEXT", "FIELD"]],
      [t('reportDesigner.textAlign'), ["TEXT", "FIELD"]],
      [t('reportDesigner.bold'), ["TEXT", "FIELD"]],
      [t('reportDesigner.italic'), ["TEXT", "FIELD"]],
      [t('reportDesigner.chartCategoryLabelAngle'), ["CHART"]],
      [t('reportDesigner.format'), ["FIELD", "TABLE"]],
      [t('reportDesigner.chartLegend'), ["CHART"]],
      [t('reportDesigner.chartAxis'), ["CHART"]],
      [t('reportDesigner.chartLabelsColors'), ["CHART"]],
      [t('reportDesigner.imageSizing'), ["IMAGE"]],
      [t('reportDesigner.imageAlignV'), ["IMAGE"]],
      [t('reportDesigner.imageAlt'), ["IMAGE"]],
      [t('reportDesigner.imageAltText'), ["IMAGE"]],
      [t("reportPanels.pageSummaryNewPage"), []],
      [t('reportDesigner.amountWordsField'), ["SPI"]],
      [t('reportDesigner.addComputedColumn'), ["TABLE"]],
      [t('reportDesigner.printWhen'), null],
      [t('reportDesigner.positionAndSize'), null],
      [t('reportDesigner.paperSize'), []],
      [t("reportPanels.conditionalStyle"), ["TABLE"]],
    ] as [string, string[] | null][]).map(([label, types]) => ({
      key: `prop-${label}`,
      label: t('reportDesigner.jumpProperty', [label]),
      hint: t('reportDesigner.properties'),
      run: () => {
        if (types && types.length > 0) {
          const owner = value.bands.flatMap((band) =>
            band.elements.map((element) => ({ band, element })))
            .find(({ element }) => types.includes(element.type));
          if (!owner) {
            setDesignerNotice({ text: t(
              'reportDesigner.jumpNoElement', [label]) });
            setLeftTab("add");
            return;
          }
          setSelection([{ bandKey: owner.band.key,
            elementKey: owner.element.key }]);
          setBandKey(owner.band.key);
          if (owner.element.type === "TABLE") {
            setTableLevel("column");
          }
          requestAnimationFrame(() => document.querySelector(
            `[data-element="${owner.element.key}"]`)
            ?.scrollIntoView({ block: "center",
              behavior: "smooth" }));
        } else if (types && types.length === 0) {
          setSelection([]);
          setBandKey(null);
        }
        setPropMode("advanced");
        setPropQuery(label);
      },
    })),
    { key: "source-picker",
      label: t('reportDesigner.chooseDataSource'),
      hint: t('reportDesigner.data'),
      run: () => setLeftTab("data") },
    ...filterCatalog("", (type) => ELEMENT_LABEL[type])
      .map((entry) => ({
        key: `palette-${entry.type}`,
        label: t('reportDesigner.jumpPalette',
          [ELEMENT_LABEL[entry.type]]),
        hint: t('reportDesigner.elementsTab'),
        run: () => activeBandKey
          && addToBand(activeBandKey, entry.type,
            undefined, { implicit: true }),
      })),
    ...value.bands.map((band) => ({
      key: `band-${band.key}`,
      label: t('reportDesigner.jumpStructure',
        [BAND_LABEL[band.type]]),
      hint: t('reportDesigner.structure'),
      run: () => {
        setLeftTab("structure");
        setSelection([]); setBandKey(band.key);
      },
    })),
    { key: "wizard", label: t('reportDesigner.createDataTable'), hint: t('reportDesigner.table'),
      run: () => setWizardOpen(true) },
    { key: "preview", label: t('reportDesigner.previewPdf'), hint: t('reportDesigner.modePreview'),
      run: () => switchMode("preview") },
  ].filter((item) => !jumpQuery
    || normalizeSearch(`${item.label} ${item.hint}`)
      .includes(normalizeSearch(jumpQuery)));

  const workspaceStyle = {
    "--rd-left-w": `${effectiveLeftWidth}px`,
  } as React.CSSProperties;

  return (
    <div ref={rootRef}
      className={`rd-root${resizingLeft ? " rd-resizing" : ""}`}
      data-region="report.designer">
      {toolbar}
      {designerNotice && (
        <div className="rd-designer-notice" role="status"
          data-designer-notice>
          <WarningOutlined aria-hidden />
          <span>{designerNotice.text}</span>
          {designerNotice.issues && (
            <Button type="link" size="small" className="rd-notice-action"
              onClick={() => {
                setShowErrors(true);
                setDesignerNotice(null);
              }}>
              {t('reportDesigner.viewIssues')}
            </Button>
          )}
          <button type="button" className="rd-notice-close"
            aria-label={t('reportDesigner.noticeDismiss')}
            title={t('reportDesigner.noticeDismiss')}
            onClick={() => setDesignerNotice(null)}>
            ×
          </button>
        </div>
      )}
      <div ref={workspaceRef}
        style={workspaceStyle}
        className={`rd-workspace${permissionDenied
          ? " denied" : mode === "preview" ? " preview-only"
          : mode === "pageless" ? " preview" : ""}`}>
        {leftPanel}
        {leftPanel && leftResizeHandle}
        {mode === "pageless" ? (
          <section className="rd-canvas rd-canvas-pageless" data-ui-gate-dead-area="canvas" data-ui-gate-bottom-inset="28"
            aria-label={t('reportDesigner.pagelessView')}>
            <PagelessViewer value={value}
              parameters={parameterSubmitValues(
                value.parameters ?? [], paramValues)}
              feed={pagelessFeed} />
          </section>
        ) : mode === "preview" ? (
          <section className="rd-canvas rd-canvas-preview" data-ui-gate-dead-area="preview" data-ui-gate-bottom-inset="28"
            aria-label={t('reportDesigner.previewReport')}>
            {previewParamBar}
            <PreviewErrorBoundary
              fallback={(
                <div className="rd-preview" role="alert">
                  <p>{t('reportDesigner.previewUnavailable')}</p>
                  <Button size="small"
                    onClick={() => onPreview?.(value, paramValues)}>
                    {t('reportDesigner.previewRetry')}
                  </Button>
                </div>
              )}>
            <Suspense fallback={(
              <div className="rd-preview">
                <div className="rd-preview-skeleton" />
              </div>
            )}>
              <PreviewPane url={previewUrl} loading={previewLoading}
                columnHeaders={value.bands.flatMap((band) =>
                  band.elements.flatMap((element) =>
                    element.type === "TABLE" && element.table
                      ? element.table.columns
                        .filter((col) => col.visible !== false)
                        .map((col) => col.label)
                      : []))}
                error={previewError}
                onRetry={() => onPreview?.(value,
                  parameterSubmitValues(value.parameters ?? [],
                    paramValues))} />
            </Suspense>
            </PreviewErrorBoundary>
          </section>
        ) : canvas}
        {!permissionDenied && rightPanel}
      </div>
      {errorList}
      {statusBar}

      <span className="rd-sr-only" role="status" aria-live="polite">
        {dropStatus}
      </span>
      <Drawer open={versionsOpen} width={360}
        title={t('reportDesigner.versionHistory')}
        onClose={() => setVersionsOpen(false)}>
        {versionsError ? (
          <p className="rd-muted" role="alert">
            {t('reportDesigner.versionHistoryError')}
          </p>
        ) : versions === null ? (
          <p className="rd-muted">{t('reportDesigner.loading')}</p>
        ) : versions.length === 0 ? (
          <p className="rd-muted">
            {t('reportDesigner.versionHistoryEmpty')}
          </p>
        ) : (
          <ul className="rd-version-list">
            {[...versions].sort((a, b) => b.version - a.version)
              .map((v) => (
                <li key={v.version}>
                  <strong>
                    {t('reportDesigner.versionNumber', [v.version])}
                  </strong>
                  <span className="rd-field-type">
                    {v.status === "published"
                      ? t('reportDesigner.versionPublished')
                      : t('reportDesigner.versionDraft')}
                  </span>
                </li>
              ))}
          </ul>
        )}
      </Drawer>
      <TableWizard open={wizardOpen} def={value}
        dataSources={dataSources}
        onLoadSourceFields={onLoadTableSourceFields}
        onCancel={() => setWizardOpen(false)}
        onOk={(next, ref) => {
          emit(next);
          setWizardOpen(false);
          if (ref) {
            setSelection([ref]);
            setBandKey(ref.bandKey);
          }
        }} />
      <ExpressionBuilder open={exprTarget != null} def={value}
        title={exprTarget?.title ?? t('reportDesigner.expression')}
        initial={exprTarget?.initial}
        allowAggregate={exprTarget?.allowAggregate}
        allowCountIf={exprTarget?.allowCountIf}
        onCancel={() => setExprTarget(null)}
        onOk={(expr) => {
          exprTarget?.apply(expr);
          setExprTarget(null);
        }} />
      {tableMenu && primary?.type === "TABLE" && primary.table && (
        <div className="rd-context-menu" role="menu"
          style={{ left: tableMenu.x, top: tableMenu.y }}
          onMouseLeave={() => setTableMenu(null)}>
          {([
            [t('reportDesigner.insertRowInsideGroup'), () => {
              const col = primary.table!.columns.find((c) =>
                value.dataset.fields.find(
                  (f) => f.key === c.expression.ref)?.type
                  === "MONEY")
                ?? primary.table!.columns.at(-1);
              if (col) emit(addTotal(value, tableMenu.bandKey,
                tableMenu.elementKey, {
                  fieldKey: col.key,
                  aggregate: "SUM", scope: "GROUP",
                } as Parameters<typeof addTotal>[3]));
            }],
            [t('reportDesigner.insertRowOutsideGroup'), () => {
              const col = primary.table!.columns.find((c) =>
                value.dataset.fields.find(
                  (f) => f.key === c.expression.ref)?.type
                  === "MONEY")
                ?? primary.table!.columns.at(-1);
              if (col) emit(addTotal(value, tableMenu.bandKey,
                tableMenu.elementKey, {
                  fieldKey: col.key,
                  aggregate: "SUM", scope: "GRAND",
                } as Parameters<typeof addTotal>[3]));
            }],
            [t("reportTable.addColumnBefore"), () => {
              const r = addTableColumn(value, tableMenu.bandKey,
                tableMenu.elementKey, "before",
                tableColumnKey ?? primary.table!.columns[0].key);
              if (r.ok) { emit(r.def);
                if (r.columnKey) setTableColumnKey(r.columnKey); }
            }],
            [t("reportTable.addColumnAfter"), () => {
              const r = addTableColumn(value, tableMenu.bandKey,
                tableMenu.elementKey, "after",
                tableColumnKey ?? primary.table!.columns[0].key);
              if (r.ok) { emit(r.def);
                if (r.columnKey) setTableColumnKey(r.columnKey); }
            }],
          ] as [string, () => void][]).map(([label, run]) => (
            <button key={label} type="button" role="menuitem"
              onClick={() => { run(); setTableMenu(null); }}>
              {label}
            </button>
          ))}
        </div>
      )}
      <AddTotalModal open={totalOpen} def={value}
        bandKey={primaryRef?.bandKey} tableKey={primaryRef?.elementKey}
        onCancel={() => setTotalOpen(false)}
        onAdd={(total) => {
          if (primaryRef) {
            emit(addTotal(value, primaryRef.bandKey,
              primaryRef.elementKey, total));
          }
        }}
        onRemove={(fieldKey, scope) => {
          if (primaryRef) {
            emit(removeTotal(value, primaryRef.bandKey,
              primaryRef.elementKey, fieldKey, scope));
          }
        }} />
      <Modal centered width={420} open={exportOpen} title={t('reportDesigner.exportReport')}
        onCancel={() => setExportOpen(false)}
        footer={[
          <Button key="cancel" onClick={() => setExportOpen(false)}>
            {t('reportDesigner.cancel')}
          </Button>,
          <Button key="export" type="primary"
            icon={<DownloadOutlined aria-hidden />}
            disabled={missingParams.length > 0 || exportBusy
              || strictIssues.length > 0}
            loading={exportBusy}
            onClick={() => {
              // In-flight guard (QA28-G-2): double-click = one
              // request/download; host guards too.
              if (exportBusy) return;
              setExportBusy(true);
              void Promise.resolve(
                onExport?.(value, exportFormat,
                  parameterSubmitValues(value.parameters ?? [],
                    paramValues)))
                .finally(() => {
                  setExportBusy(false);
                  setExportOpen(false);
                });
            }}>
            {t('reportDesigner.export')}
          </Button>,
        ]}>
        <div className="rd-export-dialog">
          <label className="rd-row">
            <span>{t('reportDesigner.format')}</span>
            <Select value={exportFormat} className="rd-full"
              aria-label={t('reportDesigner.exportFormat')}
              onChange={(v: ReportExportFormat) => setExportFormat(v)}
              options={[
                { value: "PDF", label: EXPORT_LABEL.PDF },
                { value: "XLSX", label: EXPORT_LABEL.XLSX },
                { value: "DOCX", label: EXPORT_LABEL.DOCX },
                { value: "HTML", label: EXPORT_LABEL.HTML },
                { value: "CSV", label: EXPORT_LABEL.CSV },
                { value: "PNG", label: EXPORT_LABEL.PNG },
                { value: "RTF", label: EXPORT_LABEL.RTF },
                { value: "TEXT", label: EXPORT_LABEL.TEXT },
                { value: "ODT", label: EXPORT_LABEL.ODT },
                { value: "PPTX", label: EXPORT_LABEL.PPTX },
              ]} />
          </label>
          {strictIssues.length > 0 && (
            <p className="rd-export-warn" role="alert">
              <WarningOutlined aria-hidden /> {t(
                'reportDesigner.exportBlockedReason',
                [strictIssues[0].message, strictIssues.length])}
              {" "}
              <Button type="link" size="small"
                onClick={() => {
                  setExportOpen(false);
                  setShowErrors(true);
                }}>
                {t('reportDesigner.viewIssues')}
              </Button>
            </p>
          )}
          {strictIssues.length === 0 && dirty && (
            <p className="rd-export-warn" role="status">
              <WarningOutlined aria-hidden /> {t(
                'reportDesigner.exportUnsavedHint')}
            </p>
          )}
          {missingParams.length > 0 && (
            <p className="rd-export-warn" role="alert">
              <WarningOutlined aria-hidden /> {t('reportDesigner.missingRequiredParams', [missingParams.map((p) => p.label).join(", ")])}
            </p>
          )}
        </div>
      </Modal>
      <Modal centered width={760} open={jrxmlOpen}
        title={t('reportDesigner.jrxmlTitle')}
        onCancel={() => setJrxmlOpen(false)}
        footer={[
          <Button key="close" onClick={() => setJrxmlOpen(false)}>
            {t('reportDesigner.cancel')}
          </Button>,
          <Button key="view" loading={jrxmlBusy}
            onClick={() => {
              if (!onLoadJrxml) return;
              setJrxmlBusy(true);
              onLoadJrxml(value).then((result) => {
                  setJrxmlText(result.jrxml);
                  setJrxmlNotes(result.losses);
                })
                .catch(() => setJrxmlNotes([
                  t('reportDesigner.jrxmlHint')]))
                .finally(() => setJrxmlBusy(false));
            }}>
            {t('reportDesigner.jrxmlView')}
          </Button>,
          <Button key="download" type="primary"
            icon={<DownloadOutlined aria-hidden />}
            disabled={!jrxmlText}
            onClick={() => {
              const url = URL.createObjectURL(new Blob(
                [jrxmlText], { type: "application/xml" }));
              const link = document.createElement("a");
              link.href = url;
              link.download = `${value.key}.jrxml`;
              link.click();
              window.setTimeout(() => URL.revokeObjectURL(url), 1000);
            }}>
            {t('reportDesigner.jrxmlDownload')}
          </Button>,
        ]}>
        <p>{t('reportDesigner.jrxmlHint')}</p>
        {((value.groups ?? []).some(
            (g) => g.displayMode === "MERGE_ROWS")
          || value.bands.some((b) => b.elements.some((e) =>
            (e.table?.groups ?? []).some(
              (g) => g.displayMode === "MERGE_ROWS")))) && (
          <p role="note">
            {t('reportPanels.mergeFlattenStamp')}
          </p>
        )}
        {nativeSubDatasetViews(value).map((sub) => (
          <div key={sub.name} className="rd-subdataset"
            data-subdataset={sub.name}>
            <div className="rd-group-title">
              {t('reportDesigner.subDatasetGenerated')}
            </div>
            <p className="rd-muted">
              {t('reportDesigner.subDatasetFields')}:{" "}
              {sub.fields.length > 0
                ? sub.fields.map((f) =>
                  `${fieldDisplayLabel(f)} · ${
                    FIELD_TYPE_LABEL[f.type as never] ?? f.type}`)
                  .join(", ")
                : t('reportDesigner.nonePlaceholder')}
            </p>
            <p className="rd-muted">
              {t('reportDesigner.subDatasetParameters')}:{" "}
              {sub.parameters.length > 0
                ? sub.parameters.map((param) => param.label)
                  .join(", ")
                : t('reportDesigner.nonePlaceholder')}
            </p>
          </div>
        ))}
        <Input.TextArea readOnly value={jrxmlText} rows={16}
          aria-label={t('reportDesigner.jrxmlTitle')} />
        {jrxmlNotes.map((note) => (
          <p key={note} role="note">{note}</p>
        ))}
        {onImportJrxml && (
          <label>
            <span>{t('reportDesigner.jrxmlImport')}</span>
            <input type="file" accept=".jrxml,.xml" disabled={jrxmlBusy}
              onChange={(event) => {
                const file = event.target.files?.[0];
                event.target.value = "";
                if (!file) return;
                setJrxmlBusy(true);
                setJrxmlPreview(null);
                setJrxmlApplied(false);
                setJrxmlConfirm(false);
                file.text()
                  .then((text) => onImportJrxml(text))
                  .then((result) => {
                    // Preview first: never apply or close here.
                    setJrxmlPreview(result);
                    setJrxmlNotes([]);
                  })
                  .catch((error: unknown) => setJrxmlNotes([
                    // Reject must read as a reject (QA28-H-2):
                    // sanitized server reason, never the generic
                    // hint that was already on screen.
                    error instanceof Error && error.message
                      ? error.message
                      : t('reportDesigner.jrxmlImportFailed'),
                  ]))
                  .finally(() => setJrxmlBusy(false));
              }} />
          </label>
        )}
        {jrxmlPreview && (
          <div data-jrxml-preview="true">
            <div className="rd-group-title">
              {t('reportDesigner.jrxmlPreview')}
            </div>
            <p className="rd-muted">
              {t('reportDesigner.jrxmlInventory', [
                [
                  jrxmlPreview.inventory.name,
                  jrxmlPreview.inventory.engine,
                  jrxmlPreview.inventory.contentHash,
                  `fields=${Array.isArray(
                    jrxmlPreview.inventory.fields)
                    ? jrxmlPreview.inventory.fields.join(",") : ""}`,
                  `parameters=${Array.isArray(
                    jrxmlPreview.inventory.parameters)
                    ? jrxmlPreview.inventory.parameters.join(",")
                    : ""}`,
                  `groups=${Array.isArray(
                    jrxmlPreview.inventory.groups)
                    ? jrxmlPreview.inventory.groups.join(",") : ""}`,
                  `subdatasets=${Array.isArray(
                    jrxmlPreview.inventory.subdatasets)
                    ? jrxmlPreview.inventory.subdatasets.join(",")
                    : ""}`,
                ].filter(Boolean).join(" · "),
              ])}
            </p>
            {jrxmlPreview.losses.length > 0 && (
              <>
                <div className="rd-group-title">
                  {t('reportDesigner.jrxmlLosses')}
                </div>
                {jrxmlPreview.losses.map((loss) => (
                  <p key={loss} role="note">{loss}</p>
                ))}
              </>
            )}
            {jrxmlPreview.findings.length > 0 && (
              <>
                <div className="rd-group-title">
                  {t('reportDesigner.jrxmlFindings')}
                </div>
                {jrxmlPreview.findings.map((finding) => (
                  <p key={finding} role="alert">{finding}</p>
                ))}
              </>
            )}
            {(!jrxmlPreview.definition
              || jrxmlPreview.findings.length > 0) && (
              <p role="alert">{t('reportDesigner.jrxmlBlocked')}</p>
            )}
            {jrxmlPreview.definition
              && jrxmlPreview.findings.length === 0
              && value.bands.some((b) => b.elements.length > 0) && (
              <p role="alert">
                {t('reportDesigner.jrxmlOverwriteWarning', [value.name])}
              </p>
            )}
            {jrxmlApplied ? (
              <>
                <p role="status">
                  {t('reportDesigner.jrxmlApplied')}
                </p>
                <Button onClick={() => {
                  undo();
                  setJrxmlApplied(false);
                }}>
                  {t('reportDesigner.jrxmlUndo')}
                </Button>
              </>
            ) : (
              <>
              <Button type="primary"
                disabled={!jrxmlPreview.definition
                  || jrxmlPreview.findings.length > 0 || locked}
                onClick={() => {
                  if (!jrxmlPreview.definition) return;
                  // Overwriting the open report needs an explicit
                  // second confirm (QA28-H-9); cancel below has
                  // no side effect.
                  const hasContent = value.bands.some(
                    (b) => b.elements.length > 0);
                  if (hasContent && !jrxmlConfirm) {
                    setJrxmlConfirm(true);
                    return;
                  }
                  // Imported permissions never apply: keep the
                  // current report's permissions/ACL untouched.
                  const { permissions: _imported, ...rest } =
                    jrxmlPreview.definition;
                  emit(value.permissions
                    ? { ...rest, permissions: value.permissions }
                    : rest);
                  setSelection([]);
                  setJrxmlApplied(true);
                  setJrxmlConfirm(false);
                }}>
                {jrxmlConfirm
                  ? t('reportDesigner.jrxmlOverwriteConfirm')
                  : t('reportDesigner.jrxmlApply')}
              </Button>
              {jrxmlConfirm && (
                <Button onClick={() => {
                  setJrxmlConfirm(false);
                  setJrxmlPreview(null);
                  setJrxmlNotes([]);
                }}>
                  {t('reportDesigner.cancel')}
                </Button>
              )}
              </>
            )}
          </div>
        )}
      </Modal>
      <Modal open={pendingSource != null}
        title={t('reportDesigner.sourceSwitchTitle')}
        okText={t('reportDesigner.sourceSwitchConfirm')}
        cancelText={t('reportDesigner.cancel')}
        onCancel={() => setPendingSource(null)}
        onOk={() => {
          if (!pendingSource) return;
          const key = pendingSource;
          setPendingSource(null);
          emit({ ...value, dataset: { ...value.dataset, sourceKey: key } });
          onDataSourceChange?.(key);
        }}>
        <p>{t('reportDesigner.sourceSwitchBody')}</p>
      </Modal>
      <Modal open={templatePending != null} title={t('reportDesigner.applyTemplate')}
        okText={t('reportDesigner.apply')} cancelText={t('reportDesigner.cancel')}
        okButtonProps={{ icon: <PlayCircleOutlined aria-hidden /> }}
        onCancel={() => setTemplatePending(null)}
        onOk={() => {
          if (templatePending) {
            emit(applyTemplate(value, templatePending));
            setSelection([]);
          }
          setTemplatePending(null);
        }}>
        <p>
          {t('reportDesigner.applyTemplateConfirm', [templatePending ? TEMPLATE_LABEL[templatePending] : ""])}
        </p>
      </Modal>
      <Modal open={paramDraft != null}
        title={paramDraft && (value.parameters ?? [])
          .some((p) => p.key === paramDraft.key)
          ? t('reportDesigner.editParameter') : t('reportDesigner.addParameter')}
        okText={t('reportDesigner.saveParameter')} cancelText={t('reportDesigner.cancel')}
        okButtonProps={{ disabled: Boolean(!paramDraft?.label.trim()
          || (paramDraft?.label.length ?? 0)
            > REPORT_LIMITS.parameterLabelMaxLength
          || (paramDraft?.options ?? []).length
            > REPORT_LIMITS.parameterOptionsMax
          || (paramDraft != null && !paramDraft.multiValue
            && !isValidParameterDefault(paramDraft.type,
              paramDraft.defaultValue, paramDraft.options))
          || ((paramDraft?.type === "ENUM" || paramDraft?.dependsOn)
            && (paramDraft.options ?? []).some(
              (o) => o.value === "" || !o.label.trim()
                || (paramDraft.dependsOn
                  && (o.parentValue === undefined
                    || o.parentValue === ""))))
          || ((paramDraft?.type === "ENUM" || paramDraft?.dependsOn)
            && (paramDraft.options ?? []).length === 0)) }}
        onCancel={() => setParamDraft(null)}
        onOk={() => {
          if (!paramDraft) return;
          const existing = (value.parameters ?? [])
            .some((p) => p.key === paramDraft.key);
          emit({
            ...value,
            parameters: existing
              ? (value.parameters ?? []).map((p) =>
                p.key === paramDraft.key ? paramDraft : p)
              : [...(value.parameters ?? []), paramDraft],
          });
          setParamDraft(null);
        }}>
        {paramDraft && (
          <div className="rd-wizard-single">
            <label className="rd-row">
              <span>{t('reportDesigner.label')}</span>
              <Input size="small" value={paramDraft.label}
                maxLength={REPORT_LIMITS.parameterLabelMaxLength}
                placeholder={t('reportDesigner.parameterLabelExample')}
                onChange={(e) => setParamDraft({
                  ...paramDraft, label: e.target.value,
                })} />
            </label>
            <label className="rd-row">
              <span>{t('reportDesigner.type')}</span>
              <Select size="small" value={paramDraft.type}
                aria-label={t('reportDesigner.type')}
                options={Object.entries(PARAM_TYPE_LABEL)
                  .map(([v, label]) => ({ value: v, label }))}
                onChange={(type) => setParamDraft({
                  ...paramDraft, type,
                  // ENUM binds only declared options; seed one
                  // row so the closed set is authored, not implied.
                  options: type === "ENUM" || paramDraft.dependsOn
                    ? (paramDraft.options?.length
                        ? paramDraft.options
                        : [{ value: "", label: "" }])
                    : undefined,
                  multiValue: ["ENUM", "STRING", "NUMBER",
                      "RECORD_REF"].includes(type)
                    ? paramDraft.multiValue : undefined,
                  defaultValue: type === "DATE_RANGE"
                    || !isValidParameterDefault(type,
                      paramDraft.defaultValue,
                      type === "ENUM" ? paramDraft.options : undefined)
                    ? undefined : paramDraft.defaultValue,
                  filter: paramDraft.filter
                    ? { ...paramDraft.filter,
                        op: paramDraft.multiValue
                            && ["ENUM", "STRING", "NUMBER",
                              "RECORD_REF"].includes(type)
                          ? "IN"
                          : type === "DATE_RANGE" ? "RANGE"
                            : ["IN", "RANGE"].includes(
                                paramDraft.filter.op)
                              ? "EQ" : paramDraft.filter.op }
                    : undefined,
                })} />
            </label>
            {!paramDraft.multiValue
              && paramDraft.type !== "DATE_RANGE" && (
            <label className="rd-row">
              <span>{t('reportDesigner.defaultValue')}</span>
              {paramDraft.type === "ENUM" ? (
                <Select size="small" allowClear
                  aria-label={t('reportDesigner.defaultValue')}
                  value={paramDraft.defaultValue == null
                    ? undefined : String(paramDraft.defaultValue)}
                  options={(paramDraft.options ?? [])
                    .filter((o) => o.value !== "")
                    .map((o) => ({ value: String(o.value),
                      label: o.label }))}
                  onChange={(defaultValue) => setParamDraft({
                    ...paramDraft,
                    defaultValue: defaultValue || undefined,
                  })} />
              ) : paramDraft.type === "BOOLEAN" ? (
                <Select size="small" allowClear
                  aria-label={t('reportDesigner.defaultValue')}
                  value={paramDraft.defaultValue == null
                    ? undefined : String(paramDraft.defaultValue)}
                  options={[{ value: "true", label: "true" },
                    { value: "false", label: "false" }]}
                  onChange={(defaultValue) => setParamDraft({
                    ...paramDraft,
                    defaultValue: defaultValue === undefined
                      ? undefined : defaultValue === "true",
                  })} />
              ) : paramDraft.type === "NUMBER" ? (
                <InputNumber size="small"
                  aria-label={t('reportDesigner.defaultValue')}
                  value={typeof paramDraft.defaultValue === "number"
                    ? paramDraft.defaultValue : undefined}
                  onChange={(defaultValue) => setParamDraft({
                    ...paramDraft,
                    defaultValue: defaultValue ?? undefined,
                  })} />
              ) : (
                <Input size="small"
                  value={paramDraft.defaultValue == null
                      || typeof paramDraft.defaultValue === "object"
                    ? "" : String(paramDraft.defaultValue)}
                  onChange={(e) => setParamDraft({
                    ...paramDraft,
                    defaultValue: e.target.value || undefined,
                  })} />
              )}
            </label>
            )}
            {["ENUM", "STRING", "NUMBER", "RECORD_REF"]
                .includes(paramDraft.type) && (
              <Checkbox checked={paramDraft.multiValue ?? false}
                onChange={(e) => setParamDraft({
                  ...paramDraft,
                  multiValue: e.target.checked || undefined,
                  defaultValue: undefined,
                  filter: paramDraft.filter
                    ? { ...paramDraft.filter,
                        op: e.target.checked ? "IN" : "EQ" }
                    : undefined,
                })}>
                {t('reportDesigner.paramMultiValue')}
              </Checkbox>
            )}
            <label className="rd-row">
              <span>{t('reportDesigner.paramDependsOn')}</span>
              <Select size="small" allowClear
                aria-label={t('reportDesigner.paramDependsOn')}
                placeholder={t('reportDesigner.paramDependsOnNone')}
                value={paramDraft.dependsOn}
                options={(value.parameters ?? [])
                  .filter((_p, index) => {
                    const own = (value.parameters ?? [])
                      .findIndex((x) => x.key === paramDraft.key);
                    return own === -1 || index < own;
                  })
                  .map((p) => ({ value: p.key, label: p.label }))}
                onChange={(dependsOn) => setParamDraft({
                  ...paramDraft,
                  dependsOn: dependsOn || undefined,
                  options: dependsOn
                    ? (paramDraft.options?.length
                        ? paramDraft.options
                        : [{ value: "", label: "",
                            parentValue: "" }])
                    : paramDraft.type === "ENUM"
                      ? (paramDraft.options ?? []).map(
                          ({ parentValue: _drop, ...rest }) =>
                            rest)
                      : undefined,
                })} />
            </label>
            {(paramDraft.type === "ENUM"
              || paramDraft.dependsOn) && (
              <>
                <div className="rd-group-title">
                  {t('reportDesigner.paramOptions')}
                </div>
                {(paramDraft.options ?? []).map((option, i) => (
                  <div key={i} className="rd-prop-list-row">
                    <Input size="small" className="rd-grow"
                      aria-label={t('reportDesigner.paramOptionValue', [i + 1])}
                      value={String(option.value)}
                      onChange={(e) => setParamDraft({
                        ...paramDraft,
                        options: (paramDraft.options ?? []).map(
                          (o, j) => j === i
                            ? { ...o, value: e.target.value } : o),
                      })} />
                    <Input size="small" className="rd-grow"
                      maxLength={
                        REPORT_LIMITS.parameterOptionLabelMaxLength}
                      aria-label={t('reportDesigner.paramOptionLabel', [i + 1])}
                      value={option.label}
                      onChange={(e) => setParamDraft({
                        ...paramDraft,
                        options: (paramDraft.options ?? []).map(
                          (o, j) => j === i
                            ? { ...o, label: e.target.value } : o),
                      })} />
                    {paramDraft.dependsOn && (
                      <Input size="small" className="rd-grow"
                        aria-label={t('reportDesigner.paramOptionParentValue', [i + 1])}
                        value={String(option.parentValue ?? "")}
                        onChange={(e) => setParamDraft({
                          ...paramDraft,
                          options: (paramDraft.options ?? []).map(
                            (o, j) => j === i
                              ? { ...o,
                                  parentValue: e.target.value }
                              : o),
                        })} />
                    )}
                    <Button size="small" type="text" danger
                      aria-label={t('reportDesigner.removeParamOption', [i + 1])}
                      icon={<DeleteOutlined aria-hidden />}
                      onClick={() => setParamDraft({
                        ...paramDraft,
                        options: (paramDraft.options ?? [])
                          .filter((_o, j) => j !== i),
                      })} />
                  </div>
                ))}
                <Button size="small" icon={<PlusOutlined aria-hidden />}
                  disabled={!canAdd((paramDraft.options ?? []).length,
                    REPORT_LIMITS.parameterOptionsMax)}
                  onClick={() => setParamDraft({
                    ...paramDraft,
                    options: [...(paramDraft.options ?? []),
                      { value: "", label: "" }],
                  })}>
                  {t('reportDesigner.addParamOption')}
                </Button>
              </>
            )}
            <label className="rd-row">
              <span>{t('reportDesigner.paramFilterField')}</span>
              <Select size="small" allowClear showSearch
                aria-label={t('reportDesigner.paramFilterField')}
                placeholder={t('reportDesigner.paramFilterNone')}
                value={paramDraft.filter?.field}
                options={value.dataset.fields.map((f) => ({
                  value: f.key, label: fieldDisplayLabel(f) }))}
                onChange={(field) => setParamDraft({
                  ...paramDraft,
                  filter: field
                    ? { field, op: paramDraft.multiValue ? "IN"
                        : paramDraft.type === "DATE_RANGE"
                          ? "RANGE"
                          : paramDraft.filter?.op
                              && !["IN", "RANGE"].includes(
                                paramDraft.filter.op)
                            ? paramDraft.filter.op : "EQ" }
                    : undefined,
                })} />
            </label>
            {paramDraft.filter && (
              <label className="rd-row">
                <span>{t('reportDesigner.paramFilterOp')}</span>
                <Select size="small"
                  aria-label={t('reportDesigner.paramFilterOp')}
                  disabled={Boolean(paramDraft.multiValue)
                    || paramDraft.type === "DATE_RANGE"}
                  value={paramDraft.filter.op}
                  options={FILTER_OPERATORS
                    .filter((op) => paramDraft.multiValue
                      ? op === "IN"
                      : paramDraft.type === "DATE_RANGE"
                        ? op === "RANGE"
                        : op !== "IN" && op !== "RANGE")
                    .map((op) => ({ value: op, label: op }))}
                  onChange={(op) => setParamDraft({
                    ...paramDraft,
                    filter: { ...paramDraft.filter!, op },
                  })} />
              </label>
            )}
            <Checkbox checked={paramDraft.required}
              onChange={(e) => setParamDraft({
                ...paramDraft, required: e.target.checked,
              })}>
              {t('reportDesigner.requiredForPreview')}
            </Checkbox>
            <Checkbox checked={paramDraft.sensitive ?? false}
              onChange={(e) => setParamDraft({
                ...paramDraft,
                sensitive: e.target.checked || undefined,
              })}>
              {t('reportDesigner.paramSensitive')}
            </Checkbox>
          </div>
        )}
      </Modal>
      <Modal open={permissionDraft != null} centered width={520}
        title={t('reportDesigner.permissions')}
        onCancel={closePermissionDialog}
        footer={(
          <div className="rd-permission-dialog-footer">
            <Button disabled={locked || !canManageReportAcl}
              onClick={() => setPermissionDraft(
                emptyPermissionDraft())}>
              {t('reportDesigner.permissionResetDefault')}
            </Button>
            <span className="rd-permission-dialog-actions">
              <Button onClick={closePermissionDialog}>
                {t('reportDesigner.cancel')}
              </Button>
              <Button type="primary"
                disabled={locked || !canManageReportAcl}
                onClick={() => {
                  if (!permissionDraft) return;
                  emit(applyPermissionDraft(
                    value, permissionDraft));
                  closePermissionDialog();
                }}>
                {t('reportDesigner.save')}
              </Button>
            </span>
          </div>
        )}>
        {permissionDraft && (
          <div className="rd-permission-dialog">
            <p className="rd-muted">
              {canManageReportAcl
                ? t('reportDesigner.permissionDialogHint')
                : t('reportDesigner.permissionsAdminOnly')}
            </p>
            {REPORT_PERMISSION_ACTIONS.map((action) => {
              const label = permissionLabel(action);
              const draftState = permissionSummary(
                applyPermissionDraft(value, permissionDraft)
                  .permissions);
              return (
                <label key={action} className="rd-row">
                  <span>{label}</span>
                  <span className="rd-permission-dialog-field">
                    <Select size="small" className="rd-grow"
                      mode="tags"
                      disabled={locked || !canManageReportAcl}
                      aria-label={`${t(
                        'reportDesigner.permissions')} ${label}`}
                      placeholder={t(
                        'reportDesigner.permissionGroupsPlaceholder')}
                      value={permissionDraft[action]}
                      options={[]}
                      onChange={(groups: string[]) =>
                        setPermissionDraft({
                          ...permissionDraft,
                          [action]: groups,
                        })} />
                    <span className="rd-muted rd-permission-caption">
                      {permissionDraft[action].length > 0
                        ? ""
                        : draftState.changed
                          ? t('reportDesigner.permissionRowDenied')
                          : t('reportDesigner.permissionRowGeneral')}
                    </span>
                  </span>
                </label>
              );
            })}
          </div>
        )}
      </Modal>
      <Modal open={variableDraft != null}
        title={t('reportDesigner.editVariable')}
        okText={t('reportDesigner.saveParameter')}
        cancelText={t('reportDesigner.cancel')}
        onCancel={() => setVariableDraft(null)}
        onOk={() => {
          if (!variableDraft) return;
          emit(patchVariable(value, variableDraft.key, variableDraft));
          setVariableDraft(null);
        }}>
        {variableDraft && (
          <div className="rd-wizard-single">
            <p className="rd-muted">
              {expressionLabel(value,
                { kind: "VARIABLE", ref: variableDraft.key })}
            </p>
            <label className="rd-row">
              <span>{t('reportDesigner.variableCalculation')}</span>
              <Select size="small" value={variableDraft.calculation}
                aria-label={t('reportDesigner.variableCalculation')}
                options={VARIABLE_CALCULATIONS.map((calculation) => ({
                  value: calculation,
                  label: calculation === "NONE"
                    ? t('reportDesigner.calculationNone')
                    : AGGREGATE_LABEL[calculation] ?? calculation,
                }))}
                onChange={(calculation) => setVariableDraft({
                  ...variableDraft, calculation })} />
            </label>
            <label className="rd-row">
              <span>{t('reportDesigner.variableResetScope')}</span>
              <Select size="small" value={variableDraft.resetScope}
                aria-label={t('reportDesigner.variableResetScope')}
                options={VARIABLE_SCOPES.map((scope) => ({
                  value: scope,
                  label: t(scope === "REPORT"
                    ? 'reportDesigner.scopeReport'
                    : scope === "PAGE"
                      ? 'reportDesigner.scopePage'
                      : 'reportDesigner.scopeGroup'),
                }))}
                onChange={(resetScope) => setVariableDraft({
                  ...variableDraft, resetScope,
                  resetGroup: resetScope === "GROUP"
                    ? variableDraft.resetGroup
                      ?? value.groups?.[0]?.key
                    : undefined,
                })} />
            </label>
            {variableDraft.resetScope === "GROUP" && (
              <label className="rd-row">
                <span>{t('reportDesigner.variableResetGroup')}</span>
                <Select size="small" value={variableDraft.resetGroup}
                  aria-label={t('reportDesigner.variableResetGroup')}
                  placeholder={t('reportDesigner.chooseGroup')}
                  options={(value.groups ?? []).map((group) => ({
                    value: group.key,
                    label: group.label
                      ?? fieldLabel(value, group.field),
                  }))}
                  onChange={(resetGroup) => setVariableDraft({
                    ...variableDraft, resetGroup })} />
              </label>
            )}
            <label className="rd-row">
              <span>{t('reportDesigner.variableIncrementScope')}</span>
              <Select size="small"
                value={variableDraft.incrementScope ?? ""}
                aria-label={t('reportDesigner.variableIncrementScope')}
                options={[
                  { value: "",
                    label: t('reportDesigner.scopeRecord') },
                  ...VARIABLE_SCOPES.map((scope) => ({
                    value: scope,
                    label: t(scope === "REPORT"
                      ? 'reportDesigner.scopeReport'
                      : scope === "PAGE"
                        ? 'reportDesigner.scopePage'
                        : 'reportDesigner.scopeGroup'),
                  })),
                ]}
                onChange={(incrementScope) => setVariableDraft({
                  ...variableDraft,
                  incrementScope: incrementScope || undefined,
                  incrementGroup: incrementScope === "GROUP"
                    ? variableDraft.incrementGroup
                      ?? value.groups?.[0]?.key
                    : undefined,
                })} />
            </label>
            {variableDraft.incrementScope === "GROUP" && (
              <label className="rd-row">
                <span>{t('reportDesigner.variableIncrementGroup')}</span>
                <Select size="small"
                  value={variableDraft.incrementGroup}
                  aria-label={t('reportDesigner.variableIncrementGroup')}
                  placeholder={t('reportDesigner.chooseGroup')}
                  options={(value.groups ?? []).map((group) => ({
                    value: group.key,
                    label: group.label
                      ?? fieldLabel(value, group.field),
                  }))}
                  onChange={(incrementGroup) => setVariableDraft({
                    ...variableDraft, incrementGroup })} />
              </label>
            )}
            <label className="rd-row">
              <span>{t('reportDesigner.variableEvaluationTime')}</span>
              <Select size="small" value={variableDraft.evaluationTime}
                aria-label={t('reportDesigner.variableEvaluationTime')}
                options={VARIABLE_EVALUATION_TIMES.map((time) => ({
                  value: time,
                  label: t(time === "NOW"
                    ? 'reportDesigner.evaluationNow'
                    : time === "PAGE"
                      ? 'reportDesigner.scopePage'
                      : time === "GROUP"
                        ? 'reportDesigner.scopeGroup'
                        : 'reportDesigner.scopeReport'),
                }))}
                onChange={(evaluationTime) => setVariableDraft({
                  ...variableDraft, evaluationTime })} />
            </label>
          </div>
        )}
      </Modal>
      <Modal open={jumpOpen} title={t('reportDesigner.quickFind')} footer={null}
        onCancel={() => setJumpOpen(false)}>
        <Input autoFocus allowClear
          prefix={<SearchOutlined aria-hidden />}
          placeholder={t('reportDesigner.quickFindPlaceholder')}
          aria-label={t('reportDesigner.quickFind')} value={jumpQuery}
          onChange={(e) => setJumpQuery(e.target.value)} />
        <div className="rd-jump-list">
          {jumpItems.slice(0, 12).map((item) => (
            <button key={item.key} type="button" className="rd-error-row"
              onClick={() => {
                item.run();
                setJumpOpen(false);
                setJumpQuery("");
              }}>
              <span className="rd-field-name">{item.label}</span>
              <small>{item.hint}</small>
            </button>
          ))}
          {jumpItems.length === 0 && (
            <p className="rd-muted">{t('reportDesigner.noMatchingResults')}</p>
          )}
        </div>
      </Modal>
      <Modal open={shortcutsOpen} title={t('reportDesigner.shortcuts')} footer={null}
        onCancel={() => setShortcutsOpen(false)}>
        <div className="rd-shortcuts">
          {[
            ["Ctrl+K", t('reportDesigner.quickFind')], ["Ctrl+S", t('reportDesigner.save')],
            ["Ctrl+Z / Ctrl+Y", t('reportDesigner.undoRedoShortcutLabel')],
            ["Ctrl+C / X / V", t('reportDesigner.copyCutPaste')],
            ["Ctrl+D", t('reportDesigner.duplicate')], ["Ctrl+A", t('reportDesigner.selectWholeBand')],
            ["Delete", t('reportDesigner.delete')], ["F2", t('reportDesigner.editContentInline')],
            ["Tab / Shift+Tab", t('reportDesigner.browseElements')],
            [t('reportDesigner.arrowKeys'), t('reportDesigner.move1mm')],
            [t('reportDesigner.shiftArrowKeys'), t('reportDesigner.resize')],
            [t('reportDesigner.altArrowKeys'), t('reportDesigner.move01mm')],
            ["Esc", t('reportDesigner.clearSelection')], ["Ctrl+P", t('reportDesigner.modePreview')],
            ["Ctrl+0", t('reportDesigner.fitPage')], ["Ctrl + / −", t('reportDesigner.zoomInOut')],
          ].map(([key, label]) => (
            <div key={key} className="rd-shortcut-row">
              <kbd>{key}</kbd><span>{label}</span>
            </div>
          ))}
        </div>
      </Modal>
    </div>
  );
}

function AddTotalModal({ open, def, bandKey, tableKey, onCancel,
  onAdd, onRemove }: {
  open: boolean;
  def: ReportDefinition;
  bandKey?: string;
  tableKey?: string;
  onCancel: () => void;
  onAdd: (total: {
    fieldKey: string; aggregate: Aggregate; scope: "GROUP" | "GRAND";
  }) => void;
  onRemove: (fieldKey: string, scope: "GROUP" | "GRAND") => void;
}) {
  useLocale();
  const table = def.bands.find((b) => b.key === bandKey)
    ?.elements.find((e) => e.key === tableKey);
  // Detail (child-line) and own-dataset table fields are total
  // candidates too: looking only at def.dataset.fields hid the
  // amount column of a master-detail table (R2 S11).
  const allFields = [...def.dataset.fields,
    ...(def.dataset.detail?.fields ?? []),
    ...(table?.table?.dataset?.fields ?? []),
    ...(table?.table?.dataset?.detail?.fields ?? [])];
  const numeric = (table?.table?.columns ?? []).filter((c) => {
    const field = allFields.find((f) => f.key === c.key);
    return field?.type === "NUMBER" || field?.type === "MONEY";
  });
  const [fieldKey, setFieldKey] = useState<string | undefined>();
  const [scope, setScope] = useState<"GROUP" | "GRAND">("GRAND");
  const [aggregate, setAggregate] = useState<Aggregate>("SUM");
  useEffect(() => {
    if (open) setFieldKey(numeric[0]?.key);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open]);
  const existing = numeric.flatMap((column) => {
    const rows: { fieldKey: string; label: string;
      scope: "GROUP" | "GRAND" }[] = [];
    if (column.footerExpression?.function) {
      rows.push({
        fieldKey: column.key, scope: "GRAND",
        label: t('reportDesigner.grandTotalRow', [AGGREGATE_LABEL[column.footerExpression.function], column.label]),
      });
    }
    for (const variable of def.variables ?? []) {
      if (variable.resetScope === "GROUP"
        && variable.expression?.ref === column.key) {
        rows.push({
          fieldKey: column.key, scope: "GROUP",
          label: t('reportDesigner.groupTotalRow', [AGGREGATE_LABEL[variable.calculation], column.label]),
        });
      }
    }
    return rows;
  });
  return (
    <Modal open={open} title={t('reportDesigner.addTotal')} okText={t('reportDesigner.add')} cancelText={t('reportDesigner.close')}
      okButtonProps={{ disabled: !fieldKey
        || (scope === "GROUP" && (def.groups ?? []).length === 0) }}
      onCancel={onCancel}
      onOk={() => {
        if (fieldKey) onAdd({ fieldKey, aggregate, scope });
        onCancel();
      }}>
      <div className="rd-wizard-single">
        {numeric.length === 0 && (
          <p className="rd-muted">{t('reportDesigner.noNumericColumns')}</p>
        )}
        <label className="rd-row">
          <span>{t('reportDesigner.column')}</span>
          <Select size="small" value={fieldKey} aria-label={t('reportDesigner.totalColumn')}
            options={numeric.map((c) => ({ value: c.key, label: c.label }))}
            onChange={setFieldKey} />
        </label>
        <label className="rd-row">
          <span>{t('reportDesigner.scope')}</span>
          <Segmented size="small" value={scope}
            aria-label={t('reportDesigner.scope')}
            onChange={(v) => setScope(v as "GROUP" | "GRAND")}
            options={[
              { value: "GROUP", label: t('reportDesigner.groupSubtotalScope'),
                disabled: (def.groups ?? []).length === 0 },
              { value: "GRAND", label: t('reportDesigner.grandTotalScope') },
            ]} />
        </label>
        <label className="rd-row">
          <span>{t('reportDesigner.calculation')}</span>
          <Select size="small" value={aggregate} aria-label={t('reportDesigner.calculation')}
            options={Object.entries(AGGREGATE_LABEL)
              .map(([v, label]) => ({ value: v, label }))}
            onChange={(v) => setAggregate(v as Aggregate)} />
        </label>
        {existing.length > 0 && (
          <>
            <div className="rd-group-title">{t('reportDesigner.existingTotals')}</div>
            {existing.map((row, i) => (
              <div key={i} className="rd-field">
                <CalculatorOutlined aria-hidden />
                <span className="rd-field-name">{row.label}</span>
                <Tooltip title={t('reportDesigner.removeThisTotal')}>
                  <Button type="text" size="small" danger
                    aria-label={t('reportDesigner.removeThisTotal')}
                    icon={<DeleteOutlined aria-hidden />}
                    onClick={() => onRemove(row.fieldKey, row.scope)} />
                </Tooltip>
              </div>
            ))}
          </>
        )}
      </div>
    </Modal>
  );
}
