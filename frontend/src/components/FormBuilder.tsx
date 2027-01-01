import { t as tr } from '../i18n';
import React, {
  DragEvent,
  useCallback,
  useDeferredValue,
  useEffect,
  useMemo,
  useRef,
  useState,
} from 'react';
import { Identity } from '../api/types';
import {
  builderDraftKey, clearBuilderDraft, decideBuilderDraft,
  readBuilderDraft, writeBuilderDraft,
} from './formBuilderDraft';
import {
  clearBuilderHistory, createBuilderHistory, jsonEditorText,
  recordBuilderHistory, redoBuilderHistory, undoBuilderHistory,
} from './builderHistory';
import {
  draftStatus, formatDraftTime, liveDefinitionProblems,
  mergeLocalTreeProblems, resolveProblemElementId,
  reviewDeployChanges, shouldWarnBeforeUnload,
  unconfiguredProblems,
} from './builderLifecycle';
import {
  ColumnExtraFieldsEditor, DatatableExtrasEditor, QueryDatasourceEditor,
  RuleBadgeColorField, StaticItemsEditor,
} from './ListViewPanelEditors';
import { parsePollingInput } from '../formspike/listViewPanel';
import { switchPageDatasourceKind } from '../formspike/pageUnify';
import { workspaceAppApi } from './workspaceapp/api';
import { designApi } from '../api/design';
import { mountPageInConfig, pageHash } from './workspaceapp/logic';
import {
  simulatedGroups, viewAsBlocked, ViewAsMode,
} from '../formspike/actions';
import { DS_TOKENS } from '../designSystem';
import { matchesSearch } from '../searchText';
import { nearestInsertionIndex } from './canvasDrop';
import {
  CloseOutlined, DeleteOutlined, DesktopOutlined, MinusOutlined,
  UpOutlined,
  ArrowDownOutlined, ArrowUpOutlined, CopyOutlined,
  DownOutlined, MobileOutlined, RedoOutlined, RightOutlined,
  RocketOutlined, TabletOutlined, UndoOutlined,
  EyeInvisibleOutlined, EyeOutlined, SettingOutlined,
  ClockCircleOutlined, EnvironmentOutlined, FileTextOutlined,
  MailOutlined,
  QrcodeOutlined,
  PlusOutlined, ReloadOutlined, FolderOpenOutlined, FileAddOutlined,
  SwapOutlined,
} from '@ant-design/icons';
import { Drawer } from 'antd';
import { DataSourcePicker } from './datasource/DataSourcePicker';
import {
  ChangedDot, InspectorRow, InspectorSection, PairedSelect,
} from './InspectorSection';
import {
  breadcrumbVisible, inheritedState, relevantInspectorSections,
  sectionChangedKeys, sectionResetPatch,
  type InspectorSectionId,
} from '../formspike/inspector';
import {
  QueryBuilderPropertyEditor, RichTextPropertyEditor, WizardPropertyEditor,
} from './elements/P0ePropertyEditors';
import {
  BuilderCanvasControls, BuilderModeToggle, BuilderPanelRail, CanvasZoom,
  Hint, ScrollCue, useToastNotice,
  toastSuccess,
  toastError,} from './ui';
import {
  Btn, CheckboxField, Chip, IconBtn as DsIconBtn, SelectField,
  TextAreaField, TextField,
} from '../ui';
import { normalizeDatasource, parseFormDefinition } from '../formspike/antdAdapter';
import { modelTypesApi } from './modeltypes/api';
import type { ActionContent } from './modeltypes/logic';
import {
  describeError, documentsApi, FormApiError, workApi,
  type DocumentDefinition,
} from '../formspike/api';
import {
  attachmentConfig, parseExtensionsInput,
} from '../formspike/attachment';
import { normalizeDefinitions } from './documents/logic';
import {
  buildSimpleCondition,
  canInsertInto,
  componentBreadcrumb,
  collectVariables,
  createComponent,
  createOutcome,
  singleTextValue,
  withSingleText,
  duplicateComponent,
  findComponent,
  findParentList,
  insertComponentAt,
  isComplexCondition,
  localizedValue,
  columnProblems,
  moveColumn,
  moveComponentTo,
  moveOutcome,
  moveSibling,
  nextColumnName,
  outcomeProblems,
  PALETTE,
  PALETTE_GROUPS,
  paletteGroupOf,
  paletteIcon,
  parseSimpleCondition,
  patchSection,
  previewDataFromValues,
  reconcilePreviewData,
  removeComponent,
  removeOutcome,
  canvasDisplayText,
  searchPalette,
  shortPaletteLabel,
  SIMPLE_CONDITION_OPS,
  SimpleConditionOp,
  updateComponent,
  updateOutcome,
  withLocalizedValue,
} from '../formspike/builder';
import { FormHandlers } from '../formspike/env';
import {
  extractProblems,
  FormDefinitionSummary,
  FormProblem,
  normalizeFormDefinition,
  normalizeUnifiedPageDefinition,
} from '../formspike/normalize';
import {
  BadgeLevel,
  ComponentType,
  Condition,
  Datasource,
  FormComponent,
  FormSchema,
  isContainerComponent,
  isDisplayComponent,
  layoutOffset,
  layoutSpan,
  Locale,
  BUTTON_SIZES, BUTTON_VARIANTS, ButtonSize, ButtonVariant,
  ComponentStyle, PickerKind, resolveLabel, STYLE_CLASSES, StyleClass,
  ComponentValidation, FormAction, FORM_ACTION_KINDS, VALIDATION_TYPES,
  ATTACHMENT_ALLOW_DELETE, ATTACHMENT_PREVIEW_TYPES,
  AttachmentAllowDelete, AttachmentPreviewType, GalleryScopeType,
  FormTab, RecordBinding, PROPERTY_FIELD_TYPES, PropertyField,
  MiniChartKind, OrgChartNode, PRESENCE_STATES, PresenceState,
  PropertyFieldType, SplitterConfig, TabConfig,
} from '../formspike/schema';
import {
  componentClassName, componentCssStyle, isButtonComponent,
  mockButtonClass, supportsStyle,
} from '../formspike/styling';
import { AntdFormView } from './AntdFormView';
import { GridOverlay, GridHighlight } from './GridOverlay';
import { FormProblems } from './FormProblems';
import { PaletteTypeIcon } from './PaletteIcons';
import {
  ADVANCED_BOUNDARY, BuilderComplexity, clampPanelWidth,
  COMPLEXITY_STORAGE_KEY, findAdvancedConfig, isSimplePaletteType,
  PALETTE_BLOCKS, PaletteBlock, PANEL_WIDTH_STORAGE_KEY, readComplexity,
  readPanelWidths, SIMPLE_PALETTE_DESCRIPTIONS, simplePaletteItems,
  switchModelHash,
} from './builderShell';
import { CanonicalIcon } from '../icons';
import { AssignmentTargetPicker } from './assignment/AssignmentTargetPicker';
import {
  AssignmentTargetType, parseAssignmentTarget,
  serializeAssignmentTarget,
} from './assignment/assignmentTarget';
import { supportsRecordBinding } from '../formspike/recordBinding';
import { compilePattern } from '../formspike/validation';
import {
  applyValidationPreset, blankDefinition, samplePreviewValues,
  withSamplePreviewSchema,
} from '../formspike/pageformResidual';
import {
  RecordBindingEditor, ValueSourceEditor,
} from './RecordFieldEditors';
import { KanbanCalendarEditor } from './elements/KanbanCalendarEditor';
import { AllocationPanelEditor } from './elements/AllocationPanelEditor';

// Builder kéo-thả tự xây trên schema riêng (KHÔNG editor ngoài: editor đó sửa
// antd schema, còn nguồn sự thật ở đây là schema của mình). HTML5 drag-drop
// thuần, không thêm dependency.
// WYSIWYG: danh sách canvas kéo-thả nằm cạnh/trên preview antd thật
// (AntdFormView qua adapter) cập nhật trực tiếp — không overlay lên DOM của
// antd vì DOM đó do renderer sinh ra, overlay theo tọa độ sẽ vỡ khi antd
// đổi layout/theme. Canvas là nơi chọn/sắp xếp, preview là bản render thật.

type DragPayload =
  | { kind: 'palette'; type: ComponentType }
  | { kind: 'move'; id: string; type: ComponentType };

/** Danh sách mục có nhãn của tabs/wizard/accordion (rỗng nếu không phải). */
function sectionListOf(component: FormComponent) {
  if (component.type === 'tabs') return component.tabs ?? [];
  if (component.type === 'wizard') return component.steps ?? [];
  if (component.type === 'accordion' || component.type === 'splitter') {
    return component.sections ?? [];
  }
  return [];
}

function sectionNoun(type: ComponentType): string {
  if (type === 'wizard') return tr('formBuilder.step');
  if (type === 'accordion') return tr('formBuilder.item');
  return tr('formBuilder.tabSection');
}

/** Điểm thả: danh sách gốc (parentId null) hoặc trong container/tab. */
interface DropTarget {
  parentId: string | null;
  tabIndex?: number;
  listKey?: 'components' | 'detailComponents';
  index: number;
}

const dropKey = (target: DropTarget): string =>
  `${target.parentId ?? 'root'}:${target.tabIndex ?? ''}`
  + `:${target.listKey ?? ''}:${target.index}`;

/* F6 form-builder (2026-12-23): scroll cue palette/thuộc tính phải
   nhìn thấy ngay khi mở editor (trước đây palette cao 100vh-24px
   bắt đầu dưới chrome nên chip/fade nằm dưới fold, thuộc tính
   desktop không có max-height nên không cuộn trong panel), chrome
   builder không tràn ngang mobile 390, breadcrumb thành phần cắt
   bằng ellipsis + title thay vì đẩy tràn canvas. Chỉ rule builder,
   neo dưới .form-builder-root; màu/kích thước control vẫn từ token
   --ds-* và primitive src/ui. 176px = chrome editor + topbar
   builder phía trên layout (đo capture F6: palette top 163px). */
const LOCAL_CSS = `
/* P1-A shell: toolbar ba vùng cố định, panel 252/320 mặc định không
   nhảy theo viewport, palette hàng 40, dock một thanh 32. */
.form-builder-root .builder-topbar{display:grid;grid-template-columns:minmax(0,1fr) auto minmax(0,1fr);align-items:center;gap:8px;flex-wrap:nowrap}
.form-builder-root .builder-topbar-left{justify-self:start;display:flex;align-items:center;gap:8px;min-width:0}
.form-builder-root .builder-topbar-center{justify-self:center;display:flex;align-items:center;gap:8px;flex-wrap:nowrap}
.form-builder-root .builder-topbar-right{justify-self:end;display:flex;align-items:center;gap:4px;flex-wrap:nowrap;min-width:0}
.form-builder-root .builder-topbar-name{max-width:160px;overflow:hidden;text-overflow:ellipsis;white-space:nowrap;font-weight:600;font-size:13px}
.form-builder-root .builder-shell-segment{display:inline-flex;flex:0 0 auto;border:1px solid var(--ds-border-subtle);border-radius:6px;overflow:hidden}
.form-builder-root .builder-shell-segment button{height:32px;min-height:32px;padding:0 12px;border:0;background:transparent;color:var(--ds-text-muted);font-size:13px;cursor:pointer;white-space:nowrap}
.form-builder-root .builder-shell-segment button.active{background:var(--ds-primary-tint-solid);color:var(--ds-primary);font-weight:600}
.form-builder-root .builder-shell-segment button:focus-visible{outline:2px solid var(--ds-primary);outline-offset:-2px}
@media (min-width:1280px){
.form-builder-root .builder-layout{grid-template-columns:var(--ds-builder-palette-w) 6px minmax(0,1fr) 6px var(--ds-builder-inspector-w);gap:8px}
.form-builder-root .builder-layout.left-collapsed{grid-template-columns:44px 0 minmax(0,1fr) 6px var(--ds-builder-inspector-w)}
.form-builder-root .builder-layout.right-collapsed{grid-template-columns:var(--ds-builder-palette-w) 6px minmax(0,1fr) 0 44px}
.form-builder-root .builder-layout.left-collapsed.right-collapsed{grid-template-columns:44px 0 minmax(0,1fr) 0 44px}
}
.form-builder-root .builder-panel-resize{width:6px;min-height:120px;cursor:col-resize;border-radius:3px;align-self:stretch;touch-action:none}
.form-builder-root .builder-panel-resize:hover,.form-builder-root .builder-panel-resize:focus-visible{background:var(--ds-primary-tint-solid);outline:none}
.form-builder-root .builder-layout.left-collapsed .builder-panel-resize-left,.form-builder-root .builder-layout.right-collapsed .builder-panel-resize-right{visibility:hidden}
@media (max-width:1279px){
  /* <1280: rail 56 + inspector 320 (900-1279) / mot cot (<900) o styles.css P1-C. */
  .form-builder-root .builder-panel-resize{display:none}
  .form-builder-root .builder-topbar{grid-template-columns:minmax(0,1fr) auto;grid-template-rows:auto auto}
  .form-builder-root .builder-topbar-right{grid-column:1/-1;justify-self:start;flex-wrap:wrap}
}
.form-builder-root .builder-palette-rows{display:flex;flex-direction:column;gap:2px}
.form-builder-root .ds-btn.builder-palette-row{display:flex;align-items:center;gap:8px;width:100%;height:40px;min-height:40px;max-height:40px;padding:0 8px;text-align:left;justify-content:flex-start;box-sizing:border-box}
.form-builder-root .builder-palette-row-icon{display:inline-flex;flex:0 0 auto;font-size:18px;color:var(--ds-text-muted)}
.form-builder-root .builder-palette-row-main{display:flex;flex-direction:column;min-width:0;flex:1 1 auto}
.form-builder-root .builder-palette-row-label{font-size:13px;line-height:16px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
.form-builder-root .builder-palette-row-desc{font-size:11px;line-height:14px;color:var(--ds-text-muted);white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
.form-builder-root .builder-advanced-tag{flex:0 0 auto;margin-left:auto;font-size:11px;line-height:16px;padding:0 6px;border:1px solid var(--ds-border-subtle);border-radius:8px;color:var(--ds-text-muted)}
.form-builder-root .builder-advanced-panel{position:absolute;top:100%;left:0;right:0;z-index:31;max-height:320px;overflow:auto;padding:10px 12px;background:var(--ds-surface);border:1px solid var(--ds-border-subtle);box-shadow:0 8px 24px rgb(0 0 0 / 18%);box-sizing:border-box;font-size:12px}
.form-builder-root .builder-advanced-panel code{font-size:11px}

.form-builder-root{min-width:0;max-width:100%}
.form-builder-root .builder-status-dock{position:relative;display:flex;align-items:center;gap:8px;height:32px;min-height:32px;max-height:32px;padding:0 8px;border-bottom:1px solid var(--ds-border-subtle);font-size:12px;box-sizing:border-box}
.form-builder-root .builder-status-dock .builder-dock-status{flex:1 1 auto;min-width:0;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
.form-builder-root .builder-status-dock .builder-dock-status.invalid{color:var(--ds-danger-fill);font-weight:600}
.form-builder-root .builder-dock-panel{position:absolute;top:100%;left:0;right:0;z-index:30;max-height:240px;overflow:auto;padding:8px 12px;background:var(--ds-surface);border:1px solid var(--ds-border-subtle);box-shadow:0 8px 24px rgb(0 0 0 / 18%);box-sizing:border-box}
.form-builder-root .builder-layout>.scroll-cue-wrap{
  max-height:max(240px,calc(100dvh - 176px))}
.form-builder-root .builder-layout>.scroll-cue-wrap>.scroll-cue{
  flex:1 1 auto;min-height:0;max-height:none}
.form-builder-root .builder-layout>.scroll-cue-wrap.has-more::after{
  bottom:36px}
.form-builder-root .builder-breadcrumb{
  flex-wrap:nowrap;min-width:0;max-width:100%}
.form-builder-root .builder-crumb-root{flex:0 0 auto}
.form-builder-root .builder-crumb-seg{
  display:inline-flex;align-items:center;gap:4px;
  flex:0 2 auto;min-width:64px}
.form-builder-root .builder-crumb-seg:last-child{
  flex:0 1 auto;min-width:96px}
.form-builder-root .builder-crumb-chevron{
  display:inline-flex;flex:0 0 auto}
.form-builder-root .builder-breadcrumb .ds-btn{
  min-width:0;max-width:100%}
.form-builder-root .builder-crumb-label{
  min-width:0;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
@media (max-width:760px){
  .form-builder-root .builder-layout>.scroll-cue-wrap{max-height:none}
  .form-builder-root .builder-layout>.scroll-cue-wrap>.builder-palette{
    max-height:40dvh}
  .form-builder-root .builder-layout>.scroll-cue-wrap>.builder-properties{
    max-height:70dvh}
}
@media (max-width:640px){
  .form-builder-root .builder-topbar{gap:8px;padding:8px;max-width:100%}
  .form-builder-root .builder-topbar-title{flex:0 1 auto;min-width:0}
  .form-builder-root .builder-topbar-tools{
    flex:1 1 100%;min-width:0;gap:4px}
  .form-builder-root .builder-topbar-tools>*{max-width:100%}
  .form-builder-root .builder-topbar-sep{display:none}
  .form-builder-root .builder-mode-toggle button{padding:2px 8px}
  .form-builder-root .builder-topbar .builder-deploy{
    order:1;flex:1 1 100%}
  .form-builder-root .builder-canvas-head{gap:8px;min-width:0}
  .form-builder-root .builder-history{
    flex-wrap:wrap;min-width:0;max-width:100%}
  .form-builder-root .builder-zoom-label select{max-width:100%}
}
`;

export interface FormBuilderProps {
  identity: Identity;
  locale: Locale;
  /** Schema đang sửa do panel cha giữ (controlled) để chuyển tab
   *  Chạy/Builder không mất bản sửa dở khi component unmount. */
  schema: FormSchema;
  onSchemaChange: (schema: FormSchema, options?: { dirty?: boolean }) => void;
  handlers?: FormHandlers;
  onDeployed?: (schema: FormSchema, version: unknown) => void;
  /** Lý do chặn save-all (JSON hỏng/đổi key/trùng đích): save-all
   *  không có bước review nên phải nhường nút Triển khai. */
  onDeployBlockedChange?: (reason: string | null) => void;
  /** Đóng editor (nút đóng top bar): panel cha chuyển về tab Chạy form. */
  onClose?: () => void;
  /** Hợp nhất Page/Form: 'page' dùng palette page, ẩn outcomes,
   *  validate/deploy qua /api/pages. */
  modelType?: 'form' | 'page';
  /** Chuyển Trang/Biểu mẫu: điều hướng mở/tạo định nghĩa loại kia
   *  cùng mã (shell cha sở hữu scope), không biến đổi schema tại chỗ. */
  onSwitchModelType?: () => void;
}

export function FormBuilder({
  identity, locale, schema, onSchemaChange, handlers, onDeployed, onClose,
  onDeployBlockedChange,
  modelType = 'form',
  onSwitchModelType,
}: FormBuilderProps) {
  const isPage = modelType === 'page';
  const [selectedId, setSelectedId] = useState<string | null>(null);
  const [mode, setMode] = useState<'drag' | 'json'>('drag');
  const [editorText, setEditorText] = useState('');
  const [jsonError, setJsonError] = useState<string | null>(null);
  const [definitions, setDefinitions] = useState<FormDefinitionSummary[]>([]);
  const [openKey, setOpenKey] = useState('');
  const [newKey, setNewKey] = useState('');
  const [newName, setNewName] = useState('');
  const [problems, setProblems] = useState<FormProblem[] | null>(null);
  const [message, setMessage] = useState<string | null>(null);
  useToastNotice(message, null, 'info');
  const [busy, setBusy] = useState(false);
  const [dropTarget, setDropTarget] = useState<DropTarget | null>(null);
  const [dragPayload, setDragPayload] = useState<DragPayload | null>(null);
  const dragRef = useRef<DragPayload | null>(null);
  const [paletteQuery, setPaletteQuery] = useState('');
  // UI9B palette desktop: chỉ mở sẵn 2 nhóm dùng nhiều nhất để mọi
  // tiêu đề nhóm vừa một màn hình (không pill cuộn che tile cuối);
  // tìm kiếm vẫn mở mọi nhóm có kết quả.
  const [collapsedPaletteGroups, setCollapsedPaletteGroups] = useState<Set<string>>(
    () => new Set(PALETTE_GROUPS.map((g) => g.id).filter((id) => !(
      isPage ? ['data'] : ['input', 'choice']).includes(id))));
  // FP-03: lưới 12 cột mặc định TẮT (canvas như form thật, khớp
  // preview/runtime); chỉ tự hiện khi kéo/thả/resize để canh, hoặc
  // khi người dùng bật tay bằng nút lưới. Số cột chỉ hiện khi hover/
  // canh (CSS .builder-grid-label).
  const [showGrid, setShowGrid] = useState(false);
  const [leftCollapsed, setLeftCollapsed] = useState(false);
  const [rightCollapsed, setRightCollapsed] = useState(false);
  const [canvasZoom, setCanvasZoom] = useState<CanvasZoom>('fit');
  const [gridHighlight, setGridHighlight] = useState<GridHighlight | null>(null);
  const [previewDevice, setPreviewDevice] = useState<'desktop' | 'tablet' | 'mobile'>('desktop');
  const previewLocale: Locale = locale;
  // 4 điểm UX từ ảnh mẫu: tree panel, top bar, Field/Form settings, giấy.
  const [leftTab, setLeftTab] = useState<'palette' | 'tree'>('palette');
  const [settingsOpen, setSettingsOpen] = useState(false);
  const [propQuery, setPropQuery] = useState('');
  const [previewMode, setPreviewMode] = useState(false);
  // P1-A: Đơn giản/Nâng cao toàn cục nhớ qua reload; mặc định Đơn
  // giản. Panel 252/320 mặc định, resize tay mới đổi và được nhớ.
  const [complexity, setComplexityState] = useState<BuilderComplexity>(
    () => readComplexity(
      typeof window === 'undefined' ? null : window.localStorage));
  const [panelWidths, setPanelWidths] = useState(
    () => readPanelWidths(
      typeof window === 'undefined' ? null : window.localStorage));
  const [advancedOpen, setAdvancedOpen] = useState(false);
  const setComplexity = (next: BuilderComplexity) => {
    setComplexityState(next);
    try {
      window.localStorage.setItem(COMPLEXITY_STORAGE_KEY, next);
    } catch { /* storage bị chặn: toggle vẫn dùng trong phiên */ }
    if (next === 'simple' && mode === 'json') setMode('drag');
  };
  const persistPanelWidths = (next: { left: number; right: number }) => {
    setPanelWidths(next);
    try {
      window.localStorage.setItem(
        PANEL_WIDTH_STORAGE_KEY, JSON.stringify(next));
    } catch { /* như trên */ }
  };
  const startPanelResize = (
    side: 'left' | 'right',
    event: React.PointerEvent<HTMLDivElement>,
  ) => {
    event.preventDefault();
    const startX = event.clientX;
    const start = panelWidths[side];
    const onMove = (move: PointerEvent) => {
      const delta = side === 'left'
        ? move.clientX - startX : startX - move.clientX;
      setPanelWidths((current) => ({
        ...current, [side]: clampPanelWidth(side, start + delta),
      }));
    };
    const onUp = () => {
      window.removeEventListener('pointermove', onMove);
      window.removeEventListener('pointerup', onUp);
      setPanelWidths((current) => {
        try {
          window.localStorage.setItem(
            PANEL_WIDTH_STORAGE_KEY, JSON.stringify(current));
        } catch { /* bỏ qua */ }
        return current;
      });
    };
    window.addEventListener('pointermove', onMove);
    window.addEventListener('pointerup', onUp);
  };
  const nudgePanelWidth = (side: 'left' | 'right', delta: number) => {
    persistPanelWidths({
      ...panelWidths,
      [side]: clampPanelWidth(side, panelWidths[side] + delta),
    });
  };
  // Xem theo vai trò: mô phỏng hiển thị theo nhóm ở preview, không
  // đổi quyền thật (identity gửi máy chủ giữ nguyên).
  const [viewAsMode, setViewAsMode] = useState<ViewAsMode>('mine');
  const [viewAsCustom, setViewAsCustom] = useState('');
  const viewAsGroups = simulatedGroups(
    viewAsMode, identity.groups, viewAsCustom);
  const [treeQuery, setTreeQuery] = useState('');
  const [collapsed, setCollapsed] = useState<Set<string>>(new Set());
  const [treeDropId, setTreeDropId] = useState<string | null>(null);
  const [dirty, setDirty] = useState(false);
  // Phiên bản đang chạy lấy từ definition đã tải (schema.version),
  // không mặc định "chưa triển khai" khi mở definition có sẵn.
  const [deployedVersion, setDeployedVersion] = useState<unknown>(
    typeof schema.version === 'number' ? schema.version : null);
  // Nháp cục bộ (Robert 30/12/2026): autosave khi dirty, khôi phục khi
  // mở lại, Ctrl+S/lưu nháp tay, beforeunload chặn mất việc. Deploy vẫn
  // là hành động phát hành riêng, không tự deploy khi lưu nháp.
  const draftStorageKey = builderDraftKey(
    identity.tenant, identity.user, modelType, schema.key);
  const [draftSavedAt, setDraftSavedAt] = useState<number | null>(null);
  // Snapshot schema của lần lưu nháp gần nhất: nhãn "Đã lưu nháp
  // HH:mm" chỉ đúng khi schema hiện tại khớp snapshot này.
  const [draftSavedSnapshot, setDraftSavedSnapshot] =
    useState<string | null>(null);
  // Baseline review-changes: bản đã tải/xuất bản gần nhất; null =
  // tạo mới chưa có bản gốc để so.
  const [baseline, setBaseline] = useState<FormSchema | null>(schema);
  const [problemsOpen, setProblemsOpen] = useState(false);
  const jsonErrorRef = useRef<string | null>(null);
  jsonErrorRef.current = jsonError;
  const restoredDraftFor = useRef<string | null>(null);
  const dirtyRef = useRef(false);
  dirtyRef.current = dirty;
  const schemaRef = useRef(schema);
  schemaRef.current = schema;
  const deployedVersionRef = useRef<unknown>(null);
  deployedVersionRef.current = deployedVersion;
  // Definition tải async thay schema sau mount: đồng bộ phiên bản
  // đang chạy khi chưa sửa, để status/confirm/draft-base không nói
  // "chưa triển khai" cho definition đã có version.
  useEffect(() => {
    if (!dirty && typeof schema.version === 'number') {
      setDeployedVersion((current: unknown) => current === schema.version
        ? current : schema.version);
    }
  }, [dirty, schema.version]);
  const draftConflictRef = useRef(false);
  const saveDraftNow = useCallback((): boolean => {
    const ok = writeBuilderDraft(
      draftStorageKey, schemaRef.current, deployedVersionRef.current,
      draftConflictRef.current);
    if (ok) {
      setDraftSavedAt(Date.now());
      setDraftSavedSnapshot(JSON.stringify(schemaRef.current));
    }
    return ok;
  }, [draftStorageKey]);
  // Autosave debounce 800ms khi có sửa chưa deploy.
  useEffect(() => {
    if (!dirty) return undefined;
    const timer = window.setTimeout(() => { saveDraftNow(); }, 800);
    return () => window.clearTimeout(timer);
  }, [dirty, schema, saveDraftNow]);
  // Baseline đi theo schema sạch đã tải (khai trước effect khôi phục
  // nháp để nháp khôi phục không thành baseline của chính nó).
  useEffect(() => {
    if (!dirty) setBaseline(schema);
  }, [dirty, schema]);
  // Khôi phục nháp khi vừa tải definition sạch (mount/mở definition).
  useEffect(() => {
    if (dirty) return;
    const guard = `${draftStorageKey}@${String(deployedVersion)}`;
    if (restoredDraftFor.current === guard) return;
    const draft = readBuilderDraft(draftStorageKey);
    const decision = decideBuilderDraft(draft, schema, deployedVersion);
    if (decision === 'none') return;
    restoredDraftFor.current = guard;
    if (decision === 'discard-same') {
      clearBuilderDraft(draftStorageKey);
    } else if (decision === 'discard-stale') {
      clearBuilderDraft(draftStorageKey);
      setMessage(tr('formBuilder.draftDiscardedStale'));
    } else if (draft) {
      setDirty(true);
      setDraftSavedAt(draft.savedAt || null);
      setDraftSavedSnapshot(decision === 'restore'
        ? JSON.stringify(draft.schema) : null);
      if (decision === 'restore-conflict') {
        // Rebase nháp xung đột lên version mới: deploy lại là ghi đè có
        // chủ đích sau khi người dùng đã thấy cảnh báo xung đột.
        draftConflictRef.current = false;
        onSchemaChange(
          { ...draft.schema,
            ...(typeof deployedVersion === 'number'
              ? { version: deployedVersion } : {}) },
          { dirty: true });
        setMessage(tr('formBuilder.draftConflictRestored'));
      } else {
        onSchemaChange(draft.schema, { dirty: true });
        setMessage(tr('formBuilder.draftRestored'));
      }
    }
    // schema/onSchemaChange của lần tải sạch này là mốc so sánh.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [dirty, draftStorageKey, deployedVersion]);
  // Reload/đóng cửa sổ khi dirty: flush nháp đồng bộ + hỏi xác nhận.
  useEffect(() => {
    const onBeforeUnload = (event: BeforeUnloadEvent) => {
      if (!shouldWarnBeforeUnload(
        dirtyRef.current, Boolean(jsonErrorRef.current))) return;
      if (dirtyRef.current) {
        writeBuilderDraft(
          draftStorageKey, schemaRef.current, deployedVersionRef.current,
          draftConflictRef.current);
      }
      event.preventDefault();
      event.returnValue = '';
    };
    window.addEventListener('beforeunload', onBeforeUnload);
    return () => window.removeEventListener('beforeunload', onBeforeUnload);
  }, [draftStorageKey]);
  // Undo/redo: cơ chế thuần ở builderHistory (gõ <700ms gộp một
  // bước, cap 50); component chỉ giữ ref + counts cho nút topbar.
  const historyRef = useRef(createBuilderHistory<FormSchema>());
  const [historyCounts, setHistoryCounts] = useState({ undo: 0, redo: 0 });
  const syncHistoryCounts = () => setHistoryCounts({
    undo: historyRef.current.undo.length,
    redo: historyRef.current.redo.length,
  });
  const resetHistory = () => {
    historyRef.current = clearBuilderHistory();
    syncHistoryCounts();
  };
  // A5: JSON mode editorText là state riêng — mọi đường đổi schema
  // ngoài phím gõ (undo/redo/create-new/open/deploy) phải refresh
  // text từ schema đích, không để phím gõ kế tiếp ghi đè bản mới.
  const refreshJsonEditor = (next: FormSchema) => {
    if (mode === 'json') {
      setEditorText(jsonEditorText(next));
      setJsonError(null);
    }
  };

  const deferredSchema = useDeferredValue(schema);
  // R2: dữ liệu mẫu một chạm — chỉ bản preview/initialData cục bộ,
  // schema thật không đổi, không gọi API ghi; xoá là về trống.
  const [sampleData, setSampleData] = useState(false);
  const previewSchema = useMemo(
    () => (sampleData ? withSamplePreviewSchema(deferredSchema)
      : deferredSchema),
    [deferredSchema, sampleData]);
  // Property search (P1-B): query truyền xuống PropertyPanel,
  // section tự lọc xuyên section đóng + title-match + empty-state.
  const selected = findComponent(schema.components, selectedId);
  const selectedParent = selectedId
    ? findParentList(schema.components, selectedId)
    : null;
  // Biến cho điều kiện: phẳng cấp form + biến anh em nếu đang trong subform.
  const variables = [
    ...collectVariables(schema.components),
    ...(selectedParent?.parent?.type === 'subform'
      ? selectedParent.list.map((c) => c.variable).filter(Boolean) as string[]
      : []),
  ].filter((variable, index, all) => all.indexOf(variable) === index);

  // Dữ liệu nhập thử của preview: antd báo qua onDataChange vào ref (không
  // rerender khi gõ); mỗi lần schema preview đổi, reconcile giữ giá trị của
  // component còn nguyên id+variable+type, bỏ phần đổi variable/xoá/mở
  // definition khác. initialData mới seed lại vào antd form.
  const previewDataRef = useRef<Record<string, unknown>>({});
  const previewSchemaRef = useRef<FormSchema | null>(null);
  const [previewNonce, setPreviewNonce] = useState(0);
  const previewInitialData = useMemo(
    () => ({
      ...reconcilePreviewData(
        previewDataRef.current, previewSchemaRef.current, previewSchema),
      ...(sampleData ? samplePreviewValues(previewSchema) : {}),
    }),
    // Chỉ tính lại khi schema preview đổi; dữ liệu nhập nằm trong ref.
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [previewSchema, previewNonce, sampleData],
  );
  useEffect(() => {
    previewSchemaRef.current = previewSchema;
    previewDataRef.current = previewInitialData;
    // previewInitialData suy ra từ previewSchema; chỉ chạy khi schema đổi.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [previewSchema]);
  const resetPreviewData = () => {
    previewDataRef.current = {};
    previewSchemaRef.current = null;
    setPreviewNonce((nonce) => nonce + 1);
  };

  const refreshDefinitions = useCallback(async () => {
    try {
      const list = isPage
        ? await workApi.listPageDefinitions(identity)
        : await workApi.listFormDefinitions(identity);
      setDefinitions(list);
      setOpenKey((current) => current || list[0]?.key || '');
    } catch (error) {
      setMessage(tr('formBuilder.loadingTheDefinitionListGETApiForms', [describeError(error)]));
    }
  }, [identity, isPage]);

  useEffect(() => {
    void refreshDefinitions();
  }, [refreshDefinitions]);

  const applySchema = (next: FormSchema) => {
    historyRef.current = recordBuilderHistory(
      historyRef.current, schema, Date.now());
    syncHistoryCounts();
    setDirty(true);
    onSchemaChange(next, { dirty: true });
  };
  const undo = useCallback(() => {
    const result = undoBuilderHistory(historyRef.current, schema);
    if (!result.value) return;
    historyRef.current = result.history;
    syncHistoryCounts();
    setDirty(true);
    onSchemaChange(result.value, { dirty: true });
    if (mode === 'json') {
      setEditorText(jsonEditorText(result.value));
      setJsonError(null);
    }
    setSelectedId((current) => (current
      && findComponent(result.value!.components, current) ? current : null));
  }, [schema, onSchemaChange, mode]);
  const redo = useCallback(() => {
    const result = redoBuilderHistory(historyRef.current, schema);
    if (!result.value) return;
    historyRef.current = result.history;
    syncHistoryCounts();
    setDirty(true);
    onSchemaChange(result.value, { dirty: true });
    if (mode === 'json') {
      setEditorText(jsonEditorText(result.value));
      setJsonError(null);
    }
    setSelectedId((current) => (current
      && findComponent(result.value!.components, current) ? current : null));
  }, [schema, onSchemaChange, mode]);
  const duplicateSelected = useCallback(() => {
    if (!selectedId) return;
    const result = duplicateComponent(schema.components, selectedId);
    if (result.duplicateId) {
      applySchema({ ...schema, components: result.components });
      setSelectedId(result.duplicateId);
    }
    // applySchema ổn định theo schema hiện tại của lần render này.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [schema, selectedId]);
  const removeSelected = useCallback(() => {
    if (!selectedId) return;
    applySchema({ ...schema, components: removeComponent(schema.components, selectedId) });
    setSelectedId(null);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [schema, selectedId]);
  useEffect(() => {
    const onKey = (event: KeyboardEvent) => {
      const target = event.target as HTMLElement | null;
      const editing = Boolean(target?.closest(
        'input, textarea, select, [contenteditable="true"]'));
      const mod = event.ctrlKey || event.metaKey;
      if (mod && event.key.toLowerCase() === 's') {
        // Ctrl+S lưu nháp cục bộ (không deploy/phát hành).
        event.preventDefault();
        setMessage(saveDraftNow()
          ? tr('formBuilder.draftSaved') : tr('formBuilder.draftSaveFailed'));
        return;
      }
      if (mod && event.key.toLowerCase() === 'z' && !event.shiftKey) {
        if (!editing) { event.preventDefault(); undo(); }
      } else if (mod && (event.key.toLowerCase() === 'y'
        || (event.key.toLowerCase() === 'z' && event.shiftKey))) {
        if (!editing) { event.preventDefault(); redo(); }
      } else if (mod && event.key.toLowerCase() === 'd') {
        if (!editing && selectedId) { event.preventDefault(); duplicateSelected(); }
      } else if ((event.key === 'Delete' || event.key === 'Backspace')
        && !editing && selectedId) {
        event.preventDefault(); removeSelected();
      } else if (event.altKey && (event.key === 'ArrowUp' || event.key === 'ArrowDown')
        && !editing && selectedId) {
        // Di chuyển thứ tự bằng phím (toolbar nổi chỉ còn nhân bản/xoá).
        event.preventDefault();
        applySchema({ ...schema, components: moveSibling(
          schema.components, selectedId, event.key === 'ArrowUp' ? -1 : 1) });
      }
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [undo, redo, duplicateSelected, removeSelected, selectedId, schema,
    saveDraftNow]);
  const applyComponents = (components: FormComponent[]) =>
    applySchema({ ...schema, components });
  const patchSelected = (patch: Partial<FormComponent>) => {
    if (selected) {
      applyComponents(updateComponent(schema.components, selected.id, patch));
    }
  };

  const addFromPalette = (
    type: ComponentType,
    target?: DropTarget,
  ) => {
    // Bấm palette (không kéo): thêm vào container đang chọn nếu hợp lệ,
    // ngược lại thêm cuối form.
    const fallback: DropTarget = selected && isContainerComponent(selected.type)
      && canInsertInto(selected.type, type)
      ? {
          parentId: selected.id,
          tabIndex: ['tabs', 'wizard', 'accordion', 'splitter']
            .includes(selected.type) ? 0 : undefined,
          listKey: selected.type === 'masterDetail'
            ? 'detailComponents' as const : undefined,
          index: Number.MAX_SAFE_INTEGER,
        }
      : { parentId: null, index: schema.components.length };
    const drop = target ?? fallback;
    const parent = drop.parentId
      ? findComponent(schema.components, drop.parentId)
      : null;
    if (!canInsertInto(parent?.type ?? null, type)) {
      setMessage(tr('formBuilder.cannotPlaceInside', [type, parent?.type ?? 'form'])
        + tr('formBuilder.noContainerNestingInsideASubform'));
      return;
    }
    const component = createComponent(type, schema.components);
    applyComponents(insertComponentAt(
      schema.components, component, drop.parentId, drop.index, drop.tabIndex,
      drop.listKey));
    setSelectedId(component.id);
  };

  // Khối dựng sẵn Đơn giản: chèn các phần thường đi cùng nhau vào
  // cuối định nghĩa một lần, nhãn sẵn theo việc, biến không trùng.
  const addBlock = (block: PaletteBlock) => {
    const existing = [...schema.components];
    const created: FormComponent[] = [];
    for (const part of block.parts) {
      const component = createComponent(part.type, existing);
      component.label = { ...part.label };
      created.push(component);
      existing.push(component);
    }
    applyComponents([...schema.components, ...created]);
    if (created[0]) setSelectedId(created[0].id);
  };

  // Chuyển Trang/Biểu mẫu = điều hướng mở/tạo loại kia cùng mã sau
  // xác nhận khi đang sửa dở; schema hiện tại không biến đổi tại chỗ.
  const switchKind = (next: 'form' | 'page') => {
    if (next === modelType) return;
    const label = tr(next === 'page'
      ? 'formBuilder.shellPage' : 'formBuilder.shellForm');
    if (!window.confirm(tr('formBuilder.switchKindConfirm', [label]))) return;
    if (dirty) saveDraftNow();
    if (onSwitchModelType) onSwitchModelType();
    else window.location.hash = switchModelHash(modelType, schema.key);
  };

  // Quick search Ctrl+K (Design shell): thêm component / mở settings /
  // lọc property panel theo tên.
  useEffect(() => {
    const onAdd = (event: Event) => {
      const type = (event as CustomEvent<string>).detail as ComponentType;
      if (type) addFromPalette(type);
    };
    const onSettings = () => setSettingsOpen(true);
    const onProperty = (event: Event) => {
      setPropQuery((event as CustomEvent<string>).detail ?? '');
      setRightCollapsed(false);
    };
    window.addEventListener('orchestrate:add-component', onAdd);
    window.addEventListener('orchestrate:open-form-settings', onSettings);
    window.addEventListener('orchestrate:property-search', onProperty);
    return () => {
      window.removeEventListener('orchestrate:add-component', onAdd);
      window.removeEventListener('orchestrate:open-form-settings', onSettings);
      window.removeEventListener('orchestrate:property-search', onProperty);
    };
    // addFromPalette đọc schema/selected hiện tại.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [schema, selectedId]);

  const onDropAt = (target: DropTarget) => {
    const drag = dragRef.current;
    dragRef.current = null;
    setDragPayload(null);
    setDropTarget(null);
    setGridHighlight(null);
    if (!drag) {
      return;
    }
    if (drag.kind === 'palette') {
      addFromPalette(drag.type, target);
      return;
    }
    const parent = target.parentId
      ? findComponent(schema.components, target.parentId)
      : null;
    if (!canInsertInto(parent?.type ?? null, drag.type)) {
      const dragLabel = PALETTE.find((entry) => entry.type === drag.type);
      const parentLabel = parent
        ? PALETTE.find((entry) => entry.type === parent.type) : undefined;
      setMessage(tr('formBuilder.cannotPlaceInside', [
        dragLabel ? resolveLabel(dragLabel.label, locale) : drag.type,
        parentLabel ? resolveLabel(parentLabel.label, locale)
          : tr('formBuilder.formName'),
      ]) + tr('formBuilder.noContainerNestingInsideASubform'));
      return;
    }
    const next = moveComponentTo(
      schema.components, drag.id, target.parentId, target.index,
      target.tabIndex, target.listKey);
    if (next === schema.components) {
      setMessage(tr('formBuilder.cannotDropHereAContainerCannotContain'));
      return;
    }
    applyComponents(next);
    setSelectedId(drag.id);
  };

  const startDrag = (event: DragEvent, payload: DragPayload) => {
    dragRef.current = payload;
    setDragPayload(payload);
    event.dataTransfer.effectAllowed = payload.kind === 'palette' ? 'copy' : 'move';
    // Firefox cần setData mới bắt đầu kéo.
    event.dataTransfer.setData('text/plain', JSON.stringify(payload));
    // Ghost kéo rõ ràng: nhãn component thay ảnh chụp mặc định mờ.
    try {
      const item = PALETTE.find((entry) => entry.type === payload.type);
      const ghost = document.createElement('div');
      ghost.className = 'builder-drag-ghost';
      ghost.textContent = `${paletteIcon(payload.type)} `
        + `${item ? resolveLabel(item.label, locale) : payload.type}`;
      document.body.appendChild(ghost);
      event.dataTransfer.setDragImage(ghost, 12, 12);
      window.setTimeout(() => ghost.remove(), 0);
    } catch { /* trình duyệt không hỗ trợ setDragImage: giữ ghost mặc định */ }
  };

  const endDrag = () => {
    dragRef.current = null;
    setDragPayload(null);
    setDropTarget(null);
    setGridHighlight(null);
  };

  // P1-C whole-paper DnD: kéo qua vùng trống của paper/stage (ngoài
  // item/list, nơi handler riêng đã stopPropagation) vẫn ra điểm
  // chèn gần nhất trong flow 12 cột ở cấp gốc, không absolute x/y.
  const paperDropTarget = (event: DragEvent): DropTarget | null => {
    const drag = dragRef.current;
    if (!drag || !canInsertInto(null, drag.type)) return null;
    const root = event.currentTarget as HTMLElement;
    const rects = [...root.querySelectorAll<HTMLElement>(
      '.builder-canvas > .builder-item')]
      .map((el) => el.getBoundingClientRect());
    return {
      parentId: null,
      index: nearestInsertionIndex(rects, event.clientX, event.clientY),
    };
  };
  const onPaperDragOver = (event: DragEvent) => {
    const target = paperDropTarget(event);
    if (!target) return;
    event.preventDefault();
    event.stopPropagation();
    setDropTarget(target);
  };
  const onPaperDrop = (event: DragEvent) => {
    const target = paperDropTarget(event);
    if (!target) return;
    event.preventDefault();
    event.stopPropagation();
    onDropAt(target);
  };

  const openDefinition = async () => {
    if (!openKey) return;
    setBusy(true);
    setMessage(null);
    try {
      // Gate B: designer luôn mở bản nháp khi có (draft-only mở
      // được, nháp đè published); publish xong load lại published.
      const payload = isPage
        ? await workApi.getPageDefinition(identity, openKey, true)
        : await workApi.getFormDefinition(identity, openKey, true);
      const definition = isPage
        ? normalizeUnifiedPageDefinition(payload, openKey)
        : normalizeFormDefinition(payload, openKey);
      if (!definition) {
        setMessage(tr('formBuilder.definitionBackendReturnedAPayloadWithoutComponents', [openKey]));
        return;
      }
      resetHistory();
      setDirty(false);
      setBaseline(definition);
      setDraftSavedAt(null);
      setDraftSavedSnapshot(null);
      setDeployedVersion((payload as { version?: unknown })?.version ?? null);
      onSchemaChange(definition, { dirty: false });
      refreshJsonEditor(definition);
      resetPreviewData();
      setSelectedId(null);
      setProblems(null);
      const version = (payload as { version?: unknown })?.version;
      const openedDraft = (payload as { status?: unknown })?.status === 'DRAFT';
      setMessage(openedDraft
        ? tr('formBuilder.openedDraft', [openKey])
        : tr('formBuilder.openedVFromTheBackendForEditing', [openKey, version ?? '?']));
    } catch (error) {
      setMessage(tr('formBuilder.openingDefinitionFailed', [openKey, describeError(error)]));
    } finally {
      setBusy(false);
    }
  };

  const createNew = () => {
    const key = newKey.trim();
    if (!key) {
      setMessage(tr('formBuilder.enterAKeyForTheNewForm'));
      return;
    }
    const name = newName.trim() || key;
    // R1: tạo trống thật, không tự chèn trường/bảng/Tiêu đề.
    const blank: FormSchema = blankDefinition(
      key, name, isPage ? 'page' : 'form');
    setDeployedVersion(null);
    setBaseline(null);
    setDraftSavedAt(null);
    setDraftSavedSnapshot(null);
    // A4: tạo mới là điểm bắt đầu mới — xoá undo/redo, set schema
    // trực tiếp (applySchema sẽ push schema cũ, undo hồi sinh nó).
    historyRef.current = clearBuilderHistory();
    syncHistoryCounts();
    setDirty(true);
    onSchemaChange(blank, { dirty: true });
    refreshJsonEditor(blank);
    resetPreviewData();
    setSelectedId(null);
    setProblems(null);
    setMessage(tr('formBuilder.createdNewFormLocallyDeployToSave', [key])
      + tr('formBuilder.ifTheKeyAlreadyExistsDeployCreates'));
  };

  // Gate B: Lưu nháp = nháp cục bộ + nháp server (?draft=true);
  // element chưa cấu hình vẫn lưu được, chỉ publish mới bị chặn.
  // Server lỗi thì vẫn giữ nháp cục bộ và nói rõ chưa lên server.
  const unconfiguredCount = unconfiguredProblems(
    schema.components ?? [], locale).length;
  const saveDraftServer = async () => {
    const localSaved = saveDraftNow();
    if (jsonError) {
      setMessage(tr('formBuilder.jsonInvalidReason'));
      return;
    }
    setBusy(true);
    try {
      const draftBody = isPage
        ? await workApi.savePageDraft(identity, schema as never)
        : await workApi.saveFormDraft(identity, schema);
      const draftProblems = extractProblems(draftBody);
      if (draftProblems.length > 0) setProblems(draftProblems);
      setMessage(unconfiguredCount > 0
        ? tr('formBuilder.draftSavedUnconfigured', [unconfiguredCount])
        : tr('formBuilder.draftSaved'));
      void refreshDefinitions();
    } catch (error) {
      if (error instanceof FormApiError && error.problems.length > 0) {
        setProblems(error.problems);
        setProblemsOpen(true);
      }
      setMessage(localSaved
        ? tr('formBuilder.draftSavedLocalOnly')
        : tr('formBuilder.draftSaveFailed'));
    } finally {
      setBusy(false);
    }
  };

  const validate = async () => {
    if (jsonError) {
      // JSON hỏng: không kiểm tra bản hợp lệ cũ rồi báo đạt giả.
      setProblemsOpen(true);
      setMessage(tr('formBuilder.jsonInvalidReason'));
      return;
    }
    setBusy(true);
    setMessage(null);
    try {
      const body = isPage
        ? await workApi.validatePageDefinition(identity, schema as never)
        : await workApi.validateFormDefinition(identity, schema);
      const found = mergeLocalTreeProblems(
        extractProblems(body), schema.components ?? [],
        isPage ? 'page' : 'form', locale);
      setProblems(found);
      setMessage(found.length === 0 ? tr('formBuilder.definitionIsValid') : null);
    } catch (error) {
      if (error instanceof FormApiError && error.problems.length > 0) {
        setProblems(error.problems);
        setProblemsOpen(true);
        setMessage(tr('formBuilder.validationFailedHTTP'));
      } else {
        setProblems(null);
        setMessage(tr('formBuilder.validationFailed', [describeError(error)]));
      }
    } finally {
      setBusy(false);
    }
  };

  const deploy = async () => {
    // C5: JSON hỏng chặn Xuất bản kèm lý do, tuyệt đối không triển
    // khai bản hợp lệ cũ trong khi người dùng đang nhìn JSON hỏng.
    if (jsonError) {
      setProblemsOpen(true);
      setMessage(tr('formBuilder.jsonInvalidReason'));
      return;
    }
    // C2 review-changes: key đích + bản đang chạy ở đích + số thay
    // đổi so baseline, trước khi chạy; huỷ thì không gọi API.
    const review = reviewDeployChanges(
      baseline, schema, definitions, deployedVersion);
    const running = review.runningVersion != null
      ? `v${String(review.runningVersion)}`
      : tr('formBuilder.deployReviewNoRunning');
    const reviewText = (review.keyChanged
      ? `${tr('formBuilder.deployReviewKeyChanged',
          [review.baselineKey ?? '', review.key])}\n` : '')
      + tr('formBuilder.deployReview', [
        review.key, running, review.totalChanges, review.added,
        review.removed, review.changed, review.settingsChanged,
        review.outcomesChanged,
      ]);
    if (!window.confirm(reviewText)) return;
    // C5 confirm đích riêng khi ghi đè định nghĩa khác đã có.
    if (review.needsDestinationConfirm
      && !window.confirm(tr('formBuilder.deployDestinationConfirm',
        [review.key, running]))) return;
    // expectedVersion phải là version của ĐÍCH: đổi key/tạo mới mà
    // mang version bản cũ thì hoặc 409 oan, hoặc trùng version đích
    // rồi ghi đè lặng lẽ. Danh sách đích chưa tải kịp -> version 0,
    // server 409 fail-closed thay vì ghi đè.
    const deploySchema: FormSchema = {
      ...schema,
      version: typeof review.runningVersion === 'number'
        ? review.runningVersion : 0,
    };
    setBusy(true);
    setMessage(null);
    try {
      // Gate B: xuất bản qua publish gate; element chưa cấu hình bị
      // chặn structured error, bản nháp đã lưu không bị mất.
      const body = isPage
        ? await workApi.publishPageDefinition(identity, deploySchema as never)
        : await workApi.publishFormDefinition(identity, deploySchema);
      const deployed = (isPage
        ? normalizeUnifiedPageDefinition(body, schema.key)
        : normalizeFormDefinition(body, schema.key)) ?? deploySchema;
      const version = (body as { version?: unknown })?.version;
      resetHistory();
      draftConflictRef.current = false;
      clearBuilderDraft(draftStorageKey);
      setDraftSavedAt(null);
      setDraftSavedSnapshot(null);
      setBaseline(deployed);
      setDirty(false); setDeployedVersion(version ?? null);
      onSchemaChange(deployed, { dirty: false });
      refreshJsonEditor(deployed);
      setProblems([]);
      setMessage(tr('formBuilder.deployedVersion', [deployed.key, version ?? tr('formBuilder.new')]));
      onDeployed?.(deployed, version);
      void refreshDefinitions();
    } catch (error) {
      const blockedProblems = error instanceof FormApiError
        ? error.problems : [];
      if (blockedProblems.length > 0) {
        setProblems(blockedProblems);
        setProblemsOpen(true);
      }
      if (error instanceof FormApiError
        && (error.status === 409 || error.errorCode === 'VERSION_CONFLICT')) {
        // 409 recovery: giữ nháp kèm cờ xung đột để reload khôi phục
        // được (rebase lên version mới), không mất việc lặng lẽ.
        draftConflictRef.current = true;
        saveDraftNow();
        setMessage(tr('formBuilder.deployConflict'));
      } else if (blockedProblems.length > 0) {
        // Publish bị chặn structured: thông báo nghiệp vụ + dock chỉ
        // đúng element, không mã thô/UUID/HTTP.
        setMessage(tr('formBuilder.publishBlockedUnconfigured',
          [blockedProblems.length]));
      } else {
        setMessage(tr('formBuilder.deployFailed', [describeError(error)]));
      }
    } finally {
      setBusy(false);
    }
  };

  const switchMode = (next: 'drag' | 'json') => {
    if (next === 'json') {
      setEditorText(jsonEditorText(schema));
      setJsonError(null);
    }
    setMode(next);
  };


  // Tree panel: cây cấu trúc component, click chọn đồng bộ canvas,
  // expand/collapse container, tìm kiếm không dấu (giữ tổ tiên của kết quả),
  // kéo node thả lên node khác = chèn trước, thả lên container = đưa vào trong.
  const treeMatches = (component: FormComponent): boolean => {
    if (!treeQuery.trim()) return true;
    const self = matchesSearch(
      `${resolveLabel(component.label, 'vi')} `
      + `${resolveLabel(component.label, 'en')} ${component.type} `
      + `${component.variable ?? ''}`, treeQuery);
    if (self) return true;
    const lists = [component.components ?? [], component.detailComponents ?? [],
      ...sectionListOf(component).map((sec) => sec.components)];
    return lists.some((list) => list.some(treeMatches));
  };
  const toggleCollapsed = (id: string) => setCollapsed((current) => {
    const next = new Set(current);
    if (next.has(id)) next.delete(id); else next.add(id);
    return next;
  });
  const renderTreeList = (
    components: FormComponent[],
    parentId: string | null,
    tabIndex: number | undefined,
    listKey: 'components' | 'detailComponents' | undefined,
    depth: number,
  ): React.ReactNode[] => components.filter(treeMatches).map((component) => {
    const index = components.indexOf(component);
    const sections = sectionListOf(component);
    const hasChildren = Boolean(component.components?.length
      || component.detailComponents?.length || sections.length);
    const isCollapsed = collapsed.has(component.id) && !treeQuery.trim();
    const dropHere = () => {
      // Thả lên container: đưa vào trong; node thường: chèn trước node này.
      if (isContainerComponent(component.type) && dragRef.current
        && dragRef.current.kind === 'move'
        && dragRef.current.id !== component.id) {
        onDropAt({
          parentId: component.id,
          tabIndex: sections.length ? 0 : undefined,
          listKey: component.type === 'masterDetail'
            ? 'detailComponents' : undefined,
          index: Number.MAX_SAFE_INTEGER,
        });
      } else {
        onDropAt({ parentId, tabIndex, listKey, index });
      }
      setTreeDropId(null);
    };
    return (
      <div key={component.id} className="builder-tree-node"
        style={{ marginLeft: depth * 14 }}>
        <div data-row
          className={`builder-tree-row${selectedId === component.id ? ' selected' : ''}`
            + `${treeDropId === component.id ? ' drop' : ''}`}
          draggable
          onDragStart={(event) => startDrag(event, {
            kind: 'move', id: component.id, type: component.type,
          })}
          onDragEnd={() => { endDrag(); setTreeDropId(null); }}
          onDragOver={(event) => {
            event.preventDefault(); event.stopPropagation();
            setTreeDropId(component.id);
          }}
          onDragLeave={() => setTreeDropId(null)}
          onDrop={(event) => {
            event.preventDefault(); event.stopPropagation(); dropHere();
          }}
        >
          {hasChildren ? (
            <DsIconBtn label={isCollapsed ? tr('formBuilder.expand') : tr('formBuilder.collapse')} icon={<CanonicalIcon
                action={isCollapsed ? 'expand' : 'compress'}
                context="navigation" />} dataIcon={isCollapsed ? 'expand' : 'compress'} size="sm" onClick={() => toggleCollapsed(component.id)} />
          ) : <span className="builder-tree-toggle" aria-hidden>·</span>}
          <Btn variant="ghost" className="builder-tree-label" title={`${component.type}${component.variable ? ` · ${component.variable}` : ''}`} onClick={() => setSelectedId(component.id)}>
            <PaletteTypeIcon type={component.type} />
            <span>{resolveLabel(component.label, locale) || component.type}</span>
            {component.variable && <code className="muted">{component.variable}</code>}
          </Btn>
        </div>
        {!isCollapsed && sections.map((section, sectionIndex) => (
          <div key={sectionIndex} style={{ marginLeft: 14 }}>
            <div className="builder-tree-section">
              {sectionNoun(component.type)} {sectionIndex + 1}:{' '}
              {resolveLabel(section.label, locale)}
            </div>
            {renderTreeList(section.components, component.id,
              sectionIndex, undefined, depth + 1)}
          </div>
        ))}
        {!isCollapsed && component.components && renderTreeList(
          component.components, component.id, undefined, undefined, depth + 1)}
        {!isCollapsed && component.detailComponents && (
          <>
            <div className="builder-tree-section" style={{ marginLeft: 14 }}>
              {tr('formBuilder.detail')}
            </div>
            {renderTreeList(component.detailComponents, component.id,
              undefined, 'detailComponents', depth + 1)}
          </>
        )}
      </div>
    );
  });

  // Save-all không có bước review: chặn khi JSON hỏng, đổi key hoặc
  // tạo mới trùng đích, nhường nút Triển khai có review+confirm đích.
  useEffect(() => {
    if (!onDeployBlockedChange) return;
    const review = reviewDeployChanges(
      baseline, schema, definitions, deployedVersion);
    onDeployBlockedChange(jsonError
      ? tr('formBuilder.jsonInvalidReason')
      : review.keyChanged || review.needsDestinationConfirm
        ? tr('formBuilder.deploySaveAllBlocked')
        : null);
  }, [onDeployBlockedChange, jsonError, baseline, schema, definitions,
    deployedVersion]);

  const status = draftStatus({
    dirty,
    draftSavedAt,
    savedMatchesCurrent: draftSavedSnapshot != null
      && draftSavedSnapshot === JSON.stringify(schema),
    deployedVersion,
    jsonInvalid: Boolean(jsonError),
  });
  const statusText = status.kind === 'draft-saved' && status.savedAt != null
    ? tr('formBuilder.draftSavedAt', [formatDraftTime(status.savedAt)])
    : status.kind === 'draft-pending'
      ? tr('formBuilder.draftPending')
      : status.kind === 'deployed'
        ? tr('formBuilder.statusDeployed', [deployedVersion])
        : status.kind === 'json-invalid'
          ? tr('formBuilder.jsonInvalidStatus')
          : tr('formBuilder.statusNotDeployed');
  // Gate B: dock live — element chưa cấu hình/lỗi cây hiện ngay khi
  // chèn hoặc sửa, không chờ Kiểm tra; problem server (publish bị
  // chặn) gộp vào, không nhân đôi cùng element.
  const dockProblems = useMemo(
    () => liveDefinitionProblems(
      problems ?? [], schema.components ?? [],
      isPage ? 'page' : 'form', locale),
    [problems, schema.components, isPage, locale]);
  const dockCount = dockProblems.length + (jsonError ? 1 : 0);
  // Cấu hình nâng cao đã có: Đơn giản hiện badge + xem chỉ-đọc ở dock
  // thay vì giấu lặng; sửa thường không chạm các trường này.
  const advancedEntries = findAdvancedConfig(schema);

  return (
    <div className="form-builder-root">
      <style>{LOCAL_CSS}</style>
      {/* Top bar editor: trạng thái, undo/redo, thiết bị/locale,
          Validate, Deploy nổi bật, đóng editor. Tên/key/version ở
          shell header, không lặp ở đây. */}
      <div className="builder-topbar" data-region="builder.topbar" data-row>
        <div className="builder-topbar-left builder-topbar-title" data-row
          data-region="builder.topbar.left">
          <span className={`status-dot ${dirty ? 'dirty' : 'clean'}`} role="img"
            aria-label={dirty ? tr('formBuilder.unsaved') : tr('formBuilder.saved')}
            title={dirty
              ? tr('common.unsavedChanges', [deployedVersion != null
                ? tr('common.deployedV', [deployedVersion])
                : tr('common.notDeployed')])
              : deployedVersion != null
                ? tr('common.savedDeployedV', [deployedVersion])
                : tr('common.neverDeployed')} />
          <span className="builder-shell-segment" role="group"
            aria-label={tr('formBuilder.definitionKind')}>
            <button type="button" aria-pressed={isPage}
              className={isPage ? 'active' : ''}
              onClick={() => switchKind('page')}>
              {tr('formBuilder.shellPage')}
            </button>
            <button type="button" aria-pressed={!isPage}
              className={!isPage ? 'active' : ''}
              onClick={() => switchKind('form')}>
              {tr('formBuilder.shellForm')}
            </button>
          </span>
          <span className="builder-topbar-name"
            title={resolveLabel(schema.name, locale) || schema.key}>
            {resolveLabel(schema.name, locale) || schema.key}
          </span>
        </div>
        <div className="builder-topbar-center" data-row
          data-region="builder.topbar.center">
          <span className="builder-shell-segment" role="group"
            aria-label={tr('formBuilder.complexity')}
            title={tr('formBuilder.simpleIncludes')}>
            <button type="button" aria-pressed={complexity === 'simple'}
              className={complexity === 'simple' ? 'active' : ''}
              onClick={() => setComplexity('simple')}>
              {tr('formBuilder.simple')}
            </button>
            <button type="button" aria-pressed={complexity === 'advanced'}
              className={complexity === 'advanced' ? 'active' : ''}
              onClick={() => setComplexity('advanced')}>
              {tr('common.advanced')}
            </button>
          </span>
          <BuilderModeToggle mode={mode} onMode={switchMode}
            disabled={complexity === 'simple'} />
        </div>
        <div className="builder-topbar-right builder-topbar-tools" data-row
          data-region="builder.topbar.right">
          <span className="builder-topbar-sep" aria-hidden />
          <DsIconBtn label={tr('formBuilder.undoCtrlZ')} disabled={historyCounts.undo === 0} onClick={undo} icon={<UndoOutlined />} dataIcon="undo" />
          <DsIconBtn label={tr('formBuilder.redoCtrlY')} disabled={historyCounts.redo === 0} onClick={redo} icon={<RedoOutlined />} dataIcon="redo" />
          <span className="builder-topbar-sep" aria-hidden />
          {([['desktop', 'Desktop', <DesktopOutlined key="d" />],
             ['tablet', 'Tablet', <TabletOutlined key="t" />],
             ['mobile', 'Mobile', <MobileOutlined key="m" />]] as const)
            .map(([id, label, icon]) => (
              <DsIconBtn key={id} label={label} active={previewDevice === id}
                onClick={() => setPreviewDevice(id)} icon={icon} dataIcon={`domain:device-${id}`} />
            ))}
          <span className="builder-topbar-sep" aria-hidden />
          <DsIconBtn label={previewMode ? tr('formBuilder.backToEditing') : tr('common.preview')}
            active={previewMode} onClick={() => setPreviewMode((v) => !v)} icon={previewMode ? <EyeInvisibleOutlined /> : <EyeOutlined />} dataIcon={previewMode ? 'eyeOff' : 'eye'} />
          <DsIconBtn label={tr('formBuilder.formSettings')} active={settingsOpen}
            onClick={() => setSettingsOpen(true)} icon={<SettingOutlined />} dataIcon="gear" />
          <span className="builder-topbar-sep" aria-hidden />
          <Btn variant="secondary" size="sm" className="builder-mini" disabled={busy || !dirty} aria-label={tr('formBuilder.saveDraft')} title={draftSavedAt ? tr('formBuilder.draftSavedAt', [new Date(draftSavedAt).toLocaleTimeString(locale === 'vi' ? 'vi-VN' : 'en-US')]) : tr('formBuilder.saveDraft')} onClick={() => void saveDraftServer()}>
            {tr('formBuilder.saveDraft')}</Btn>
          <Btn variant="secondary" size="sm" className="builder-mini" disabled={busy} aria-label={tr('common.validate')} onClick={() => void validate()}>
            {tr('common.validate')}</Btn>
          <Btn variant="primary" className="builder-deploy" disabled={busy} onClick={() => void deploy()}><RocketOutlined aria-hidden /> {tr('common.deploy')}</Btn>
          {onClose && (
            <DsIconBtn label={tr('formBuilder.closeEditor')} onClick={onClose} icon={<CloseOutlined />} dataIcon="close" />
          )}
        </div>
      </div>
      {/* C8 dock Vấn đề + trạng thái: thanh cố định 32px luôn hiện,
          danh sách mở dạng overlay nên lỗi xuất hiện/mở-gập không
          xê dịch canvas/layout phía dưới. */}
      <div className="builder-status-dock" data-region="builder.statusDock">
        <span className={`builder-dock-status${jsonError ? ' invalid' : ''}`}
          role="status" aria-label={statusText} title={statusText}>
          {statusText}
        </span>
        {complexity === 'simple' && advancedEntries.length > 0 && (
          <Btn variant="ghost" size="sm" className="builder-mini"
            aria-expanded={advancedOpen}
            aria-label={tr('formBuilder.advancedBadge',
              [advancedEntries.length])}
            onClick={() => setAdvancedOpen((open) => !open)}>
            {tr('formBuilder.advancedBadge', [advancedEntries.length])}
          </Btn>
        )}
        <Btn variant="ghost" size="sm" className="builder-mini"
          aria-expanded={problemsOpen}
          aria-label={tr('formBuilder.problemsDock', [dockCount])}
          onClick={() => setProblemsOpen((open) => !open)}>
          {tr('formBuilder.problemsDock', [dockCount])}
          {problemsOpen ? <UpOutlined aria-hidden /> : <DownOutlined aria-hidden />}
        </Btn>
        {problemsOpen && (
          <div className="builder-dock-panel" role="region"
            aria-label={tr('formBuilder.problemsDock', [dockCount])}>
            {dockCount === 0 ? (
              <span className="muted">{tr('formBuilder.problemsNone')}</span>
            ) : (
              <>
                {jsonError && (
                  <div role="alert">{jsonError} {tr('formBuilder.jsonInvalidReason')}</div>
                )}
                <FormProblems problems={dockProblems}
                  onSelectProblem={(problem) => {
                    const id = resolveProblemElementId(
                      problem, schema.components ?? []);
                    if (id) {
                      setSelectedId(id);
                      setProblemsOpen(false);
                    }
                  }} />
              </>
            )}
          </div>
        )}
        {advancedOpen && complexity === 'simple'
          && advancedEntries.length > 0 && (
          <div className="builder-advanced-panel" role="region"
            aria-label={tr('formBuilder.advancedBadge',
              [advancedEntries.length])}>
            <p style={{ margin: '0 0 6px' }}>
              {tr('formBuilder.advancedReadonly')}
            </p>
            <ul style={{ margin: '0 0 8px', paddingLeft: 18 }}>
              {advancedEntries.map((entry) => (
                <li key={entry.path}>
                  <code>{entry.path}</code>{' '}
                  <span className="muted">{entry.preview}</span>
                </li>
              ))}
            </ul>
            <p style={{ margin: '0 0 4px', fontWeight: 600 }}>
              {tr('formBuilder.advancedBoundaryTitle')}
            </p>
            <ul style={{ margin: '0 0 8px', paddingLeft: 18 }}>
              {ADVANCED_BOUNDARY.map((row) => (
                <li key={row.vi}>{locale === 'vi' ? row.vi : row.en}</li>
              ))}
            </ul>
            <Btn variant="secondary" size="sm" className="builder-mini"
              onClick={() => {
                setAdvancedOpen(false);
                setComplexity('advanced');
              }}>
              {tr('formBuilder.switchToAdvanced')}
            </Btn>
          </div>
        )}
      </div>
      {previewMode ? null : mode === 'json' ? (
        <div>
          <TextAreaField mono aria-label="JSON" value={editorText} rows={24}
            style={{ width: '100%', fontFamily: 'monospace', fontSize: 12 }}
            onChange={(event) => {
              setEditorText(event.target.value);
              const parsed = parseFormDefinition(event.target.value);
              setJsonError(parsed.error);
              if (parsed.schema) {
                applySchema(parsed.schema);
              }
            }}  />
        </div>
      ) : (
        <div className={`builder-layout${leftCollapsed ? ' left-collapsed' : ''}`
          + `${rightCollapsed ? ' right-collapsed' : ''}`}
          style={{
            '--ds-builder-palette-w': `${panelWidths.left}px`,
            '--ds-builder-inspector-w': `${panelWidths.right}px`,
          } as React.CSSProperties}>
          {leftCollapsed ? (
            <BuilderPanelRail label={tr('formBuilder.openPaletteTree')}
              onExpand={() => setLeftCollapsed(false)} />
          ) : (
          <ScrollCue chip={false} className="builder-palette" label={tr('formBuilder.palette')}>
            <div className="builder-left-tabs" role="tablist" aria-label={tr('formBuilder.paletteOrStructureTree')}>
              <Btn variant="ghost" role="tab" aria-selected={leftTab === 'palette'} className={`builder-left-tab${leftTab === 'palette' ? ' active' : ''}`} onClick={() => setLeftTab('palette')}>{tr('formBuilder.palette')}</Btn>
              <Btn variant="ghost" role="tab" aria-selected={leftTab === 'tree'} className={`builder-left-tab${leftTab === 'tree' ? ' active' : ''}`} onClick={() => setLeftTab('tree')}>{tr('formBuilder.tree')}</Btn>
            </div>
            {leftTab === 'tree' ? (
              <div className="builder-tree">
                <div className="builder-search-row">
                  <TextField aria-label={tr('formBuilder.searchInTree')} className="builder-palette-search"
                    placeholder={tr('formBuilder.searchTreePlaceholder')}
                    value={treeQuery}
                    onChange={(event) => setTreeQuery(event.target.value)}  />
                  <Hint text={tr('formBuilder.dragANodeOntoAnotherNodeTo')} />
                </div>
                <Btn variant="ghost" className={`builder-tree-label builder-tree-root${selectedId === null ? ' selected' : ''}`} onClick={() => { setSelectedId(null); setSettingsOpen(true); }}>
                  <CanonicalIcon action="grid" />{' '}
                  {resolveLabel(schema.name, locale) || schema.key}
                </Btn>
                {renderTreeList(schema.components, null, undefined, undefined, 0)}
                {schema.components.filter(treeMatches).length === 0 && (
                  <p className="muted" style={{ fontSize: 12 }}>
                    {tr('formBuilder.noMatchFor')}{treeQuery}”.
                  </p>
                )}
              </div>
            ) : (<>
            <div className="builder-search-row">
              <TextField aria-label={tr('formBuilder.searchComponents')} className="builder-palette-search"
                placeholder={tr('formBuilder.searchPalettePlaceholder')}
                value={paletteQuery}
                onChange={(event) => setPaletteQuery(event.target.value)}  />
              <Hint text={tr('formBuilder.dragOrClickToAddCtrlZ')} />
            </div>
            {(() => {
              // P1-A palette hàng 40: Đơn giản 12 mục thường dùng +
              // khối dựng sẵn; Nâng cao đủ nhóm; tìm kiếm xuyên phần
              // giấu ở Đơn giản và ghi nhãn Nâng cao từng mục ngoài 12.
              const searching = paletteQuery.trim() !== '';
              const renderRow = (
                item: (typeof PALETTE)[number],
              ) => (
                <Btn variant="ghost" key={item.type}
                  className="builder-palette-row" data-align-item draggable
                  data-palette-type={item.type}
                  aria-label={resolveLabel(item.label, locale)}
                  title={resolveLabel(item.label, locale)}
                  onDragStart={(event) => startDrag(
                    event, { kind: 'palette', type: item.type })}
                  onDragEnd={endDrag}
                  onClick={() => addFromPalette(item.type)}>
                  <span className="builder-palette-row-icon" aria-hidden>
                    <PaletteTypeIcon type={item.type} />
                  </span>
                  <span className="builder-palette-row-main">
                    <span className="builder-palette-row-label">
                      {resolveLabel(item.label, locale)}
                    </span>
                    <span className="builder-palette-row-desc">
                      {SIMPLE_PALETTE_DESCRIPTIONS[item.type]
                        ? resolveLabel(
                          SIMPLE_PALETTE_DESCRIPTIONS[item.type]!, locale)
                        : shortPaletteLabel(item, locale)}
                    </span>
                  </span>
                  {complexity === 'simple'
                    && !isSimplePaletteType(item.type, modelType) && (
                    <span className="builder-advanced-tag">
                      {tr('common.advanced')}
                    </span>
                  )}
                </Btn>
              );
              if (searching) {
                const results = searchPalette(paletteQuery, modelType);
                return (<>
                  <div className="builder-palette-rows">
                    {results.map(renderRow)}
                  </div>
                  {results.length === 0 && (
                    <p className="muted" style={{ fontSize: 12 }}>
                      {tr('formBuilder.noMatchFor')}{paletteQuery}”.
                    </p>
                  )}
                </>);
              }
              if (complexity === 'simple') {
                return (<>
                  <div className="builder-palette-group">
                    <div className="builder-palette-group-title">
                      <span>{tr('formBuilder.paletteCommon')}</span>
                      <span className="muted">
                        ({simplePaletteItems(modelType).length})
                      </span>
                    </div>
                    <div className="builder-palette-rows">
                      {simplePaletteItems(modelType).map(renderRow)}
                    </div>
                  </div>
                  <div className="builder-palette-group">
                    <div className="builder-palette-group-title">
                      <span>{tr('formBuilder.paletteBlocks')}</span>
                      <span className="muted">
                        ({PALETTE_BLOCKS[modelType].length})
                      </span>
                    </div>
                    <div className="builder-palette-rows">
                      {PALETTE_BLOCKS[modelType].map((block) => (
                        <Btn variant="ghost" key={block.id}
                          className="builder-palette-row" data-align-item
                          data-palette-block={block.id}
                          aria-label={resolveLabel(block.label, locale)}
                          title={resolveLabel(block.description, locale)}
                          onClick={() => addBlock(block)}>
                          <span className="builder-palette-row-icon"
                            aria-hidden>
                            <PlusOutlined />
                          </span>
                          <span className="builder-palette-row-main">
                            <span className="builder-palette-row-label">
                              {resolveLabel(block.label, locale)}
                            </span>
                            <span className="builder-palette-row-desc">
                              {resolveLabel(block.description, locale)}
                            </span>
                          </span>
                        </Btn>
                      ))}
                    </div>
                  </div>
                  <p className="muted" style={{ fontSize: 11 }}>
                    {tr('formBuilder.simpleIncludes')}
                  </p>
                </>);
              }
              return (<>
                <div className="builder-palette-group-title">
                  <span>{tr('formBuilder.paletteAll')}</span>
                </div>
                {PALETTE_GROUPS.map((group) => {
                  const items = searchPalette('', modelType)
                    .filter((item) => paletteGroupOf(item.type) === group.id);
                  if (items.length === 0) return null;
                  const collapsed = collapsedPaletteGroups.has(group.id);
                  return (
                    <div key={group.id} className="builder-palette-group">
                      <Btn variant="ghost"
                        className="builder-palette-group-title"
                        aria-expanded={!collapsed}
                        onClick={() => setCollapsedPaletteGroups((prev) => {
                          const next = new Set(prev);
                          if (next.has(group.id)) next.delete(group.id);
                          else next.add(group.id);
                          return next;
                        })}>
                        <span>{resolveLabel(group.label, locale)}</span>
                        <span className="muted">({items.length})</span>
                        {collapsed ? <RightOutlined /> : <DownOutlined />}
                      </Btn>
                      {!collapsed && (
                        <div className="builder-palette-rows">
                          {items.map(renderRow)}
                        </div>
                      )}
                    </div>
                  );
                })}
              </>);
            })()}
            </>)}
          </ScrollCue>
          )}

          <div className="builder-panel-resize builder-panel-resize-left"
            role="separator" aria-orientation="vertical" tabIndex={0}
            aria-label={tr('formBuilder.resizeLeftPanel')}
            title={tr('formBuilder.resizeLeftPanel')}
            onPointerDown={(event) => startPanelResize('left', event)}
            onKeyDown={(event) => {
              if (event.key === 'ArrowLeft') nudgePanelWidth('left', -8);
              if (event.key === 'ArrowRight') nudgePanelWidth('left', 8);
            }} />
          <div className="builder-center" data-region="builder.canvas">
            <div className="builder-canvas-head" data-row>
              <h3 style={{ margin: 0 }}>{tr('formBuilder.canvas')} <span className="badge">{schema.components.length}</span></h3>
              <span className="builder-history">
                <DsIconBtn label={tr('formBuilder.grid')} icon={<CanonicalIcon action="grid" />} dataIcon="domain:grid" active={showGrid} onClick={() => setShowGrid((value) => !value)} />
                <BuilderCanvasControls
                  leftCollapsed={leftCollapsed}
                  rightCollapsed={rightCollapsed}
                  onToggleLeft={() => setLeftCollapsed((v) => !v)}
                  onToggleRight={() => setRightCollapsed((v) => !v)}
                  zoom={canvasZoom} onZoom={setCanvasZoom} />
              </span>
            </div>
            {selected && breadcrumbVisible(
              componentBreadcrumb(schema.components, selected.id).length) && (
              <nav data-row className="builder-breadcrumb" aria-label={tr('formBuilder.componentPath')}>
                <Btn variant="ghost" className="builder-crumb-root" title={tr('common.form')} onClick={() => setSelectedId(null)}>
                  <span className="builder-crumb-label">{tr('common.form')}</span>
                </Btn>
                {componentBreadcrumb(schema.components, selected.id).map((crumb) => {
                  const crumbLabel = resolveLabel(crumb.label, locale)
                    || crumb.type;
                  return (
                  <span key={crumb.id} className="builder-crumb-seg">
                    <span aria-hidden className="builder-crumb-chevron">
                      <CanonicalIcon action="chevronRight"
                        context="navigation" />
                    </span>
                    <Btn variant="ghost" className={crumb.id === selected.id ? 'active' : ''} title={crumbLabel} aria-current={crumb.id === selected.id ? 'page' : undefined} onClick={() => setSelectedId(crumb.id)}>
                      <PaletteTypeIcon type={crumb.type} />
                      <span className="builder-crumb-label">{crumbLabel}</span>
                    </Btn>
                  </span>
                  );
                })}
              </nav>
            )}
            <div className="builder-canvas-stage"
              onDragOver={onPaperDragOver} onDrop={onPaperDrop}>
            <div className={`builder-paper device-${previewDevice}`}
              onDragOver={onPaperDragOver} onDrop={onPaperDrop}
              style={{ zoom: canvasZoom === 'fit' ? 1 : canvasZoom } as React.CSSProperties}>
            <BuilderList
              components={schema.components}
              parentId={null}
              depth={0}
              locale={locale}
              currentUser={identity.user}
              selectedId={selectedId}
              dropTarget={dropTarget}
              dragType={dragPayload?.type ?? null}
              onSelect={setSelectedId}
              onDuplicate={(id) => {
                const result = duplicateComponent(schema.components, id);
                applyComponents(result.components);
                setSelectedId(result.duplicateId);
              }}
              onRemove={(id) => {
                applyComponents(removeComponent(schema.components, id));
                if (selectedId === id) setSelectedId(null);
              }}
              onDragStartItem={(event, component) => startDrag(event, {
                kind: 'move', id: component.id, type: component.type,
              })}
              onDragEnd={endDrag}
              onDragOverTarget={setDropTarget}
              onDropTarget={onDropAt}
              showGrid={showGrid || dragPayload !== null
                || dropTarget !== null || gridHighlight !== null}
              gridHighlight={gridHighlight}
              onGridHighlight={setGridHighlight}
              onResize={(id, span) => applyComponents(updateComponent(
                schema.components, id,
                { span: span >= 12 ? undefined : span }))}
              onResizeLeft={(id, span, offset) => applyComponents(
                updateComponent(schema.components, id, {
                  span: span >= 12 ? undefined : span,
                  offset: offset === 0 ? undefined : offset,
                }))}
              onMoveSibling={(id, direction) => applyComponents(
                moveSibling(schema.components, id, direction))}
              onRename={(id, label) => {
                const target = findComponent(schema.components, id);
                if (target) {
                  applyComponents(updateComponent(schema.components, id, {
                    label: withLocalizedValue(target.label, locale, label),
                  }));
                }
              }}
            />
            </div>
            </div>

          </div>

          <div className="builder-panel-resize builder-panel-resize-right"
            role="separator" aria-orientation="vertical" tabIndex={0}
            aria-label={tr('formBuilder.resizeRightPanel')}
            title={tr('formBuilder.resizeRightPanel')}
            onPointerDown={(event) => startPanelResize('right', event)}
            onKeyDown={(event) => {
              if (event.key === 'ArrowLeft') nudgePanelWidth('right', 8);
              if (event.key === 'ArrowRight') nudgePanelWidth('right', -8);
            }} />
          {rightCollapsed ? (
            <BuilderPanelRail label={tr('formBuilder.openProperties')}
              onExpand={() => setRightCollapsed(false)} />
          ) : (
          <ScrollCue chip={false} className="builder-properties" label={tr('formBuilder.properties')}>
            <h3 style={{ marginTop: 0 }}>{tr('formBuilder.properties')}</h3>
            {selected ? (<>
              <TextField aria-label={tr('formBuilder.searchProperties')} className="builder-palette-search"
                placeholder={tr('formBuilder.searchProperties1f1e')}
                value={propQuery}
                onChange={(event) => setPropQuery(event.target.value)}  />
              <PropertyPanel
                simpleMode={complexity === 'simple'}
                query={propQuery}
                identity={identity}
                locale={locale}
                component={selected}
                components={schema.components}
                variables={variables.filter((v) => v !== selected.variable)}
                onPatch={patchSelected}
              />
            </>) : (
              <FormOverviewPanel
                identity={identity}
                schema={schema}
                isPage={isPage}
                dirty={dirty}
                onPatch={(patch) => applySchema({ ...schema, ...patch })}
                onSelectFirst={schema.components.length > 0
                  ? () => setSelectedId(schema.components[0].id)
                  : undefined}
              />
            )}
          </ScrollCue>
          )}
        </div>
      )}

      <Drawer title={tr('formBuilder.settings')} placement="right" size="min(420px, 100vw)"
        open={settingsOpen} onClose={() => setSettingsOpen(false)}>
              <div>
                <div className="field">
                  <label htmlFor="builder-key">{tr('common.key')}
                    <Hint text={tr('formBuilder.formIdentifierUsedWhenAttachingToA')} />
                  </label>
                  <TextField id="builder-key" value={schema.key}
                    onChange={(event) => applySchema({ ...schema, key: event.target.value })}  />
                </div>
                <div className="field">
                  <label htmlFor="builder-name">{tr('formBuilder.formName')}
                    <Hint text={tr('formBuilder.displayNameInDesignWorkMultilingualVia')} />
                  </label>
                  <TextField id="builder-name" value={singleTextValue(schema.name)}
                    onChange={(event) => applySchema({
                      ...schema, name: withSingleText(event.target.value),
                    })}  />
                </div>
                {!isPage && (<>
                <h3>{tr('formBuilder.outcomes')}
                  <Hint text={tr('formBuilder.taskCompletionButtonEGApproveReject')} />
                </h3>
            {schema.outcomes.map((outcome, index) => (
              <div key={index} className="builder-outcome">
                <TextField aria-label={tr('formBuilder.outcomeValue')} value={outcome.value}
                  onChange={(event) => applySchema({
                    ...schema,
                    outcomes: updateOutcome(schema.outcomes, index,
                      { value: event.target.value }),
                  })}  />
                <TextField aria-label={tr('formBuilder.outcomeLabel')}
                  value={singleTextValue(outcome.label)} placeholder={tr('common.label')}
                  onChange={(event) => applySchema({
                    ...schema,
                    outcomes: updateOutcome(schema.outcomes, index,
                      { label: withSingleText(event.target.value) }),
                  })}  />
                <CheckboxField className="builder-check" label={tr('formBuilder.primary')} checked={Boolean(outcome.primary)} onChange={(event) => applySchema({
                      ...schema,
                      outcomes: updateOutcome(schema.outcomes, index,
                        { primary: event.target.checked || undefined }),
                    })} />
                <CheckboxField className="builder-check" label={tr('formBuilder.skipValidation')} checked={Boolean(outcome.ignoreValidation)} onChange={(event) => applySchema({
                      ...schema,
                      outcomes: updateOutcome(schema.outcomes, index,
                        { ignoreValidation: event.target.checked || undefined }),
                    })} />
                <CheckboxField className="builder-check" label={tr('formBuilder.dropPayload')} checked={Boolean(outcome.ignorePayload)} onChange={(event) => applySchema({
                      ...schema,
                      outcomes: updateOutcome(schema.outcomes, index,
                        { ignorePayload: event.target.checked || undefined }),
                    })} />
                <DsIconBtn label={tr('common.up')} disabled={index === 0}
                  onClick={() => applySchema({
                    ...schema, outcomes: moveOutcome(schema.outcomes, index, -1),
                  })} icon={<ArrowUpOutlined />} dataIcon="chevronUp" />
                <DsIconBtn label={tr('common.down')}
                  disabled={index === schema.outcomes.length - 1}
                  onClick={() => applySchema({
                    ...schema, outcomes: moveOutcome(schema.outcomes, index, 1),
                  })} icon={<ArrowDownOutlined />} dataIcon="chevronDown" />
                <DsIconBtn label={tr('formBuilder.deleteOutcome')} danger onClick={() => applySchema({
                    ...schema, outcomes: removeOutcome(schema.outcomes, index),
                  })} icon={<DeleteOutlined />} dataIcon="trash" />
                {outcomeProblems(schema.outcomes)
                  .filter((problem) => problem.index === index)
                  .map((problem) => (
                    <p key={problem.kind} role="alert"
                      style={{ color: 'var(--ds-danger, #cf1322)', fontSize: 12, margin: '4px 0 0' }}>
                      {tr(problem.kind === 'blank'
                        ? 'formBuilder.outcomeBlank'
                        : 'formBuilder.outcomeDuplicate')}
                    </p>
                  ))}
                {/* Đơn giản: Outcome cơ bản ở trên; phần nâng cao
                    (điều kiện/quyền/xác nhận/điều hướng) ẩn tại đây
                    nhưng badge dock liệt kê chỉ-đọc, không giấu lặng. */}
                <details className="builder-outcome-more"
                  hidden={complexity === 'simple'}>
                  <summary>{tr('common.advanced')}</summary>
                  <ConditionEditor title={tr('formBuilder.showWhen')} hint={tr('formBuilder.hintVisibleWhen')}
                    condition={outcome.visibleWhen} variables={variables}
                    onChange={(condition) => applySchema({
                      ...schema,
                      outcomes: updateOutcome(schema.outcomes, index,
                        { visibleWhen: condition }),
                    })} />
                  <ConditionEditor title={tr('formBuilder.enableWhen')} hint={tr('formBuilder.hintEnabledWhen')}
                    condition={outcome.enabledWhen} variables={variables}
                    onChange={(condition) => applySchema({
                      ...schema,
                      outcomes: updateOutcome(schema.outcomes, index,
                        { enabledWhen: condition }),
                    })} />
                  <div className="field">
                    <label>{tr('formBuilder.outcomePermissionGroups')}
                      <Hint text={tr('formBuilder.outcomePermissionGroupsHint')} /></label>
                    <TextField aria-label={tr('formBuilder.outcomePermissionGroups')}
                      value={(outcome.permissionGroups ?? []).join(', ')}
                      placeholder="ke-toan, quan-ly"
                      onChange={(event) => applySchema({
                        ...schema,
                        outcomes: updateOutcome(schema.outcomes, index, {
                          permissionGroups: event.target.value.split(',')
                            .map((group) => group.trim()).filter(Boolean),
                        }),
                      })} />
                  </div>
                  <CheckboxField className="builder-check"
                    label={tr('formBuilder.outcomeConfirm')}
                    checked={Boolean(outcome.confirm)}
                    onChange={(event) => applySchema({
                      ...schema,
                      outcomes: updateOutcome(schema.outcomes, index, {
                        confirm: event.target.checked
                          ? (typeof outcome.confirm === 'object'
                            ? outcome.confirm : true)
                          : undefined,
                      }),
                    })} />
                  {outcome.confirm ? (<>
                  <div className="field">
                    <label>{tr('formBuilder.outcomeConfirmTitle')}</label>
                    <TextField aria-label={tr('formBuilder.outcomeConfirmTitle')}
                      value={singleTextValue(
                        typeof outcome.confirm === 'object'
                          ? outcome.confirm.title : undefined)}
                      onChange={(event) => applySchema({
                        ...schema,
                        outcomes: updateOutcome(schema.outcomes, index, {
                          confirm: {
                            ...(typeof outcome.confirm === 'object'
                              ? outcome.confirm : {}),
                            title: event.target.value
                              ? withSingleText(event.target.value)
                              : undefined,
                          },
                        }),
                      })} />
                  </div>
                  <div className="field">
                    <label>{tr('formBuilder.outcomeConfirmMessage')}</label>
                    <TextField aria-label={tr('formBuilder.outcomeConfirmMessage')}
                      value={singleTextValue(
                        typeof outcome.confirm === 'object'
                          ? outcome.confirm.message : undefined)}
                      onChange={(event) => applySchema({
                        ...schema,
                        outcomes: updateOutcome(schema.outcomes, index, {
                          confirm: {
                            ...(typeof outcome.confirm === 'object'
                              ? outcome.confirm : {}),
                            message: event.target.value
                              ? withSingleText(event.target.value)
                              : undefined,
                          },
                        }),
                      })} />
                  </div>
                  </>) : null}
                  <div className="field">
                    <label>{tr('formBuilder.subform')}
                      <Hint text={tr('formBuilder.formDefinitionKeyOpenedWithThisOutcome')} /></label>
                    <TextField aria-label={tr('formBuilder.optionalOutcomeForm')}
                      value={outcome.optionalOutcomeFormKey ?? ''}
                      placeholder={tr('formBuilder.vdFormKey')}
                      onChange={(event) => applySchema({
                        ...schema,
                        outcomes: updateOutcome(schema.outcomes, index,
                          { optionalOutcomeFormKey: event.target.value || undefined }),
                      })}  />
                  </div>
                  <div className="field">
                    <label>{tr('formBuilder.navigation')}
                      <Hint text={tr('formBuilder.navigationAfterSuccessfulSubmitRelativeOrHttp')} /></label>
                    <TextField aria-label={tr('formBuilder.navigationURL')}
                      value={outcome.navigationUrl ?? ''} placeholder="/work"
                      onChange={(event) => applySchema({
                        ...schema,
                        outcomes: updateOutcome(schema.outcomes, index,
                          { navigationUrl: event.target.value || undefined }),
                      })}  />
                  </div>
                  <div className="field">
                    <label>{tr('formBuilder.style')}
                      <Hint text={tr('formBuilder.extraCSSClassOnTheOutcomeButton')} /></label>
                    <SelectField aria-label={tr('formBuilder.styleClass')}
                      value={outcome.styleClass ?? ''}
                      onChange={(event) => applySchema({
                        ...schema,
                        outcomes: updateOutcome(schema.outcomes, index,
                          { styleClass: (event.target.value || undefined) as
                            StyleClass | undefined }),
                      })}>
                      <option value="">—</option>
                      {STYLE_CLASSES.map((name) => (
                        <option key={name} value={name}>{name}</option>
                      ))}
                    </SelectField>
                  </div>
                </details>
              </div>
            ))}
            <DsIconBtn label={tr('formBuilder.addOutcome')} onClick={() => applySchema({
                ...schema, outcomes: [...schema.outcomes, createOutcome(schema.outcomes)],
              })} icon={<PlusOutlined />} dataIcon="plus" />
                </>)}
                <h3>{tr('common.definition')}</h3>
                <div className="field">
                  <label htmlFor="builder-open">{tr('common.definition')}</label>
                  <SelectField id="builder-open" value={openKey}
                    onChange={(event) => setOpenKey(event.target.value)}>
                    <option value="">{tr('formBuilder.select')}</option>
                    {definitions.map((definition) => (
                      <option key={definition.key} value={definition.key}>
                        {definition.key}
                        {definition.version ? ` v${definition.version}` : ''}
                        {definition.status === 'DRAFT'
                          ? ` · ${tr('formBuilder.listStatusDraft')}`
                          : definition.hasDraft
                            ? ` · ${tr('formBuilder.listStatusHasDraft')}` : ''}
                        {` · ${resolveLabel(definition.name, locale)}`}
                      </option>
                    ))}
                  </SelectField>
                </div>
                <div className="row" style={{ marginBottom: 12 }}>
                  <DsIconBtn label={tr('formBuilder.openDefinition')} disabled={busy || !openKey}
                    onClick={() => void openDefinition()} icon={<FolderOpenOutlined />} dataIcon="domain:open" />
                  <DsIconBtn label={tr('formBuilder.refreshList')} disabled={busy}
                    onClick={() => void refreshDefinitions()} icon={<ReloadOutlined />} dataIcon="refresh" />
                </div>
                <div className="field">
                  <label htmlFor="builder-new-key">{tr('formBuilder.newKey')}</label>
                  <TextField id="builder-new-key" placeholder={tr('formBuilder.vdLeaveRequest')}
                    value={newKey}
                    onChange={(event) => setNewKey(event.target.value)}  />
                </div>
                <div className="field">
                  <label htmlFor="builder-new-name">{tr('formBuilder.newName')}</label>
                  <TextField id="builder-new-name"
                    value={newName}
                    onChange={(event) => setNewName(event.target.value)}  />
                </div>
                <DsIconBtn label={tr('formBuilder.createNewForm')} onClick={createNew} icon={<FileAddOutlined />} dataIcon="domain:new-file" />
              </div>
      </Drawer>

      {previewMode && (<>
      <div className="row builder-preview-head">
        <span className="muted" style={{ fontSize: 12 }}>
          {tr('common.preview')}
        </span>
        <label className="muted" style={{ fontSize: 12 }}>
          {tr('formBuilder.viewAs')}{' '}
          <SelectField aria-label={tr('formBuilder.viewAs')}
            value={viewAsMode}
            onChange={(event) => setViewAsMode(
              event.target.value as ViewAsMode)}>
            <option value="mine">{tr('formBuilder.viewAsMine')}</option>
            <option value="admin">{tr('formBuilder.viewAsAdmin')}</option>
            <option value="outsider">
              {tr('formBuilder.viewAsOutsider')}</option>
            <option value="custom">{tr('formBuilder.viewAsCustom')}</option>
          </SelectField>
        </label>
        {viewAsMode === 'custom' ? (
          <TextField aria-label={tr('formBuilder.viewAsGroups')}
            value={viewAsCustom} placeholder="ke-toan, sales"
            onChange={(event) => setViewAsCustom(event.target.value)} />
        ) : null}
        <Btn variant="secondary" size="sm" className="builder-mini"
          aria-pressed={sampleData}
          onClick={() => {
            if (sampleData) { setSampleData(false); resetPreviewData(); }
            else setSampleData(true);
          }}>
          {tr(sampleData
            ? 'formBuilder.clearSampleData' : 'formBuilder.sampleData')}
        </Btn>
        <Btn variant="secondary" size="sm" className="builder-mini" onClick={resetPreviewData}>
          {tr('formBuilder.clearTestInput')}
        </Btn>
      </div>
      {viewAsMode !== 'mine' ? (
        <p className="muted" data-view-as-banner="true"
          style={{ fontSize: 12, margin: '4px 0' }}>
          {tr('formBuilder.viewAsBanner',
            [viewAsGroups.join(', ') || '—'])}
        </p>
      ) : null}
      <div className={`builder-preview-frame device-${previewDevice}`}>
      {viewAsBlocked(previewSchema.allowedGroups, viewAsGroups) ? (
        <p data-view-as-blocked="true" style={{ fontSize: 13 }}>
          {tr('formBuilder.viewAsBlocked')}
        </p>
      ) : (
      <AntdFormView
        key={`builder-preview-${previewNonce}-${sampleData}-${previewLocale}-${identity.tenant}-${identity.user}-${viewAsGroups.join(',')}`}
        identity={identity}
        displayGroups={viewAsGroups}
        schema={previewSchema}
        locale={previewLocale}
        handlers={handlers}
        dryRun
        sampleData={sampleData}
        initialData={previewInitialData}
        onDataChange={(values) => {
          previewDataRef.current = previewDataFromValues(
            values, previewSchemaRef.current ?? previewSchema);
        }}
      />
      )}
      </div>
      </>)}
    </div>
  );
}


/** Đếm thành phần đệ quy (kể cả trong khung/bảng/thẻ) cho tổng quan. */
function countComponents(components: FormComponent[]): number {
  return components.reduce((sum, component) => sum + 1
    + countComponents(component.components ?? [])
    + countComponents(component.detailComponents ?? [])
    + sectionListOf(component).reduce(
      (inner, section) => inner + countComponents(section.components), 0),
  0);
}

/**
 * Panel Thuộc tính khi chưa chọn thành phần (UI9C): hướng dẫn ngắn +
 * thông tin chung sửa được thật (tên/mô tả/nhóm được xem/yêu thích)
 * + trạng thái lưu/triển khai + số thành phần. Trước đây panel trống
 * 60% màn hình chỉ với một câu nhắc chọn thành phần.
 */
/** L04: deploy xong chưa đủ — Trang mẫu phải gắn vào menu một ứng
 *  dụng mới tới được runtime. Chọn app + gắn ngay tại overview,
 *  gắn xong mở thẳng trang runtime. Đã gắn thì chỉ hiện nút mở. */
function PageMountMenu({ identity, schema }: {
  identity: Identity;
  schema: FormSchema;
}) {
  const [apps, setApps] = useState<
    { appKey: string; appName: string; urlSegment: string;
      mountedPageUrl?: string }[]>([]);
  const [appKey, setAppKey] = useState('');
  const [busy, setBusy] = useState(false);
  const [runtimeHash, setRuntimeHash] = useState<string | null>(null);
  useEffect(() => {
    let alive = true;
    // L04 chicken-egg: danh sách runtime ẩn app chưa có trang nào
    // nên app mới không gắn được trang đầu tiên. Nguồn chọn app là
    // Design (mọi app), runtime chỉ bổ sung trạng thái đã gắn.
    let loadError: unknown = null;
    const capture = <T,>(fallback: T) => (e: unknown): T => {
      loadError ??= e;
      return fallback;
    };
    Promise.all([
      designApi.listApps(identity).catch(capture([])),
      workspaceAppApi.list(identity).catch(capture(null)),
    ]).then(([designApps, runtime]) => {
      if (!alive) return;
      if (loadError) toastError(describeError(loadError));
      const runtimeByKey = new Map((runtime?.apps ?? [])
        .map((app) => [app.appKey, app]));
      const next = designApps.map((app) => {
        const mounted = runtimeByKey.get(app.key);
        return {
          appKey: app.key, appName: app.name,
          urlSegment: mounted?.urlSegment ?? '',
          mountedPageUrl: mounted?.pages.find(
            (page) => page.pageKey === schema.key)?.urlSegment,
        };
      });
      setApps(next);
      setAppKey((current) => current || next[0]?.appKey || '');
    });
    return () => { alive = false; };
  }, [identity, schema.key]);
  const selected = apps.find((app) => app.appKey === appKey);
  const mount = async () => {
    if (!selected || busy) return;
    if (selected.mountedPageUrl) {
      setRuntimeHash(pageHash(
        selected.urlSegment, selected.mountedPageUrl));
      return;
    }
    setBusy(true);
    try {
      const config = await workspaceAppApi.getConfig(
        identity, selected.appKey);
      const result = mountPageInConfig(config, schema.key, schema.name);
      // Gắn vào menu là ý định đưa trang ra runtime: app mới mặc
      // định chưa bật, không bật thì gắn xong vẫn không thấy.
      if (result.added || !config.enabled) {
        await workspaceAppApi.saveConfig(identity, selected.appKey, {
          ...result.config, enabled: true,
          expectedVersion: config.version,
        });
      }
      setApps((current) => current.map((app) => (
        app.appKey === selected.appKey
          ? { ...app, urlSegment: config.urlSegment,
              mountedPageUrl: result.pageUrl } : app)));
      setRuntimeHash(pageHash(config.urlSegment, result.pageUrl));
      toastSuccess(tr(result.added
        ? 'formBuilder.mountMenuDone'
        : 'formBuilder.mountMenuAlready'));
    } catch (e) {
      toastError(describeError(e));
    } finally {
      setBusy(false);
    }
  };
  return (
    <div className="field">
      <label>{tr('formBuilder.mountMenu')}</label>
      {apps.length === 0 ? (
        <p className="muted" style={{ fontSize: 12 }}>
          {tr('formBuilder.noApp')}
        </p>
      ) : (
        <div className="row">
          <SelectField aria-label={tr('formBuilder.mountMenuApp')}
            value={appKey}
            onChange={(e) => {
              setAppKey(e.target.value);
              setRuntimeHash(null);
            }}>
            {apps.map((app) => (
              <option key={app.appKey} value={app.appKey}>
                {app.appName}
              </option>
            ))}
          </SelectField>
          <Btn variant="secondary" size="sm" className="builder-mini"
            disabled={busy || !selected} onClick={() => void mount()}>
            {selected?.mountedPageUrl
              ? <EyeOutlined aria-hidden />
              : <PlusOutlined aria-hidden />}{' '}
            {tr(selected?.mountedPageUrl
              ? 'formBuilder.mountMenuAlready'
              : 'formBuilder.mountMenu')}
          </Btn>
          {runtimeHash && (
            <a href={runtimeHash}>{tr('formBuilder.openRuntime')}</a>
          )}
        </div>
      )}
    </div>
  );
}

function FormOverviewPanel({ identity, schema, isPage, dirty, onPatch, onSelectFirst }: {
  identity: Identity;
  schema: FormSchema;
  isPage: boolean;
  dirty: boolean;
  onPatch: (patch: Partial<FormSchema>) => void;
  onSelectFirst?: () => void;
}) {
  return (
    <div className="builder-overview">
      <p className="muted builder-overview-hint">
        {tr('formBuilder.overviewHint')}
      </p>
      {onSelectFirst && (
        <Btn variant="secondary" size="sm" className="builder-mini"
          onClick={onSelectFirst}>
          {tr('formBuilder.selectFirstComponent')}
        </Btn>
      )}
      <h4 className="builder-overview-title">
        {tr(isPage ? 'formBuilder.pageOverview' : 'formBuilder.formOverview')}
      </h4>
      <div className="field">
        <label htmlFor="overview-name">
          {tr(isPage ? 'common.page' : 'formBuilder.formName')}
        </label>
        <TextField id="overview-name" value={singleTextValue(schema.name)}
          onChange={(event) => onPatch({
            name: withSingleText(event.target.value),
          })} />
      </div>
      <div className="field">
        <label htmlFor="overview-description">{tr('common.description')}</label>
        <TextAreaField id="overview-description" rows={3}
          value={singleTextValue(schema.description)}
          onChange={(event) => onPatch({
            description: event.target.value
              ? withSingleText(event.target.value) : undefined,
          })} />
      </div>
      <div className="field">
        <label htmlFor="overview-groups">
          {tr('formBuilder.allowedGroups')}
          <Hint text={tr('formBuilder.allowedGroupsHint')} />
        </label>
        <TextField id="overview-groups"
          value={(schema.allowedGroups ?? []).join(', ')}
          placeholder="mua-hang, ke-toan"
          onChange={(event) => onPatch({
            allowedGroups: event.target.value.split(',')
              .map((group) => group.trim()).filter(Boolean),
          })} />
      </div>
      {isPage && (
        <PageMountMenu identity={identity} schema={schema} />
      )}
      <CheckboxField className="builder-check"
        label={tr('formBuilder.favorite')}
        checked={Boolean(schema.favorite)}
        onChange={(event) => onPatch({
          favorite: event.target.checked || undefined,
        })} />
      {!isPage && (<>
        <h4 className="builder-overview-title">
          {tr('formBuilder.outcomes')}
          <Hint text={tr('formBuilder.taskCompletionButtonEGApproveReject')} />
        </h4>
        {schema.outcomes.map((outcome, index) => (
          <div key={index} className="builder-outcome">
            <TextField aria-label={tr('formBuilder.outcomeValue')}
              value={outcome.value}
              onChange={(event) => onPatch({
                outcomes: updateOutcome(schema.outcomes, index,
                  { value: event.target.value }),
              })} />
            <TextField aria-label={tr('formBuilder.outcomeLabel')}
              value={singleTextValue(outcome.label)}
              placeholder={tr('common.label')}
              onChange={(event) => onPatch({
                outcomes: updateOutcome(schema.outcomes, index,
                  { label: withSingleText(event.target.value) }),
              })} />
            <CheckboxField className="builder-check"
              label={tr('formBuilder.primary')}
              checked={Boolean(outcome.primary)}
              onChange={(event) => onPatch({
                outcomes: updateOutcome(schema.outcomes, index,
                  { primary: event.target.checked || undefined }),
              })} />
            <DsIconBtn label={tr('formBuilder.deleteOutcome')} danger
              onClick={() => onPatch({
                outcomes: removeOutcome(schema.outcomes, index),
              })} icon={<DeleteOutlined />} dataIcon="trash" />
          </div>
        ))}
        <DsIconBtn label={tr('formBuilder.addOutcome')}
          onClick={() => onPatch({
            outcomes: [...schema.outcomes, createOutcome(schema.outcomes)],
          })} icon={<PlusOutlined />} dataIcon="plus" />
      </>)}
      <dl className="builder-overview-stats">
        <div>
          <dt>{tr('common.status')}</dt>
          <dd>
            <span aria-hidden className={`status-dot ${dirty ? 'dirty' : 'clean'}`} />
            {' '}{tr(dirty
              ? 'formBuilder.unsavedChanges' : 'formBuilder.savedState')}
          </dd>
        </div>
        <div>
          <dt>{tr('common.versions')}</dt>
          <dd>{schema.version
            ? `v${schema.version}` : tr('design.notDeployed')}</dd>
        </div>
        <div>
          <dt>{tr('formBuilder.componentCount')}</dt>
          <dd>{countComponents(schema.components)}</dd>
        </div>
        {!isPage && (
          <div>
            <dt>{tr('formBuilder.outcomeCount')}</dt>
            <dd>{schema.outcomes.length}</dd>
          </div>
        )}
      </dl>
    </div>
  );
}

/** work-action props: chọn action model theo key/tên (datalist). */
function WorkActionProps({ identity, component, onPatch }: {
  identity: Identity;
  component: FormComponent;
  onPatch: (patch: Partial<FormComponent>) => void;
}) {
  const [options, setOptions] = useState<{ key: string; name: string }[]>([]);
  useEffect(() => {
    modelTypesApi.list<ActionContent>(identity, 'action')
      .then((body) => setOptions(body.items.map((item) => ({
        key: item.key, name: item.name,
      }))))
      .catch(() => setOptions([]));
  }, [identity]);
  const value = component.actionKey
    ?? component.actiondefinitionkey?.key ?? '';
  return (
    <div className="field">
      <label htmlFor="prop-action-key">{tr('common.action')}</label>
      <TextField id="prop-action-key" list="work-action-options"
        value={value} placeholder={tr('formBuilder.vdActionKey')}
        onChange={(event) => onPatch({
          actionKey: event.target.value,
          actiondefinitionkey: event.target.value
            ? { key: event.target.value } : undefined,
        })}  />
      <datalist id="work-action-options">
        {options.map((option) => (
          <option key={option.key} value={option.key}>
            {option.name}
          </option>
        ))}
      </datalist>
    </div>
  );
}

/** scopeDetail (L25): scopeType/scopeFormKey/columns runtime đọc thật
 *  (AntdDisplay ScopeDetailView) nên panel phải sửa được, không chỉ
 *  qua JSON. Cột trống = suy từ biểu mẫu phạm vi lúc runtime. */
function ScopeDetailEditor({ component, onPatch }: {
  component: FormComponent;
  onPatch: (patch: Partial<FormComponent>) => void;
}) {
  return (
    <div>
      <div className="grid-2">
        <div className="field">
          <label>{tr('formBuilder.scopeType')}</label>
          <SelectField aria-label={tr('formBuilder.scopeType')}
            value={component.scopeType ?? 'none'}
            onChange={(e) => onPatch({
              scopeType: e.target.value as FormComponent['scopeType'],
            })}>
            <option value="none">{tr('formBuilder.scopeNone')}</option>
            <option value="case">{tr('common.case')}</option>
            <option value="process">{tr('common.process')}</option>
          </SelectField>
        </div>
        <div className="field">
          <label>{tr('formBuilder.scopeFormKey')}</label>
          <TextField aria-label={tr('formBuilder.scopeFormKey')}
            value={component.scopeFormKey ?? ''}
            onChange={(e) => onPatch({
              scopeFormKey: e.target.value.trim() || undefined,
            })} />
        </div>
      </div>
      <ColumnsEditor component={component} onPatch={onPatch} />
    </div>
  );
}

/** Datasource page hợp nhất: type + key + parameters bind {{...}} + cột. */
function PageDatasourceEditor({ identity, component, onPatch }: {
  identity: Identity;
  component: FormComponent;
  onPatch: (patch: Partial<FormComponent>) => void;
}) {
  const ds = component.pageDatasource ?? { type: 'tasks' as const };
  const patchDs = (patch: Record<string, unknown>) => onPatch({
    pageDatasource: { ...ds, ...patch } as FormComponent['pageDatasource'],
  });
  // L20: parameters có hai nhà (ds.parameters + component.parameters,
  // runtime merge ds trước, component thắng). Panel hiện bản merge và
  // ghi về một nhà duy nhất component.parameters, xoá bản ds để
  // không còn giá trị ẩn panel không thấy mà runtime vẫn đọc.
  const mergedParameters = {
    ...((ds as { parameters?: Record<string, unknown> }).parameters ?? {}),
    ...(component.parameters ?? {}),
  };
  const [paramsText, setParamsText] = useState(
    () => JSON.stringify(mergedParameters, null, 1));
  useEffect(() => {
    setParamsText(JSON.stringify(mergedParameters, null, 1));
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [component.id]);
  return (
    <div>
      <div className="field">
        <label>{tr('formBuilder.datasource')}</label>
        <SelectField aria-label={tr('formBuilder.pageDatasourceType')} value={ds.type}
          onChange={(event) => {
            // L20: đổi kind loại field kind cũ + gieo mặc định
            // canonical (static items/query/registry sourceId).
            onPatch({
              pageDatasource: switchPageDatasourceKind(
                ds as Record<string, unknown>, event.target.value,
              ) as FormComponent['pageDatasource'],
            });
          }}>
          {['tasks', 'cases', 'processes', 'slaDefinitions', 'masterData',
            'dataObject', 'serviceRegistry', 'query', 'static', 'queryModel',
            'registry'].map((type) => (
            <option key={type} value={type}>
              {type === 'registry' ? tr('dataSource.registry') : type}
            </option>
          ))}
        </SelectField>
      </div>
      {ds.type === 'masterData' && (
        <div className="field"><label>{tr('common.collection')}</label>
          <TextField value={'collectionKey' in ds ? ds.collectionKey : ''}
            onChange={(e) => patchDs({ collectionKey: e.target.value })}  /></div>
      )}
      {ds.type === 'dataObject' && (
        <div className="field"><label>{tr('common.definition')}</label>
          <TextField value={'definitionKey' in ds ? ds.definitionKey : ''}
            onChange={(e) => patchDs({ definitionKey: e.target.value })}  /></div>
      )}
      {ds.type === 'queryModel' && (
        <div className="grid-2">
          <div className="field"><label>{tr('formBuilder.queryKey')}</label>
            <TextField aria-label={tr('formBuilder.queryModelKey')}
              value={'queryKey' in ds ? ds.queryKey : ''}
              placeholder="loanCaseQuery"
              onChange={(e) => patchDs({ queryKey: e.target.value })}  /></div>
          <div className="field"><label>{tr('common.source')}</label>
            <SelectField aria-label={tr('formBuilder.querySourceIndex')}
              value={'sourceIndex' in ds ? ds.sourceIndex ?? 'case-instances' : 'case-instances'}
              onChange={(e) => patchDs({ sourceIndex: e.target.value })}>
              <option value="case-instances">{tr('formBuilder.caseInstances')}</option>
              <option value="work-instances">{tr('formBuilder.workInstances')}</option>
            </SelectField></div>
        </div>
      )}
      {ds.type === 'registry' && (
        <DataSourcePicker identity={identity}
          value={{
            sourceId: 'sourceId' in ds ? ds.sourceId : '',
            fields: 'fields' in ds ? ds.fields ?? [] : [],
          }}
          onChange={(next) => patchDs({
            sourceId: next.sourceId, fields: next.fields,
          })} />
      )}
      {ds.type === 'serviceRegistry' && (
        <div className="grid-2">
          <div className="field"><label>{tr('common.service')}</label>
            <TextField value={'serviceKey' in ds ? ds.serviceKey : ''}
              onChange={(e) => patchDs({ serviceKey: e.target.value })}  /></div>
          <div className="field"><label>{tr('common.operation')}</label>
            <TextField value={'operationKey' in ds ? ds.operationKey : ''}
              onChange={(e) => patchDs({ operationKey: e.target.value })}  /></div>
        </div>
      )}
      {ds.type === 'static' && (
        <StaticItemsEditor items={ds.items} resetKey={component.id}
          onChange={(items) => patchDs({ items })} />
      )}
      {ds.type === 'query' && (
        <QueryDatasourceEditor query={ds.query}
          onChange={(query) => patchDs({ query })} />
      )}
      <div className="field">
        <label>{tr('formBuilder.keywordVariable')}</label>
        <TextField aria-label={tr('formBuilder.keywordVariable')}
          placeholder="keyword" value={component.keywordVariable ?? ''}
          onChange={(e) => onPatch({
            keywordVariable: e.target.value.trim() || undefined,
          })} />
      </div>
      <div className="field">
        <label>{tr('common.parameters')} <Hint text={tr('formBuilder.jSONFieldValueOrExpressionEG')} /></label>
        <TextAreaField aria-label={tr('formBuilder.pageParameters')} rows={3} value={paramsText}
          onChange={(event) => {
            setParamsText(event.target.value);
            try {
              const { parameters: _dsParams, ...dsRest } = ds as
                Record<string, unknown>;
              onPatch({
                parameters: JSON.parse(event.target.value),
                pageDatasource: dsRest as
                  FormComponent['pageDatasource'],
              });
            } catch { /* JSON chưa hợp lệ: giữ text, chưa patch */ }
          }}  />
      </div>
      {component.type === 'kpi' && (
        <div className="grid-2">
          <div className="field"><label>{tr('common.aggregate')}</label>
            <SelectField value={component.aggregate ?? 'count'}
              onChange={(e) => onPatch({
                aggregate: e.target.value as FormComponent['aggregate'],
              })}>
              <option value="count">count</option>
              <option value="sum">sum</option>
              <option value="avg">avg</option>
            </SelectField></div>
          <div className="field"><label>{tr('formBuilder.valueField')}</label>
            <TextField value={component.valueField ?? ''}
              onChange={(e) => onPatch({ valueField: e.target.value || undefined })}  /></div>
        </div>
      )}
      {component.type === 'chart' && (
        <div className="grid-2">
          <div className="field"><label>{tr('common.groupBy')}</label>
            <SelectField aria-label={tr('formBuilder.chartDimension')}
              value={['status', 'definitionKey', 'assignee', 'startedBy',
                'startDay', 'startMonth', 'createDay', 'createMonth',
                'dueDay', 'name'].includes(component.labelField ?? '')
                ? component.labelField : ''}
              onChange={(e) => onPatch({
                labelField: e.target.value || undefined,
                valueField: e.target.value ? undefined : component.valueField,
              })}>
              <option value="">{tr('formBuilder.anyField')}</option>
              <option value="status">{tr('common.status')}</option>
              <option value="definitionKey">{tr('formBuilder.definition')}</option>
              <option value="assignee">{tr('common.assignee')}</option>
              <option value="startedBy">{tr('formBuilder.creator')}</option>
              <option value="startDay">{tr('formBuilder.startDate')}</option>
              <option value="startMonth">{tr('formBuilder.startMonth')}</option>
              <option value="createDay">{tr('formBuilder.createdDate')}</option>
              <option value="createMonth">{tr('formBuilder.createdMonth')}</option>
              <option value="dueDay">{tr('common.dueDate')}</option>
              <option value="name">{tr('common.name60f6')}</option>
            </SelectField></div>
          <div className="field"><label>{tr('formBuilder.labelField')}</label>
            <TextField aria-label={tr('formBuilder.chartLabelField')} value={component.labelField ?? ''}
              onChange={(e) => onPatch({ labelField: e.target.value || undefined })}  /></div>
          <div className="field"><label>{tr('formBuilder.valueField')}</label>
            <TextField value={component.valueField ?? ''}
              placeholder={tr('formBuilder.blankCount')}
              onChange={(e) => onPatch({ valueField: e.target.value || undefined })}  /></div>
        </div>
      )}
      {component.type === 'datatable' && (
        <DatatableOptionsEditor component={component} onPatch={onPatch} />
      )}
      {(component.type === 'datatable' || component.type === 'list') && (
        <ColumnsEditor component={component} onPatch={onPatch} />
      )}
      <div className="grid-2">
        {component.type === 'datatable' && (
          <CheckboxField className="builder-check" label={tr('common.exportCSV')} checked={Boolean(component.exportCsv)} onChange={(e) => onPatch({ exportCsv: e.target.checked || undefined })} />
        )}
        {component.type !== 'datatable' && (
          <div className="field"><label>{tr('formBuilder.pollingS')}</label>
            <TextField type="number" min={0} max={3600} step={5}
              aria-label={tr('formBuilder.pollingS')}
              value={component.pollingSeconds ?? ''}
              onChange={(e) => onPatch({
                // Sàn 5/trần 3600 như BE: nhập 1-4 canonical lên 5.
                pollingSeconds: parsePollingInput(e.target.value),
              })}  /></div>
        )}
      </div>
    </div>
  );
}

/** Tab Hiển thị: variant/size nút + styling an toàn (màu hex qua color
 *  picker, align, style class định sẵn). Không CSS tùy ý. */
function StyleEditor({ component, onPatch }: {
  component: FormComponent;
  onPatch: (patch: Partial<FormComponent>) => void;
}) {
  const style = component.style ?? {};
  const patchStyle = (patch: Partial<ComponentStyle>) => {
    const next = { ...style, ...patch };
    (Object.keys(next) as (keyof ComponentStyle)[]).forEach((key) => {
      if (next[key] === undefined) delete next[key];
    });
    onPatch({ style: Object.keys(next).length ? next : undefined });
  };
  const colorField = (
    label: string, field: 'background' | 'borderColor' | 'textColor',
    fallback: string,
  ) => (
    <div className="field">
      <label>{label}</label>
      <span className="row">
        <TextField type="color" aria-label={label}
          value={style[field] ?? fallback}
          onChange={(event) => patchStyle({ [field]: event.target.value })}  />
        {style[field] && (
          <DsIconBtn label={tr('common.delete0514', [label.toLowerCase()])}
            onClick={() => patchStyle({ [field]: undefined })} icon={<DeleteOutlined />} dataIcon="trash" />
        )}
      </span>
    </div>
  );
  if (!supportsStyle(component.type)) {
    return <p className="muted" style={{ fontSize: 12 }}>{tr('formBuilder.noStyle')}</p>;
  }
  return (
    <div>
      {(isButtonComponent(component.type) || component.type === 'modal') && (
        <InspectorRow
          label={`${tr('formBuilder.variant')} / ${tr('formBuilder.size')}`}
          changed={component.variant !== undefined
            || component.size !== undefined}
          onReset={() => onPatch({
            variant: undefined, size: undefined,
          })}>
          <span className="insp-paired">
            <PairedSelect id="prop-variant"
              ariaLabel={tr('formBuilder.variant')}
              value={component.variant ?? 'default'}
              onChange={(value) => onPatch({
                variant: value === 'default'
                  ? undefined : value as ButtonVariant,
              })}
              options={BUTTON_VARIANTS.map((variant) => ({
                value: variant, label: variant,
              }))} />
            <PairedSelect id="prop-size"
              ariaLabel={tr('formBuilder.size')}
              value={component.size ?? 'middle'}
              onChange={(value) => onPatch({
                size: value === 'middle'
                  ? undefined : value as ButtonSize,
              })}
              options={BUTTON_SIZES.map((size) => ({
                value: size, label: size,
              }))} />
          </span>
        </InspectorRow>
      )}
      <div className="builder-style-colors">
        {colorField(tr('formBuilder.background'), 'background', DS_TOKENS.color.surface)}
        {colorField(tr('formBuilder.border'), 'borderColor', DS_TOKENS.color.borderSubtle)}
        {colorField(tr('formBuilder.text'), 'textColor', DS_TOKENS.color.text)}
      </div>
      <div className="grid-3">
        <div className="field">
          <label htmlFor="prop-align">{tr('formBuilder.align')}</label>
          <SelectField id="prop-align" value={style.align ?? ''}
            onChange={(event) => patchStyle({
              align: (event.target.value || undefined) as ComponentStyle['align'],
            })}>
            <option value="">—</option>
            <option value="left">{tr('formBuilder.left')}</option>
            <option value="center">{tr('formBuilder.middle')}</option>
            <option value="right">{tr('formBuilder.right')}</option>
          </SelectField>
        </div>
        <div className="field">
          <label htmlFor="prop-border-width">{tr('formBuilder.borderPx')}</label>
          <TextField id="prop-border-width" type="number" min={0} max={8}
            value={style.borderWidth ?? ''}
            onChange={(event) => patchStyle({
              borderWidth: event.target.value
                ? Number(event.target.value) : undefined,
            })}  />
        </div>
        <div className="field">
          <label htmlFor="prop-border-radius">{tr('formBuilder.cornerRadius')}</label>
          <TextField id="prop-border-radius" type="number" min={0} max={32}
            value={style.borderRadius ?? ''}
            onChange={(event) => patchStyle({
              borderRadius: event.target.value
                ? Number(event.target.value) : undefined,
            })}  />
        </div>
      </div>
      <div className="field">
        <label htmlFor="prop-style-class">{tr('formBuilder.styleClass')}</label>
        <SelectField id="prop-style-class" value={style.styleClass ?? ''}
          onChange={(event) => patchStyle({
            styleClass: (event.target.value || undefined) as
              StyleClass | undefined,
          })}>
          <option value="">—</option>
          {STYLE_CLASSES.map((name) => (
            <option key={name} value={name}>{name}</option>
          ))}
        </SelectField>
      </div>
      {component.style && (
        <Btn variant="secondary" size="sm" className="builder-mini" onClick={() => onPatch({ style: undefined })}>
          {tr('formBuilder.clearStyle')}
        </Btn>
      )}
    </div>
  );
}

/** Thuộc tính riêng element P0 lát A (lookup/tagbox/treeSelect/masked/
 *  currency/dateRange); nguồn dữ liệu dùng tab Nguồn dữ liệu chung,
 *  permissionGroups dùng tab Nâng cao chung. */
function P0ElementPropertyEditor({ component, onPatch }: {
  component: FormComponent;
  onPatch: (patch: Partial<FormComponent>) => void;
}) {
  const numField = (
    id: string, label: string, value: number | undefined,
    apply: (next: number | undefined) => void,
  ) => (
    <div className="field">
      <label htmlFor={id}>{label}</label>
      <TextField id={id} type="number" min={0} value={value ?? ''}
        onChange={(event) => apply(event.target.value
          ? Number(event.target.value) : undefined)} />
    </div>
  );
  const checkField = (
    label: string, checked: boolean, apply: (next: boolean) => void,
  ) => (
    <CheckboxField className="builder-check builder-check-mb12"
      label={label} checked={checked}
      onChange={(event) => apply(event.target.checked)} />
  );
  switch (component.type) {
    case 'lookup':
      return (<>
        {numField('prop-lookup-min-chars',
          tr('formBuilder.elementLookupMinChars'),
          component.lookup?.minChars,
          (minChars) => onPatch({
            lookup: { ...component.lookup, minChars },
          }))}
      </>);
    case 'tagbox':
      return (<>
        {checkField(tr('formBuilder.elementAllowCustomTags'),
          component.tagbox?.allowCustom === true,
          (allowCustom) => onPatch({
            tagbox: { ...component.tagbox, allowCustom },
          }))}
        {numField('prop-tagbox-max', tr('formBuilder.elementMaxTags'),
          component.tagbox?.maxTags,
          (maxTags) => onPatch({ tagbox: { ...component.tagbox, maxTags } }))}
      </>);
    case 'treeSelect':
      return (<>
        {checkField(tr('formBuilder.elementTreeMultiple'),
          component.treeSelect?.multiple === true,
          (multiple) => onPatch({
            treeSelect: { ...component.treeSelect, multiple },
          }))}
        {checkField(tr('formBuilder.elementTreeCheckable'),
          component.treeSelect?.checkable === true,
          (checkable) => onPatch({
            treeSelect: { ...component.treeSelect, checkable },
          }))}
        {checkField(tr('formBuilder.elementTreeOnlyLeaf'),
          component.treeSelect?.onlyLeaf === true,
          (onlyLeaf) => onPatch({
            treeSelect: { ...component.treeSelect, onlyLeaf },
          }))}
        <div className="field">
          <label htmlFor="prop-tree-graph-key">
            {tr('dataGraph.graphKey')}</label>
          <TextField id="prop-tree-graph-key"
            value={component.treeSelect?.dataGraph?.graphKey ?? ''}
            placeholder="structure"
            onChange={(event) => onPatch({
              treeSelect: {
                ...component.treeSelect,
                dataGraph: {
                  rootNodeKey: component.treeSelect?.dataGraph
                    ?.rootNodeKey ?? '',
                  ...component.treeSelect?.dataGraph,
                  graphKey: event.target.value,
                },
              },
            })} />
        </div>
        <div className="field">
          <label htmlFor="prop-tree-graph-root">
            {tr('dataGraph.rootNode')}</label>
          <TextField id="prop-tree-graph-root"
            value={component.treeSelect?.dataGraph?.rootNodeKey ?? ''}
            placeholder="root"
            onChange={(event) => onPatch({
              treeSelect: {
                ...component.treeSelect,
                dataGraph: {
                  graphKey: component.treeSelect?.dataGraph
                    ?.graphKey ?? '',
                  ...component.treeSelect?.dataGraph,
                  rootNodeKey: event.target.value,
                },
              },
            })} />
        </div>
        <div className="grid-2">
          <div className="field">
            <label htmlFor="prop-tree-graph-relation">
              {tr('dataGraph.relationType')}</label>
            <TextField id="prop-tree-graph-relation"
              value={component.treeSelect?.dataGraph?.relationType
                ?? ''}
              placeholder="contains"
              onChange={(event) => onPatch({
                treeSelect: {
                  ...component.treeSelect,
                  dataGraph: {
                    graphKey: component.treeSelect?.dataGraph
                      ?.graphKey ?? '',
                    rootNodeKey: component.treeSelect?.dataGraph
                      ?.rootNodeKey ?? '',
                    ...component.treeSelect?.dataGraph,
                    relationType: event.target.value || undefined,
                  },
                },
              })} />
          </div>
          <div className="field">
            <label htmlFor="prop-tree-graph-asof">
              {tr('dataGraph.asOf')}</label>
            <TextField id="prop-tree-graph-asof" type="date"
              value={component.treeSelect?.dataGraph?.asOf ?? ''}
              onChange={(event) => onPatch({
                treeSelect: {
                  ...component.treeSelect,
                  dataGraph: {
                    graphKey: component.treeSelect?.dataGraph
                      ?.graphKey ?? '',
                    rootNodeKey: component.treeSelect?.dataGraph
                      ?.rootNodeKey ?? '',
                    ...component.treeSelect?.dataGraph,
                    asOfMode: event.target.value
                      ? 'fixed' : 'today',
                    asOf: event.target.value || undefined,
                  },
                },
              })} />
          </div>
        </div>
        <div className="field">
          <label htmlFor="prop-tree-parent">
            {tr('formBuilder.elementTreeParentField')}</label>
          <TextField id="prop-tree-parent"
            value={component.treeSelect?.parentField ?? ''}
            placeholder="parentId"
            onChange={(event) => onPatch({
              treeSelect: {
                ...component.treeSelect,
                parentField: event.target.value || undefined,
              },
            })} />
        </div>
      </>);
    case 'masked':
      return (<>
        <div className="field">
          <label htmlFor="prop-masked-mask">
            {tr('formBuilder.elementMask')}</label>
          <TextField id="prop-masked-mask"
            value={component.masked?.mask ?? ''}
            placeholder="0000 0000 0000"
            onChange={(event) => onPatch({
              masked: { ...component.masked, mask: event.target.value },
            })} />
        </div>
        {checkField(tr('formBuilder.elementMaskSensitive'),
          component.masked?.sensitive === true,
          (sensitive) => onPatch({
            masked: { mask: component.masked?.mask ?? '', ...component.masked, sensitive },
          }))}
      </>);
    case 'currency':
      return (<>
        <div className="grid-2">
          <div className="field">
            <label htmlFor="prop-currency-code">
              {tr('formBuilder.elementCurrencyCode')}</label>
            <TextField id="prop-currency-code"
              value={component.currency?.code ?? 'VND'}
              onChange={(event) => onPatch({
                currency: {
                  ...component.currency,
                  code: event.target.value.toUpperCase() || undefined,
                },
              })} />
          </div>
          {numField('prop-currency-decimals',
            tr('formBuilder.elementDecimals'),
            component.currency?.decimals,
            (decimals) => onPatch({
              currency: { ...component.currency, decimals },
            }))}
        </div>
        <div className="field">
          <label htmlFor="prop-currency-codes">
            {tr('formBuilder.elementCurrencyCodes')}</label>
          <TextField id="prop-currency-codes"
            value={(component.currency?.codes ?? []).join(', ')}
            placeholder="VND, USD"
            onChange={(event) => {
              const codes = event.target.value.split(',')
                .map((code) => code.trim().toUpperCase()).filter(Boolean);
              onPatch({
                currency: {
                  ...component.currency,
                  codes: codes.length ? codes : undefined,
                },
              });
            }} />
        </div>
        <div className="field">
          <label htmlFor="prop-currency-variable">
            {tr('formBuilder.elementCurrencyVariable')}</label>
          <TextField id="prop-currency-variable"
            value={component.currency?.currencyVariable ?? ''}
            onChange={(event) => onPatch({
              currency: {
                ...component.currency,
                currencyVariable: event.target.value || undefined,
              },
            })} />
        </div>
        {checkField(tr('formBuilder.elementAllowNegative'),
          component.currency?.allowNegative === true,
          (allowNegative) => onPatch({
            currency: { ...component.currency, allowNegative },
          }))}
      </>);
    case 'dateRange':
      return (<>
        {checkField(tr('formBuilder.elementDateRangeShowTime'),
          component.dateRange?.showTime === true,
          (showTime) => onPatch({
            dateRange: { ...component.dateRange, showTime },
          }))}
        {checkField(tr('formBuilder.elementDateRangeAllowEmptyEnd'),
          component.dateRange?.allowEmptyEnd === true,
          (allowEmptyEnd) => onPatch({
            dateRange: { ...component.dateRange, allowEmptyEnd },
          }))}
        {numField('prop-daterange-max-days',
          tr('formBuilder.elementDateRangeMaxDays'),
          component.dateRange?.maxDays,
          (maxDays) => onPatch({
            dateRange: { ...component.dateRange, maxDays },
          }))}
      </>);
    default:
      return null;
  }
}

/** Thuộc tính riêng element P1 cụm A workflow/data; danh sách mục
 *  (views/steps/fields/events/entries/items) sửa trong JSON biểu mẫu,
 *  permissionGroups dùng tab Nâng cao chung. */
function P1WorkflowPropertyEditor({ component, onPatch }: {
  component: FormComponent;
  onPatch: (patch: Partial<FormComponent>) => void;
}) {
  const numField = (
    id: string, label: string, value: number | undefined,
    apply: (next: number | undefined) => void,
  ) => (
    <div className="field">
      <label htmlFor={id}>{label}</label>
      <TextField id={id} type="number" min={0} value={value ?? ''}
        onChange={(event) => apply(event.target.value
          ? Number(event.target.value) : undefined)} />
    </div>
  );
  const checkField = (
    label: string, checked: boolean, apply: (next: boolean) => void,
  ) => (
    <CheckboxField className="builder-check builder-check-mb12"
      label={label} checked={checked}
      onChange={(event) => apply(event.target.checked)} />
  );
  const hint = <Hint text={tr('formBuilder.p1ListHint')} />;
  const staticHint = <Hint text={tr('formBuilder.p1StaticHint')} />;
  switch (component.type) {
    case 'savedView':
      return (<>
        {checkField(tr('formBuilder.p1AllowSaveView'),
          component.savedView?.allowSave === true,
          (allowSave) => onPatch({
            savedView: { ...component.savedView, allowSave },
          }))}
        {numField('prop-saved-view-max-filters',
          tr('formBuilder.p1MaxFilters'),
          component.savedView?.maxFilters,
          (maxFilters) => onPatch({
            savedView: { ...component.savedView, maxFilters },
          }))}
        {hint}
      </>);
    case 'activityTimeline':
      return (<>
        {checkField(tr('formBuilder.p1ShowActor'),
          component.activityTimeline?.showActor !== false,
          (showActor) => onPatch({
            activityTimeline: { ...component.activityTimeline, showActor },
          }))}
        {numField('prop-activity-max-items',
          tr('formBuilder.p1MaxItems'),
          component.activityTimeline?.maxItems,
          (maxItems) => onPatch({
            activityTimeline: { ...component.activityTimeline, maxItems },
          }))}
        {staticHint}
        {hint}
      </>);
    case 'approvalChecklist':
      return (<>
        <Hint text={tr('formBuilder.p1ApprovalAuthorityHint')} />
        {checkField(tr('formBuilder.p1RequireNote'),
          component.approvalChecklist?.requireNote === true,
          (requireNote) => onPatch({
            approvalChecklist: {
              ...component.approvalChecklist, requireNote,
            },
          }))}
        {hint}
      </>);
    case 'importWizard':
      return (<>
        <Hint text={tr('formBuilder.p1ImportAuthorityHint')} />
        {numField('prop-import-max-rows', tr('formBuilder.p1MaxRows'),
          component.importWizard?.maxRows,
          (maxRows) => onPatch({
            importWizard: { ...component.importWizard, maxRows },
          }))}
        {checkField(tr('formBuilder.p1AllowImportErrors'),
          component.importWizard?.allowErrors === true,
          (allowErrors) => onPatch({
            importWizard: { ...component.importWizard, allowErrors },
          }))}
        {checkField(tr('formBuilder.p1ShowJobCenter'),
          component.importWizard?.showJobCenter === true,
          (showJobCenter) => onPatch({
            importWizard: { ...component.importWizard, showJobCenter },
          }))}
        {hint}
      </>);
    case 'ledgerHistory':
      return (<>
        <div className="field">
          <label htmlFor="prop-ledger-book">{tr('ledger.book')}</label>
          <TextField id="prop-ledger-book"
            value={component.ledgerHistory?.bookKey ?? 'main'}
            onChange={(event) => onPatch({
              ledgerHistory: {
                ...component.ledgerHistory,
                bookKey: event.target.value,
              },
            })} />
        </div>
        <div className="field">
          <label htmlFor="prop-ledger-account">{tr('ledger.account')}</label>
          <TextField id="prop-ledger-account"
            value={component.ledgerHistory?.accountKey ?? ''}
            onChange={(event) => onPatch({
              ledgerHistory: {
                bookKey: component.ledgerHistory?.bookKey ?? 'main',
                ...component.ledgerHistory,
                accountKey: event.target.value || undefined,
              },
            })} />
        </div>
        <div className="field">
          <label htmlFor="prop-ledger-template">{tr('ledger.template')}</label>
          <TextField id="prop-ledger-template"
            value={component.ledgerHistory?.templateKey ?? ''}
            onChange={(event) => onPatch({
              ledgerHistory: {
                bookKey: component.ledgerHistory?.bookKey ?? 'main',
                ...component.ledgerHistory,
                templateKey: event.target.value || undefined,
              },
            })} />
        </div>
        {hint}
      </>);
    case 'auditDiff':
      return (<>
        <div className="field">
          <label htmlFor="prop-audit-mode">
            {tr('formBuilder.p1AuditMode')}</label>
          <SelectField id="prop-audit-mode"
            value={component.auditDiff?.mode ?? 'audit-diff'}
            onChange={(event) => onPatch({
              auditDiff: {
                ...component.auditDiff,
                mode: event.target.value as NonNullable<
                  FormComponent['auditDiff']>['mode'],
              },
            })}>
            <option value="audit-diff">
              {tr('form.p1AuditModeAuditDiff')}</option>
            <option value="version-compare">
              {tr('form.p1AuditModeVersionCompare')}</option>
            <option value="permission-preview">
              {tr('form.p1AuditModePermissionPreview')}</option>
            <option value="data-quality">
              {tr('form.p1AuditModeDataQuality')}</option>
            <option value="duplicate">
              {tr('form.p1AuditModeDuplicate')}</option>
          </SelectField>
        </div>
        {staticHint}
        {hint}
      </>);
    case 'notificationCenter':
      return (<>
        {checkField(tr('formBuilder.p1AllowMarkAll'),
          component.notificationCenter?.allowMarkAll === true,
          (allowMarkAll) => onPatch({
            notificationCenter: {
              ...component.notificationCenter, allowMarkAll,
            },
          }))}
        {numField('prop-notification-max-items',
          tr('formBuilder.p1MaxItems'),
          component.notificationCenter?.maxItems,
          (maxItems) => onPatch({
            notificationCenter: {
              ...component.notificationCenter, maxItems,
            },
          }))}
        {staticHint}
        {hint}
      </>);
    default:
      return null;
  }
}

/** Thuộc tính element P1 cụm B layout/input (cardList/smartInput/
 *  barcode/mapPicker/unitDuration/codeEditor); nguồn dữ liệu thẻ dùng
 *  tab Nguồn dữ liệu chung, permissionGroups dùng tab Nâng cao chung. */
function P1bPropertyEditor({ component, onPatch }: {
  component: FormComponent;
  onPatch: (patch: Partial<FormComponent>) => void;
}) {
  const numField = (
    id: string, label: string, value: number | undefined,
    apply: (next: number | undefined) => void, step?: number,
  ) => (
    <div className="field">
      <label htmlFor={id}>{label}</label>
      <TextField id={id} type="number" step={step} value={value ?? ''}
        onChange={(event) => apply(event.target.value
          ? Number(event.target.value) : undefined)} />
    </div>
  );
  const checkField = (
    label: string, checked: boolean, apply: (next: boolean) => void,
  ) => (
    <CheckboxField className="builder-check builder-check-mb12"
      label={label} checked={checked}
      onChange={(event) => apply(event.target.checked)} />
  );
  const selectField = (
    id: string, label: string, value: string,
    options: [string, string][], apply: (next: string) => void,
  ) => (
    <div className="field">
      <label htmlFor={id}>{label}</label>
      <SelectField id={id} value={value}
        onChange={(event) => apply(event.target.value)}>
        {options.map(([optionValue, optionLabel]) => (
          <option key={optionValue} value={optionValue}>
            {optionLabel}
          </option>
        ))}
      </SelectField>
    </div>
  );
  const linesField = (
    id: string, label: string, value: string,
    apply: (next: string) => void,
  ) => (
    <div className="field">
      <label htmlFor={id}>{label}</label>
      <TextAreaField id={id} rows={4} value={value}
        onChange={(event) => apply(event.target.value)} />
    </div>
  );
  const parsePairs = (text: string) => text.split('\n')
    .map((line) => line.split('|').map((part) => part.trim()))
    .filter((parts) => parts[0])
    .map(([value, label]) => ({
      value, label: withSingleText(label || value),
    }));
  switch (component.type) {
    case 'cardList': {
      const config = component.cardList;
      const itemsText = (config?.items ?? []).map((item) => [
        item.id, singleTextValue(item.title),
        singleTextValue(item.subtitle), singleTextValue(item.badge),
        item.progress ?? '',
      ].join(' | ')).join('\n');
      return (<>
        <Hint text={tr('formBuilder.p1bCardHint')} />
        <div className="grid-2">
          {selectField('prop-card-layout', tr('formBuilder.p1bLayout'),
            config?.layout ?? 'card',
            [['card', tr('formBuilder.p1bLayoutCard')],
              ['gallery', tr('formBuilder.p1bLayoutGallery')],
              ['section', tr('formBuilder.p1bLayoutSection')]],
            (layout) => onPatch({
              cardList: { ...config, layout: layout as never },
            }))}
          {selectField('prop-card-columns', tr('formBuilder.p1bColumns'),
            String(config?.columns ?? 3),
            [['1', '1'], ['2', '2'], ['3', '3'], ['4', '4']],
            (columns) => onPatch({
              cardList: { ...config, columns: Number(columns) as never },
            }))}
        </div>
        {checkField(tr('formBuilder.p1bSelectable'),
          config?.selectable !== false,
          (selectable) => onPatch({
            cardList: { ...config, selectable },
            ignored: selectable ? undefined : true,
          }))}
        {linesField('prop-card-items', tr('formBuilder.p1bCardItems'),
          itemsText, (text) => {
            const previous = new Map((config?.items ?? [])
              .map((item) => [item.id, item]));
            const items = text.split('\n')
              .map((line) => line.split('|')
                .map((part) => part.trim()))
              .filter((parts) => parts[0])
              .map(([id, title, subtitle, badge, progress]) => ({
                ...previous.get(id),
                id,
                title: withSingleText(title || id),
                subtitle: subtitle
                  ? withSingleText(subtitle) : undefined,
                badge: badge ? withSingleText(badge) : undefined,
                progress: progress && Number.isFinite(Number(progress))
                  ? Math.max(0, Math.min(100, Number(progress)))
                  : undefined,
              }));
            onPatch({ cardList: { ...config, items } });
          })}
      </>);
    }
    case 'smartInput': {
      const config = component.smartInput;
      const kind = config?.kind ?? 'phone';
      return (<>
        {selectField('prop-smart-kind', tr('formBuilder.p1bSmartKind'),
          kind,
          [['phone', tr('formBuilder.p1bKindPhone')],
            ['email', tr('formBuilder.p1bKindEmail')],
            ['address', tr('formBuilder.p1bKindAddress')],
            ['otp', tr('formBuilder.p1bKindOtp')],
            ['segmented', tr('formBuilder.p1bKindSegmented')],
            ['color', tr('formBuilder.p1bKindColor')]],
          (next) => onPatch({
            smartInput: { ...config, kind: next as never },
          }))}
        {kind === 'otp' && numField('prop-smart-otp',
          tr('formBuilder.p1bOtpLength'), config?.otpLength,
          (otpLength) => onPatch({
            smartInput: { kind, ...config, otpLength },
          }))}
        {kind === 'segmented' && linesField('prop-smart-options',
          tr('formBuilder.p1bSegmentedOptions'),
          (config?.options ?? []).map((option) => [
            option.value, singleTextValue(option.label),
          ].join(' | ')).join('\n'),
          (text) => onPatch({
            smartInput: { kind, ...config, options: parsePairs(text) },
          }))}
        {kind === 'color' && (
          <div className="field">
            <label htmlFor="prop-smart-swatches">
              {tr('formBuilder.p1bSwatches')}</label>
            <TextField id="prop-smart-swatches"
              value={(config?.swatches ?? []).join(', ')}
              placeholder="#0e7490, #d97706"
              onChange={(event) => onPatch({
                smartInput: {
                  kind, ...config,
                  swatches: event.target.value.split(',')
                    .map((item) => item.trim()).filter(Boolean),
                },
              })} />
          </div>
        )}
      </>);
    }
    case 'barcode': {
      const config = component.barcode;
      return (<>
        {selectField('prop-barcode-format',
          tr('formBuilder.p1bBarcodeFormat'), config?.format ?? 'qr',
          [['qr', 'QR'],
            ['barcode', tr('formBuilder.p1bBarcodeBars')]],
          (format) => onPatch({
            barcode: { ...config, format: format as never },
          }))}
        <div className="field">
          <label htmlFor="prop-barcode-display">
            {tr('formBuilder.p1bBarcodeDisplay')}</label>
          <TextField id="prop-barcode-display"
            value={config?.displayValue ?? ''}
            onChange={(event) => onPatch({
              barcode: {
                ...config,
                displayValue: event.target.value || undefined,
              },
            })} />
        </div>
        {checkField(tr('formBuilder.p1bBarcodeScan'),
          config?.showScanInput !== false,
          (showScanInput) => onPatch({
            barcode: { ...config, showScanInput },
          }))}
        <div className="field">
          <label htmlFor="prop-barcode-pattern">
            {tr('formBuilder.p1bBarcodePattern')}</label>
          <TextField id="prop-barcode-pattern"
            value={config?.pattern ?? ''} placeholder="[A-Z0-9-]{6,}"
            onChange={(event) => onPatch({
              barcode: {
                ...config, pattern: event.target.value || undefined,
              },
            })} />
        </div>
      </>);
    }
    case 'mapPicker': {
      const config = component.mapPicker;
      return (<>
        <div className="grid-2">
          {numField('prop-map-lat', tr('formBuilder.p1bMapCenterLat'),
            config?.centerLat,
            (centerLat) => onPatch({
              mapPicker: { ...config, centerLat },
            }), 0.0001)}
          {numField('prop-map-lng', tr('formBuilder.p1bMapCenterLng'),
            config?.centerLng,
            (centerLng) => onPatch({
              mapPicker: { ...config, centerLng },
            }), 0.0001)}
        </div>
        {numField('prop-map-span', tr('formBuilder.p1bMapSpan'),
          config?.spanDegrees,
          (spanDegrees) => onPatch({
            mapPicker: { ...config, spanDegrees },
          }), 0.01)}
        {checkField(tr('formBuilder.p1bMapRequireAddress'),
          config?.requireAddress === true,
          (requireAddress) => onPatch({
            mapPicker: { ...config, requireAddress },
          }))}
      </>);
    }
    case 'unitDuration': {
      const config = component.unitDuration;
      const mode = config?.mode ?? 'unit';
      return (<>
        {selectField('prop-unit-mode', tr('formBuilder.p1bUnitMode'),
          mode,
          [['unit', tr('formBuilder.p1bModeUnit')],
            ['duration', tr('formBuilder.p1bModeDuration')],
            ['recurring', tr('formBuilder.p1bModeRecurring')]],
          (next) => onPatch({
            unitDuration: { ...config, mode: next as never },
          }))}
        {mode === 'unit' && linesField('prop-unit-units',
          tr('formBuilder.p1bUnits'),
          (config?.units ?? []).map((unit) => [
            unit.value, singleTextValue(unit.label),
          ].join(' | ')).join('\n'),
          (text) => onPatch({
            unitDuration: { mode, ...config, units: parsePairs(text) },
          }))}
        {mode !== 'recurring' && (
          <div className="grid-2">
            {numField('prop-unit-min', tr('formBuilder.p1bMin'),
              config?.min,
              (min) => onPatch({
                unitDuration: { mode, ...config, min },
              }))}
            {numField('prop-unit-max', tr('formBuilder.p1bMax'),
              config?.max,
              (max) => onPatch({
                unitDuration: { mode, ...config, max },
              }))}
          </div>
        )}
      </>);
    }
    case 'codeEditor': {
      const config = component.codeEditor;
      const kind = config?.kind ?? 'formula';
      return (<>
        <div className="grid-2">
          {selectField('prop-code-kind', tr('formBuilder.p1bCodeKind'),
            kind,
            [['formula', tr('formBuilder.p1bCodeFormula')],
              ['json', tr('formBuilder.p1bCodeJson')],
              ['markdown', tr('formBuilder.p1bCodeMarkdown')]],
            (next) => onPatch({
              codeEditor: { ...config, kind: next as never },
            }))}
          {numField('prop-code-rows', tr('formBuilder.p1bCodeRows'),
            config?.rows,
            (rows) => onPatch({
              codeEditor: { kind, ...config, rows },
            }))}
        </div>
        {kind === 'formula' && (
          <div className="field">
            <label htmlFor="prop-code-refs">
              {tr('formBuilder.p1bCodeRefs')}</label>
            <TextField id="prop-code-refs"
              value={(config?.refs ?? []).join(', ')}
              placeholder="amount, qty"
              onChange={(event) => onPatch({
                codeEditor: {
                  kind, ...config,
                  refs: event.target.value.split(',')
                    .map((item) => item.trim()).filter(Boolean),
                },
              })} />
          </div>
        )}
        {kind === 'markdown' && checkField(
          tr('formBuilder.p1bCodePreview'),
          config?.showPreview !== false,
          (showPreview) => onPatch({
            codeEditor: { kind, ...config, showPreview },
          }))}
      </>);
    }
    default:
      return null;
  }
}

/** Thuộc tính riêng element P1 cụm C (miniChart/orgChart/chatThread/
 *  a11yToolbar) + permissionGroups (ẩn runtime, backend fail-closed). */
function P1CPropertyEditor({ component, onPatch }: {
  component: FormComponent;
  onPatch: (patch: Partial<FormComponent>) => void;
}) {
  if (!['miniChart', 'orgChart', 'chatThread', 'a11yToolbar']
    .includes(component.type)) {
    return null;
  }
  const numField = (
    id: string, label: string, value: number | undefined,
    apply: (next: number | undefined) => void,
  ) => (
    <div className="field">
      <label htmlFor={id}>{label}</label>
      <TextField id={id} type="number" value={value ?? ''}
        onChange={(event) => apply(event.target.value
          ? Number(event.target.value) : undefined)} />
    </div>
  );
  const checkField = (
    label: string, checked: boolean, apply: (next: boolean) => void,
  ) => (
    <CheckboxField className="builder-check builder-check-mb12"
      label={label} checked={checked}
      onChange={(event) => apply(event.target.checked)} />
  );
  const presenceSelect = (
    value: string | undefined, apply: (next: PresenceState) => void,
  ) => (
    <SelectField aria-label={tr('formBuilder.presence')}
      value={value ?? 'offline'}
      onChange={(event) => apply(event.target.value as PresenceState)}>
      {PRESENCE_STATES.map((state) => (
        <option key={state} value={state}>{state}</option>
      ))}
    </SelectField>
  );
  const permissionField = (
    <div className="field">
      <label htmlFor="prop-p1c-permission">
        {tr('formBuilder.elementPermissionGroups')}</label>
      <TextField id="prop-p1c-permission"
        value={(component.permissionGroups ?? []).join(', ')}
        onChange={(event) => {
          const groups = event.target.value.split(',')
            .map((group) => group.trim()).filter(Boolean);
          onPatch({
            permissionGroups: groups.length ? groups : undefined,
          });
        }} />
    </div>
  );
  if (component.type === 'miniChart') {
    const config = component.miniChart ?? {};
    const points = config.points ?? [];
    const patch = (next: Partial<NonNullable<
      FormComponent['miniChart']>>) => onPatch({
      miniChart: { ...config, ...next },
    });
    return (<>
      <Hint text={tr('formBuilder.miniChartHint')} />
      <Hint text={tr('formBuilder.p1StaticHint')} />
      <div className="grid-2">
        <div className="field">
          <label htmlFor="prop-minichart-kind">
            {tr('formBuilder.miniChartKind')}</label>
          <SelectField id="prop-minichart-kind"
            value={config.kind ?? 'gauge'}
            onChange={(event) => patch({
              kind: event.target.value as MiniChartKind,
            })}>
            <option value="gauge">{tr('formBuilder.miniChartGauge')}</option>
            <option value="sparkline">
              {tr('formBuilder.miniChartSparkline')}</option>
            <option value="heatmap">
              {tr('formBuilder.miniChartHeatmap')}</option>
            <option value="funnel">{tr('formBuilder.miniChartFunnel')}</option>
          </SelectField>
        </div>
        <div className="field">
          <label htmlFor="prop-minichart-unit">
            {tr('formBuilder.miniChartUnit')}</label>
          <TextField id="prop-minichart-unit" value={config.unit ?? ''}
            onChange={(event) => patch({
              unit: event.target.value || undefined,
            })} />
        </div>
        {numField('prop-minichart-min', 'min', config.min,
          (min) => patch({ min }))}
        {numField('prop-minichart-max', 'max', config.max,
          (max) => patch({ max }))}
      </div>
      {checkField(tr('formBuilder.miniChartShowValues'),
        config.showValues !== false,
        (showValues) => patch({ showValues }))}
      <div className="field">
        <label>{tr('formBuilder.miniChartPoints')}</label>
        {points.map((point, index) => (
          <div key={index} className="builder-option"
            style={{ marginTop: 6 }}>
            <TextField aria-label={tr('formBuilder.name')}
              value={localizedValue(point.label, 'vi')}
              onChange={(event) => patch({
                points: points.map((item, i) => i === index
                  ? {
                    ...item,
                    label: withLocalizedValue(
                      item.label, 'vi', event.target.value),
                  } : item),
              })} />
            <TextField aria-label={tr('formBuilder.value')} type="number"
              value={point.value}
              onChange={(event) => patch({
                points: points.map((item, i) => i === index
                  ? { ...item, value: Number(event.target.value) || 0 }
                  : item),
              })} />
            <DsIconBtn label={tr('form.removeRow')} danger
              onClick={() => patch({
                points: points.filter((_, i) => i !== index),
              })} icon={<DeleteOutlined />} dataIcon="trash" />
          </div>
        ))}
        <DsIconBtn label={tr('formBuilder.addPoint')}
          onClick={() => patch({
            points: [...points, {
              label: { vi: 'Mục mới', en: 'New point' }, value: 0,
            }],
          })} icon={<PlusOutlined />} dataIcon="plus" />
      </div>
      {permissionField}
    </>);
  }
  if (component.type === 'orgChart') {
    const config = component.orgChart ?? {};
    const nodes = config.nodes ?? [];
    const patch = (next: Partial<NonNullable<
      FormComponent['orgChart']>>) => onPatch({
      orgChart: { ...config, ...next },
    });
    const patchNode = (index: number, next: Partial<OrgChartNode>) =>
      patch({
        nodes: nodes.map((node, i) => (i === index
          ? { ...node, ...next } : node)),
      });
    return (<>
      <Hint text={tr('formBuilder.orgChartHint')} />
      <Hint text={tr('formBuilder.p1StaticHint')} />
      <div className="field">
        <label htmlFor="prop-orgchart-orientation">
          {tr('formBuilder.orgChartOrientation')}</label>
        <SelectField id="prop-orgchart-orientation"
          value={config.orientation ?? 'vertical'}
          onChange={(event) => patch({
            orientation: event.target.value as 'vertical' | 'horizontal',
          })}>
          <option value="vertical">{tr('formBuilder.vertical')}</option>
          <option value="horizontal">{tr('formBuilder.horizontal')}</option>
        </SelectField>
      </div>
      {checkField(tr('formBuilder.orgChartShowPresence'),
        config.showPresence !== false,
        (showPresence) => patch({ showPresence }))}
      <div className="field">
        <label>{tr('formBuilder.orgChartNodes')}</label>
        {nodes.map((node, index) => (
          <div key={index} className="builder-option"
            style={{ marginTop: 6 }}>
            <TextField aria-label={tr('formBuilder.name')}
              value={localizedValue(node.name, 'vi')}
              onChange={(event) => patchNode(index, {
                name: withLocalizedValue(node.name, 'vi', event.target.value),
              })} />
            <TextField aria-label={tr('formBuilder.orgChartTitle')}
              placeholder={tr('formBuilder.orgChartTitle')}
              value={localizedValue(node.title, 'vi')}
              onChange={(event) => patchNode(index, {
                title: withLocalizedValue(
                  node.title, 'vi', event.target.value),
              })} />
            <SelectField aria-label={tr('formBuilder.orgChartParent')}
              value={node.parentId ?? ''}
              onChange={(event) => patchNode(index, {
                parentId: event.target.value || undefined,
              })}>
              <option value="">{tr('formBuilder.orgChartRoot')}</option>
              {nodes.filter((item) => item.id !== node.id)
                .map((item) => (
                  <option key={item.id} value={item.id}>
                    {localizedValue(item.name, 'vi') || item.id}
                  </option>
                ))}
            </SelectField>
            {presenceSelect(node.presence,
              (presence) => patchNode(index, { presence }))}
            <DsIconBtn label={tr('form.removeRow')} danger
              onClick={() => patch({
                nodes: nodes.filter((_, i) => i !== index),
              })} icon={<DeleteOutlined />} dataIcon="trash" />
          </div>
        ))}
        <DsIconBtn label={tr('formBuilder.addPerson')}
          onClick={() => patch({
            nodes: [...nodes, {
              id: `person${nodes.length + 1}-${Date.now() % 100000}`,
              name: { vi: 'Người mới', en: 'New person' },
              parentId: nodes[0]?.id, presence: 'offline',
            }],
          })} icon={<PlusOutlined />} dataIcon="plus" />
      </div>
      {permissionField}
    </>);
  }
  if (component.type === 'chatThread') {
    const config = component.chatThread ?? {};
    const participants = config.participants ?? [];
    const patch = (next: Partial<NonNullable<
      FormComponent['chatThread']>>) => onPatch({
      chatThread: { ...config, ...next },
    });
    return (<>
      <Hint text={tr('formBuilder.chatHint')} />
      <Hint text={tr('formBuilder.p1ChatAuthorityHint')} />
      {checkField(tr('formBuilder.chatAllowMention'),
        config.allowMention !== false,
        (allowMention) => patch({ allowMention }))}
      <div className="grid-2">
        {numField('prop-chat-max-messages',
          tr('formBuilder.chatMaxMessages'), config.maxMessages,
          (maxMessages) => patch({ maxMessages }))}
        {numField('prop-chat-max-length',
          tr('formBuilder.chatMaxLength'), config.maxLength,
          (maxLength) => patch({ maxLength }))}
      </div>
      <div className="field">
        <label>{tr('formBuilder.chatParticipants')}</label>
        {participants.map((participant, index) => (
          <div key={index} className="builder-option"
            style={{ marginTop: 6 }}>
            <TextField aria-label={tr('formBuilder.chatParticipantId')}
              placeholder={tr('formBuilder.chatParticipantId')}
              value={participant.id}
              onChange={(event) => patch({
                participants: participants.map((item, i) => i === index
                  ? { ...item, id: event.target.value } : item),
              })} />
            <TextField aria-label={tr('formBuilder.name')}
              value={localizedValue(participant.name, 'vi')}
              onChange={(event) => patch({
                participants: participants.map((item, i) => i === index
                  ? {
                    ...item,
                    name: withLocalizedValue(
                      item.name, 'vi', event.target.value),
                  } : item),
              })} />
            {presenceSelect(participant.presence, (presence) => patch({
              participants: participants.map((item, i) => i === index
                ? { ...item, presence } : item),
            }))}
            <DsIconBtn label={tr('form.removeRow')} danger
              onClick={() => patch({
                participants: participants.filter((_, i) => i !== index),
              })} icon={<DeleteOutlined />} dataIcon="trash" />
          </div>
        ))}
        <DsIconBtn label={tr('formBuilder.addPerson')}
          onClick={() => patch({
            participants: [...participants, {
              id: `user${participants.length + 1}`,
              name: { vi: 'Người mới', en: 'New person' },
              presence: 'offline',
            }],
          })} icon={<PlusOutlined />} dataIcon="plus" />
      </div>
      {permissionField}
    </>);
  }
  const config = component.a11yToolbar ?? {};
  const patch = (next: Partial<NonNullable<
    FormComponent['a11yToolbar']>>) => onPatch({
    a11yToolbar: { ...config, ...next },
  });
  return (<>
    <Hint text={tr('formBuilder.a11yHint')} />
    {checkField(tr('formBuilder.a11yFontScale'),
      config.fontScale !== false, (fontScale) => patch({ fontScale }))}
    {checkField(tr('form.a11yContrast'),
      config.contrast !== false, (contrast) => patch({ contrast }))}
    {checkField(tr('form.a11yReducedMotion'),
      config.reducedMotion !== false,
      (reducedMotion) => patch({ reducedMotion }))}
    {checkField(tr('form.a11yFocus'),
      config.focusHighlight !== false,
      (focusHighlight) => patch({ focusHighlight }))}
    {checkField(tr('form.a11yShortcuts'),
      config.shortcutHelp !== false,
      (shortcutHelp) => patch({ shortcutHelp }))}
    {checkField(tr('formBuilder.a11yPersist'),
      config.persist !== false, (persist) => patch({ persist }))}
    {permissionField}
  </>);
}

/** Thuộc tính P1 bổ sung hợp nhất: chế độ + mục JSON có kiểm tra
 *  hình dạng tối thiểu; backend validator là cổng cuối fail-closed. */
function P1SupplementPropertyEditor({ component, onPatch }: {
  component: FormComponent;
  onPatch: (patch: Partial<FormComponent>) => void;
}) {
  if (!['navigationBar', 'recordSummary', 'mediaViewer',
    'operationsPanel', 'commandBar', 'sidePanel']
    .includes(component.type)) return null;
  const field = component.type as 'navigationBar' | 'recordSummary'
    | 'mediaViewer' | 'operationsPanel' | 'commandBar' | 'sidePanel';
  const config = (component[field] ?? {}) as Record<string, unknown>;
  const modeOptions: Record<string, [string, string][]> = {
    navigationBar: [['breadcrumb', 'Breadcrumb'], ['menu', 'Menu'],
      ['filters', 'Filter chips'], ['tabs', 'Tabs'], ['rail', 'Rail']],
    commandBar: [['toolbar', 'Toolbar'], ['menu', 'Menubar'],
      ['floating', 'Floating']],
    sidePanel: [['left', 'Left'], ['right', 'Right']],
    mediaViewer: [['gallery', 'Gallery'], ['single', 'Single'],
      ['spreadsheet', 'Spreadsheet']],
    operationsPanel: [['approval', 'Approval'], ['bulk', 'Bulk'],
      ['jobs', 'Jobs'], ['versions', 'Versions'],
      ['duplicates', 'Duplicates']],
  };
  const modeKey = field === 'mediaViewer' ? 'layout'
    : field === 'commandBar' ? 'variant'
      : field === 'sidePanel' ? 'side' : 'mode';
  const itemsKey = field === 'recordSummary' ? 'fields' : 'items';
  const patchConfig = (patch: Record<string, unknown>) => {
    const next: Partial<FormComponent> =
      { [field]: { ...config, ...patch } };
    onPatch(next);
  };
  const textProp = (id: string, label: string, key: string) => (
    <div className="field">
      <label htmlFor={id}>{label}</label>
      <TextField id={id} value={String(config[key] ?? '')}
        onChange={(event) => patchConfig({
          [key]: event.target.value || undefined,
        })} />
    </div>
  );
  const checkProp = (label: string, key: string) => (
    <CheckboxField className="builder-check builder-check-mb12"
      label={label} checked={config[key] === true}
      onChange={(event) => patchConfig({
        [key]: event.target.checked,
      })} />
  );
  const numProp = (id: string, label: string, key: string) => (
    <div className="field">
      <label htmlFor={id}>{label}</label>
      <TextField id={id} type="number" min={0}
        value={typeof config[key] === 'number' ? config[key] : ''}
        onChange={(event) => patchConfig({
          [key]: event.target.value
            ? Number(event.target.value) : undefined,
        })} />
    </div>
  );
  return (<>
    <Hint text={tr('formBuilder.p1sHint')} />
    {modeOptions[field] ? (
      <div className="field">
        <label htmlFor="prop-p1s-mode">{tr('formBuilder.p1sMode')}</label>
        <SelectField id="prop-p1s-mode"
          value={String(config[modeKey] ?? modeOptions[field][0][0])}
          onChange={(event) => {
            const patch: Partial<FormComponent> = {
              [field]: { ...config, [modeKey]: event.target.value },
            };
            onPatch(patch);
          }}>
          {modeOptions[field].map(([value, label]) => (
            <option key={value} value={value}>{label}</option>
          ))}
        </SelectField>
      </div>
    ) : null}
    {field === 'recordSummary' ? (<>
      {textProp('prop-p1s-source', tr('formBuilder.p1sSourceType'),
        'sourceTypeKey')}
      {textProp('prop-p1s-source-id', tr('formBuilder.p1sSourceIdVar'),
        'sourceIdVariable')}
      {textProp('prop-p1s-title-field', tr('formBuilder.p1sTitleField'),
        'titleField')}
      {textProp('prop-p1s-status-field', tr('formBuilder.p1sStatusField'),
        'statusField')}
    </>) : null}
    {field === 'navigationBar' ? (<>
      <div className="field">
        <label htmlFor="prop-p1s-orientation">
          {tr('formBuilder.p1sOrientation')}</label>
        <SelectField id="prop-p1s-orientation"
          value={String(config.orientation ?? 'horizontal')}
          onChange={(event) => patchConfig({
            orientation: event.target.value,
          })}>
          <option value="horizontal">{tr('formBuilder.p1sHorizontal')}</option>
          <option value="vertical">{tr('formBuilder.p1sVertical')}</option>
        </SelectField>
      </div>
      {textProp('prop-p1s-active', tr('formBuilder.p1sActiveId'), 'activeId')}
      {checkProp(tr('formBuilder.p1sCollapsible'), 'collapsible')}
      {checkProp(tr('formBuilder.p1sMultiSelect'), 'multiSelect')}
      {checkProp(tr('formBuilder.p1sClearable'), 'clearable')}
      {numProp('prop-p1s-max-visible', tr('formBuilder.p1sMaxVisible'),
        'maxVisible')}
      {((config.items as { id: string; badge?: string;
        badgeTone?: string; label?: unknown }[] | undefined) ?? [])
        .filter((item) => item.badge).map((item) => (
        <div className="field" key={item.id}>
          <label htmlFor={`prop-p1s-badge-tone-${item.id}`}>
            {tr('formBuilder.p1sBadgeTone')} · {item.id}</label>
          <SelectField id={`prop-p1s-badge-tone-${item.id}`}
            value={item.badgeTone ?? 'neutral'}
            onChange={(event) => patchConfig({
              items: ((config.items as Record<string, unknown>[]) ?? [])
                .map((entry) => entry.id === item.id
                  ? { ...entry, badgeTone: event.target.value } : entry),
            })}>
            <option value="neutral">{tr('formBuilder.p1sToneNeutral')}</option>
            <option value="primary">{tr('formBuilder.p1sTonePrimary')}</option>
            <option value="success">{tr('formBuilder.p1sToneSuccess')}</option>
            <option value="warning">{tr('formBuilder.p1sToneWarning')}</option>
            <option value="danger">{tr('formBuilder.p1sToneDanger')}</option>
          </SelectField>
        </div>
      ))}
    </>) : null}
    {field === 'commandBar' ? (<>
      <div className="field">
        <label htmlFor="prop-p1s-position">
          {tr('formBuilder.p1sPosition')}</label>
        <SelectField id="prop-p1s-position"
          value={String(config.position ?? 'sticky-top')}
          onChange={(event) => patchConfig({
            position: event.target.value,
          })}>
          <option value="sticky-top">Sticky top</option>
          <option value="top">Top</option>
          <option value="inline">Inline</option>
          <option value="sticky-bottom">Sticky bottom</option>
        </SelectField>
      </div>
      {textProp('prop-p1s-search-var',
        tr('formBuilder.p1sSearchVariable'), 'searchVariable')}
      {numProp('prop-p1s-max-visible', tr('formBuilder.p1sMaxVisible'),
        'maxVisible')}
    </>) : null}
    {field === 'sidePanel' ? (<>
      {numProp('prop-p1s-width', tr('formBuilder.p1sWidth'), 'width')}
      {checkProp(tr('formBuilder.p1sCollapsible'), 'collapsible')}
      {checkProp(tr('formBuilder.p1sDefaultOpen'), 'defaultOpen')}
      {checkProp(tr('formBuilder.p1sSticky'), 'sticky')}
    </>) : null}
    {field === 'mediaViewer' ? (<>
      {checkProp(tr('formBuilder.p1sAllowAnnotate'), 'allowAnnotate')}
      {numProp('prop-p1s-max-notes', tr('formBuilder.p1sMaxAnnotations'),
        'maxAnnotations')}
    </>) : null}
    {field === 'operationsPanel' ? (<>
      {config.mode === 'approval' ? (<>
        {textProp('prop-approval-binding',
          tr('formBuilder.approvalBindingKey'), 'approvalBindingKey')}
        {textProp('prop-approval-record-var',
          tr('formBuilder.approvalRecordIdVariable'),
          'recordIdVariable')}
      </>) : null}
      {checkProp(tr('formBuilder.p1sSelectable'), 'selectable')}
      {numProp('prop-p1s-max-visible', tr('formBuilder.p1sMaxVisible'),
        'maxVisible')}
    </>) : null}
    {field !== 'sidePanel' ? (<div className="field">
      <label htmlFor="prop-p1s-items">{tr('formBuilder.p1sItems')}</label>
      <TextAreaField id="prop-p1s-items" rows={6}
        value={JSON.stringify(config[itemsKey] ?? [], null, 1)}
        onChange={(event) => {
          try {
            const parsed = JSON.parse(event.target.value) as unknown;
            if (Array.isArray(parsed)) {
              const patch: Partial<FormComponent> =
                { [field]: { ...config, [itemsKey]: parsed } };
              onPatch(patch);
            }
          } catch { /* JSON chưa hoàn chỉnh: giữ cấu hình cũ */ }
        }} />
    </div>) : null}
  </>);
}

function PropertyPanel({ query, identity, locale, component, components, variables, onPatch, simpleMode = false }: {
  query: string;
  simpleMode?: boolean;
  identity: Identity;
  locale: Locale;
  component: FormComponent;
  components: FormComponent[];
  variables: string[];
  onPatch: (patch: Partial<FormComponent>) => void;
}) {
  const display = isDisplayComponent(component.type);
  const hasPlaceholder = ['text', 'textarea', 'number', 'date', 'select',
    'richText', 'password', 'multiSelect', 'person', 'dataObjectSelect',
    'serviceModelSelect', 'lookup', 'tagbox', 'treeSelect', 'masked',
    'currency', 'smartInput', 'barcode', 'mapPicker', 'unitDuration',
    'codeEditor', 'chatThread'].includes(component.type);
  // P1-B inspector một cột: section gập thay 7 tab, chỉ hiện
  // liên quan; changed/reset so với mặc định cùng type.
  const defaults = createComponent(component.type) as
    unknown as Record<string, unknown>;
  const componentRecord = component as unknown as
    Record<string, unknown>;
  const changedOf = (id: InspectorSectionId) =>
    sectionChangedKeys(componentRecord, id, defaults);
  const resetSection = (id: InspectorSectionId) => onPatch(
    sectionResetPatch(componentRecord, id, defaults) as
      Partial<FormComponent>);
  const sectionTitle: Record<InspectorSectionId, string> = {
    basic: tr('formBuilder.basic'),
    datasource: tr('formBuilder.datasource'),
    condition: tr('common.condition'),
    validation: tr('formBuilder.validationTab'),
    event: tr('formBuilder.event'),
    style: tr('formBuilder.display'),
    advanced: tr('common.advanced'),
  };
  const sectionsRef = useRef<HTMLDivElement>(null);
  const [noMatch, setNoMatch] = useState(false);
  useEffect(() => {
    const root = sectionsRef.current;
    if (!root || !query.trim()) { setNoMatch(false); return; }
    const visible = root.querySelectorAll(
      ':scope > .insp-section:not([hidden])').length;
    setNoMatch(visible === 0);
  });
  const openSection = (id: InspectorSectionId) => {
    const el = sectionsRef.current?.querySelector(
      `[data-insp-section="${id}"]`) as HTMLDetailsElement | null;
    if (el) { el.open = true; el.scrollIntoView({ block: 'nearest' }); }
  };
  const hasDatasource = ['select', 'radio', 'checkboxGroup', 'multiSelect',
    'masterDetail', 'gridData', 'dataObjectSelect', 'serviceModelSelect',
    'serviceButton', 'serviceModelTable', 'list', 'lookup', 'tagbox',
    'treeSelect', 'cardList'].includes(component.type);  const hasPageDatasource = ['datatable', 'kpi', 'chart', 'list']
    .includes(component.type);
  const relevant = relevantInspectorSections({
    display,
    hasDatasource: hasDatasource || hasPageDatasource
      || supportsRecordBinding(component.type)
      || ['kanban', 'calendar', 'allocationPanel', 'scopeDetail']
        .includes(component.type),
    supportsStyle: supportsStyle(component.type),
  });
  // Đơn giản (P1-A): chỉ Cơ bản/Nguồn dữ liệu/Kiểm tra; cấu hình
  // section ẩn báo qua badge dock, chip chỉ trỏ section đang hiện.
  const simpleVisible = (id: InspectorSectionId) => !simpleMode
    || ['basic', 'datasource', 'validation'].includes(id);
  const changedSurface = relevant.filter((id) =>
    id !== 'basic' && simpleVisible(id) && changedOf(id).length > 0);
  const sectionProps = (id: InspectorSectionId) => ({
    id, title: sectionTitle[id], query,
    changed: changedOf(id).length > 0,
    onReset: id === 'basic' ? undefined : () => resetSection(id),
  });
  return (
    <div>
      <p className="muted" style={{ marginTop: 0 }}>
        <span className="badge">
          {canvasDisplayText(resolveLabel(component.label, locale), identity.user)
            || shortPaletteLabel(
              PALETTE.find((item) => item.type === component.type)
                ?? { type: component.type, label: { vi: component.type, en: component.type } },
              locale)}
        </span>
        {display && <Hint text={tr('formBuilder.displayDoesNotBindAVariableInto')} />}
      </p>
      <div className="insp-sections" ref={sectionsRef}>
      <InspectorSection {...sectionProps('basic')}>
        {changedSurface.length > 0 && (
          <div className="insp-changed-surface field">
            <span className="insp-changed-surface-label">
              <ChangedDot />
              {tr('formBuilder.propChangedSurface')}
            </span>
            {changedSurface.map((id) => (
              <button key={id} type="button"
                className="insp-changed-chip"
                data-insp-surface={id}
                onClick={() => openSection(id)}>
                {sectionTitle[id]} · {changedOf(id).length}
              </button>
            ))}
          </div>
        )}
      {(!display || component.type === 'progress'
        || component.type === 'documentGallery'
        || component.type === 'pdfViewer'
        || component.type === 'textDisplay'
        || component.type === 'list'
        || component.type === 'attachmentList'
        || component.type === 'miniChart'
        || component.type === 'orgChart'
        || component.type === 'imageGallery') && (
        <div className="field">
          <label htmlFor="prop-variable">{tr('common.variable')}
            {component.type === 'progress'
              ? <Hint text={tr('formBuilder.reads0100BlankUsesTheStatic')} />
              : display
                ? <Hint text={tr('formBuilder.readsTheDisplayValueNotIntoThe')} />
                : null}
          </label>
          <TextField id="prop-variable" value={component.variable ?? ''}
            onChange={(event) => onPatch({
              variable: event.target.value || undefined,
            })}  />
        </div>
      )}
      {(component.type === 'image' || component.type === 'iframe'
        || component.type === 'pdfViewer') && (
        <div className="field">
          <label htmlFor="prop-src">{tr('formBuilder.src')}
            <Hint text={component.type === 'image'
              ? tr('formBuilder.uRLDataURLTheLabelIsThe')
              : component.type === 'iframe'
                ? 'http/https, sandbox allow-scripts.'
                : tr('formBuilder.uRLBlankIfUsingFileVariable')} />
          </label>
          <TextField id="prop-src" value={component.src ?? ''}
            placeholder={tr('formBuilder.httpsOrDataImage')}
            onChange={(event) => onPatch({ src: event.target.value })}  />
        </div>
      )}
      {component.type === 'image' && (
        <div className="grid-2" data-testid="image-props">
          <div className="field">
            <label htmlFor="prop-image-height">
              {tr('formBuilder.heightPx')}</label>
            <TextField id="prop-image-height" type="number" min={0}
              value={component.height ?? ''}
              onChange={(event) => onPatch({
                height: event.target.value
                  ? Number(event.target.value) : undefined,
              })}  />
          </div>
          <div className="field">
            <label htmlFor="prop-image-fit">
              {tr('formBuilder.imageFit')}</label>
            <SelectField id="prop-image-fit"
              value={component.imageFit ?? 'cover'}
              onChange={(event) => onPatch({
                imageFit: event.target.value === 'contain'
                  ? 'contain' : undefined,
              })}>
              <option value="cover">{tr('formBuilder.imageFitCover')}</option>
              <option value="contain">
                {tr('formBuilder.imageFitContain')}</option>
            </SelectField>
          </div>
          <CheckboxField className="builder-check"
            label={tr('formBuilder.previewable')}
            checked={component.previewable !== false}
            aria-label={tr('formBuilder.previewable')}
            onChange={(event) => onPatch({
              previewable: event.target.checked ? undefined : false,
            })} />
        </div>
      )}
      {(component.type === 'badge' || component.type === 'alert'
        || component.type === 'textDisplay') && (
        <>
          <div className="grid-2">
            <div className="field">
              <label htmlFor="prop-badge-vi">{tr('formBuilder.textVI')}</label>
              <TextField id="prop-badge-vi" value={localizedValue(component.text, 'vi')}
                onChange={(event) => onPatch({
                  text: withLocalizedValue(component.text, 'vi', event.target.value),
                })}  />
            </div>
            <div className="field">
              <label htmlFor="prop-badge-en">{tr('formBuilder.textEN')}</label>
              <TextField id="prop-badge-en" value={localizedValue(component.text, 'en')}
                onChange={(event) => onPatch({
                  text: withLocalizedValue(component.text, 'en', event.target.value),
                })}  />
            </div>
          </div>
          {component.type !== 'textDisplay' && (
          <div className="field">
            <label htmlFor="prop-badge-level">{tr('common.level')}</label>
            <SelectField id="prop-badge-level" value={component.level ?? 'info'}
              onChange={(event) => onPatch({ level: event.target.value as BadgeLevel })}>
              <option value="info">info</option>
              <option value="success">success</option>
              <option value="warning">warning</option>
              <option value="danger">danger</option>
            </SelectField>
          </div>
          )}
        </>
      )}
      {component.type === 'progress' && (
        <div className="field">
          <label htmlFor="prop-progress-value">{tr('common.value')} <Hint text={tr('formBuilder.static0100')} /></label>
          <TextField id="prop-progress-value" type="number" min={0} max={100}
            value={component.value ?? ''}
            onChange={(event) => onPatch({
              value: event.target.value ? Number(event.target.value) : undefined,
            })}  />
        </div>
      )}
      {component.type === 'panel' && (
        <Hint text={tr('formBuilder.theLabelIsThePanelTitleDrag')} />
      )}
      {component.type === 'tabs' && (
        <TabsConfigEditor component={component} onPatch={onPatch} />
      )}
      {(component.type === 'tabs' || component.type === 'wizard'
        || component.type === 'accordion'
        || component.type === 'splitter') && (
        <SectionsEditor component={component} variables={variables} onPatch={onPatch} />
      )}
      {component.type === 'wizard' && (
        <WizardPropertyEditor component={component} locale={locale}
          onPatch={onPatch} />
      )}
      {component.type === 'richText' && (
        <RichTextPropertyEditor component={component} onPatch={onPatch} />
      )}
      {component.type === 'queryBuilder' && (
        <QueryBuilderPropertyEditor component={component} onPatch={onPatch} />
      )}
      {component.type === 'modal' && (
        <div className="grid-2">
          <div className="field">
            <label htmlFor="prop-trigger-vi">{tr('formBuilder.openButtonVI')}</label>
            <TextField id="prop-trigger-vi"
              value={localizedValue(component.triggerLabel, 'vi')}
              onChange={(event) => onPatch({
                triggerLabel: withLocalizedValue(
                  component.triggerLabel, 'vi', event.target.value),
              })}  />
          </div>
          <div className="field">
            <label htmlFor="prop-trigger-en">{tr('formBuilder.openButtonEN')}</label>
            <TextField id="prop-trigger-en"
              value={localizedValue(component.triggerLabel, 'en')}
              onChange={(event) => onPatch({
                triggerLabel: withLocalizedValue(
                  component.triggerLabel, 'en', event.target.value),
              })}  />
          </div>
        </div>
      )}
      {component.type === 'slider' && (
        <div className="grid-3">
          {(['min', 'max', 'step'] as const).map((field) => (
            <div key={field} className="field">
              <label htmlFor={`prop-slider-${field}`}>{field}</label>
              <TextField id={`prop-slider-${field}`} type="number"
                value={component[field] ?? ''}
                onChange={(event) => onPatch({
                  [field]: event.target.value
                    ? Number(event.target.value) : undefined,
                })}  />
            </div>
          ))}
        </div>
      )}
      {(component.type === 'actionButton' || component.type === 'button') && (
        <ActionEditor component={component} onPatch={onPatch} />
      )}
      {component.type === 'chart' && (
        <ChartEditor component={component} onPatch={onPatch} />
      )}
      <ParityPropertyEditor identity={identity} component={component} onPatch={onPatch} />
      <P0ElementPropertyEditor component={component} onPatch={onPatch} />
      <P1WorkflowPropertyEditor component={component} onPatch={onPatch} />
      <P1bPropertyEditor component={component} onPatch={onPatch} />
      <P1SupplementPropertyEditor component={component} onPatch={onPatch} />
      <P1CPropertyEditor component={component} onPatch={onPatch} />
      <P0GridPropertyEditor component={component} onPatch={onPatch} />      {component.type === 'validationPanel' && (
        <Hint text={tr('formBuilder.showsTheFormSCurrentValidationErrors')} />
      )}
      <div className="field">
        <label htmlFor="prop-label">{tr('common.label')}<Hint text={tr('formBuilder.labelShownToUsersOneTextFor')} /></label>
        <TextField id="prop-label" value={singleTextValue(component.label)}
          onChange={(event) => onPatch({
            label: withSingleText(event.target.value),
          })}  />
      </div>
      <div className="field">
        <label htmlFor="prop-accessibility-text">{tr('field.accessibilityText')}<Hint text={tr('field.accessibilityTextHint')} /></label>
        <TextField id="prop-accessibility-text" value={singleTextValue(component.accessibilityText)}
          onChange={(event) => onPatch({
            accessibilityText: event.target.value
              ? withSingleText(event.target.value) : undefined,
          })}  />
      </div>
      {component.type === 'heading' && (
        <div className="field">
          <label htmlFor="prop-heading-level">{tr('field.headingLevel')}</label>
          <SelectField id="prop-heading-level" value={component.headingLevel ?? ''}
            onChange={(event) => onPatch({
              headingLevel: event.target.value
                ? Number(event.target.value) : undefined,
            })}>
            <option value="">{tr('form.reset')}</option>
            {[1, 2, 3, 4, 5, 6].map((level) => (
              <option key={level} value={level}>{`H${level}`}</option>
            ))}
          </SelectField>
        </div>
      )}
      {hasPlaceholder && (
        <InspectorRow label={tr('formBuilder.placeholder')}
          htmlFor="prop-placeholder"
          changed={component.placeholder !== undefined}
          onReset={() => onPatch({ placeholder: undefined })}>
          <TextField id="prop-placeholder" value={singleTextValue(component.placeholder)}
            onChange={(event) => onPatch({
              placeholder: event.target.value
                ? withSingleText(event.target.value) : undefined,
            })}  />
        </InspectorRow>
      )}
      {!display && component.type !== 'hidden'
        && !(isContainerComponent(component.type)
          && component.type !== 'subform') && (
        <CheckboxField className="builder-check builder-check-mb12" label={tr('common.required')} checked={Boolean(component.required)} onChange={(event) => onPatch({ required: event.target.checked || undefined })} />
      )}
      {component.type === 'userPicker' && (
        <div className="field">
          <label htmlFor="prop-picker">{tr('formBuilder.picker')}</label>
          <SelectField id="prop-picker" value={component.pickerKind ?? 'userGroup'}
            onChange={(event) => onPatch({ pickerKind: event.target.value as PickerKind })}>
            <option value="user">{tr('common.user')}</option>
            <option value="group">{tr('common.group')}</option>
            <option value="userGroup">{tr('formBuilder.userGroup')}</option>
          </SelectField>
        </div>
      )}
      {['userPicker', 'person', 'groupOfPeople'].includes(component.type) && (
        <div className="field">
          <label>{tr('common.assignment')} <Hint text={tr('formBuilder.assignmentTargetLimitsThePickerSourcesUserGroup')} /></label>
          <AssignmentTargetPicker
            identity={identity}
            types={(component.type === 'person'
              ? ['user', 'managerOf', 'orgUnitManager', 'authority', 'expression']
              : component.type === 'groupOfPeople'
                ? ['group', 'role', 'orgUnit', 'position']
                : undefined) as AssignmentTargetType[] | undefined}
            value={parseAssignmentTarget(component.assignmentTarget)}
            onChange={(target) => onPatch({
              assignmentTarget: serializeAssignmentTarget(target),
              pickerKind: !target ? component.pickerKind
                : target.type === 'user' || target.type === 'managerOf'
                  || target.type === 'orgUnitManager'
                  || target.type === 'authority'
                  || target.type === 'expression' ? 'user' : 'group',
            })}
          />
        </div>
      )}
      {component.type === 'file' && (
        <AttachmentPropertyEditor identity={identity}
          component={component} onPatch={onPatch} />
      )}
      {component.type === 'subform' && (
        <div className="field">
          <CheckboxField className="builder-check builder-check-mb8" label={tr('formBuilder.repeat')} checked={Boolean(component.repeat)} onChange={(event) => onPatch({ repeat: event.target.checked || undefined })} />
          <Hint text={tr('formBuilder.childComponentsEditDirectlyOnTheCanvas')} />
          {component.repeat ? (<>
            <CheckboxField className="builder-check builder-check-mb8" label={tr('formBuilder.gridDisplay')} checked={component.grid?.display === 'grid'} onChange={(event) => onPatch({ grid: { ...component.grid, display: event.target.checked ? 'grid' : undefined } })} />
            {component.grid?.display === 'grid' ? (<>
              <CheckboxField className="builder-check builder-check-mb8" label={tr('formBuilder.gridImportable')} checked={Boolean(component.grid?.importable)} onChange={(event) => onPatch({ grid: { ...component.grid, importable: event.target.checked || undefined } })} />
              <label>{tr('formBuilder.gridToolbar')}</label>
              <CheckboxField className="builder-check builder-check-mb8" label={tr('formBuilder.gridToolbarImport')} checked={component.grid?.toolbar?.import ?? Boolean(component.grid?.importable)} onChange={(event) => onPatch({ grid: { ...component.grid, importable: event.target.checked || undefined, toolbar: { ...component.grid?.toolbar, import: event.target.checked } } })} />
              <CheckboxField className="builder-check builder-check-mb8" label={tr('formBuilder.gridToolbarAddRow')} checked={component.grid?.toolbar?.addRow?.enabled ?? true} onChange={(event) => onPatch({ grid: { ...component.grid, toolbar: { ...component.grid?.toolbar, addRow: { ...component.grid?.toolbar?.addRow, enabled: event.target.checked } } } })} />
              <div className="grid-2">
                <div className="field">
                  <label>{tr('formBuilder.gridToolbarAddRow')} · {tr('formBuilder.gridButtonLabel')}</label>
                  <TextField value={singleTextValue(component.grid?.toolbar?.addRow?.label)} onChange={(event) => onPatch({ grid: { ...component.grid, toolbar: { ...component.grid?.toolbar, addRow: { ...component.grid?.toolbar?.addRow, label: event.target.value ? withSingleText(event.target.value) : undefined } } } })} />
                </div>
                <div className="field">
                  <label>{tr('formBuilder.gridToolbarImport')} · {tr('formBuilder.gridButtonLabel')}</label>
                  <TextField value={singleTextValue(component.grid?.toolbar?.importLabel)} onChange={(event) => onPatch({ grid: { ...component.grid, toolbar: { ...component.grid?.toolbar, importLabel: event.target.value ? withSingleText(event.target.value) : undefined } } })} />
                </div>
              </div>
              <CheckboxField className="builder-check builder-check-mb8" label={tr('formBuilder.gridToolbarSave')} checked={Boolean(component.grid?.toolbar?.save?.enabled)} onChange={(event) => onPatch({ grid: { ...component.grid, toolbar: { ...component.grid?.toolbar, save: { ...component.grid?.toolbar?.save, enabled: event.target.checked } } } })} />
              {component.grid?.toolbar?.save?.enabled ? (<>
                <div className="field">
                  <label>{tr('formBuilder.gridToolbarSave')} · {tr('formBuilder.gridButtonLabel')}</label>
                  <TextField value={singleTextValue(component.grid?.toolbar?.save?.label)} onChange={(event) => onPatch({ grid: { ...component.grid, toolbar: { ...component.grid?.toolbar, save: { ...component.grid?.toolbar?.save, label: event.target.value ? withSingleText(event.target.value) : undefined } } } })} />
                </div>
                <ActionListEditor label={tr('formBuilder.gridSaveActions')} actions={component.grid?.toolbar?.save?.actions ?? []} componentIds={collectComponentIds(components)} onChange={(actions) => onPatch({ grid: { ...component.grid, toolbar: { ...component.grid?.toolbar, save: { ...component.grid?.toolbar?.save, actions: actions.length ? actions : undefined } } } })} />
              </>) : null}
              <CheckboxField className="builder-check builder-check-mb8" label={tr('formBuilder.gridToolbarCancel')} checked={Boolean(component.grid?.toolbar?.cancel?.enabled)} onChange={(event) => onPatch({ grid: { ...component.grid, toolbar: { ...component.grid?.toolbar, cancel: { ...component.grid?.toolbar?.cancel, enabled: event.target.checked } } } })} />
              {component.grid?.toolbar?.cancel?.enabled ? (<>
                <div className="field">
                  <label>{tr('formBuilder.gridToolbarCancel')} · {tr('formBuilder.gridButtonLabel')}</label>
                  <TextField value={singleTextValue(component.grid?.toolbar?.cancel?.label)} onChange={(event) => onPatch({ grid: { ...component.grid, toolbar: { ...component.grid?.toolbar, cancel: { ...component.grid?.toolbar?.cancel, label: event.target.value ? withSingleText(event.target.value) : undefined } } } })} />
                </div>
                <ActionListEditor label={tr('formBuilder.gridCancelActions')} actions={component.grid?.toolbar?.cancel?.actions ?? []} componentIds={collectComponentIds(components)} onChange={(actions) => onPatch({ grid: { ...component.grid, toolbar: { ...component.grid?.toolbar, cancel: { ...component.grid?.toolbar?.cancel, actions: actions.length ? actions : undefined } } } })} />
              </>) : null}
              <label>{tr('formBuilder.gridKeyboard')}</label>
              <CheckboxField className="builder-check builder-check-mb8" label={tr('formBuilder.gridEnterNext')} checked={component.grid?.keyboard?.enterNext ?? true} onChange={(event) => onPatch({ grid: { ...component.grid, keyboard: { ...component.grid?.keyboard, enterNext: event.target.checked } } })} />
              <CheckboxField className="builder-check builder-check-mb8" label={tr('formBuilder.gridTabNext')} checked={component.grid?.keyboard?.tabNext ?? true} onChange={(event) => onPatch({ grid: { ...component.grid, keyboard: { ...component.grid?.keyboard, tabNext: event.target.checked } } })} />
              <CheckboxField className="builder-check builder-check-mb8" label={tr('formBuilder.gridAutoAddRow')} checked={component.grid?.keyboard?.autoAddRow ?? true} onChange={(event) => onPatch({ grid: { ...component.grid, keyboard: { ...component.grid?.keyboard, autoAddRow: event.target.checked } } })} />
              <CheckboxField className="builder-check builder-check-mb8" label={tr('formBuilder.gridRowDelete')} checked={component.grid?.rowActions?.delete ?? true} onChange={(event) => onPatch({ grid: { ...component.grid, rowActions: { ...component.grid?.rowActions, delete: event.target.checked } } })} />
              <CheckboxField className="builder-check builder-check-mb8" label={tr('formBuilder.gridRowDuplicate')} checked={Boolean(component.grid?.rowActions?.duplicate)} onChange={(event) => onPatch({ grid: { ...component.grid, rowActions: { ...component.grid?.rowActions, duplicate: event.target.checked } } })} />
              <div className="grid-2">
                <div className="field">
                  <label>{tr('formBuilder.gridMinRows')}</label>
                  <TextField type="number" value={component.grid?.minRows ?? ''} onChange={(event) => onPatch({ grid: { ...component.grid, minRows: event.target.value ? Number(event.target.value) : undefined } })} />
                </div>
                <div className="field">
                  <label>{tr('formBuilder.gridMaxRows')}</label>
                  <TextField type="number" value={component.grid?.maxRows ?? ''} onChange={(event) => onPatch({ grid: { ...component.grid, maxRows: event.target.value ? Number(event.target.value) : undefined } })} />
                </div>
                <div className="field">
                  <label>{tr('formBuilder.gridChildType')}</label>
                  <TextField value={component.grid?.childTypeKey ?? ''} onChange={(event) => onPatch({ grid: { ...component.grid, childTypeKey: event.target.value || undefined } })} />
                </div>
                <div className="field">
                  <label>{tr('formBuilder.gridChildParentField')}</label>
                  <TextField value={component.grid?.childParentField ?? ''} onChange={(event) => onPatch({ grid: { ...component.grid, childParentField: event.target.value || undefined } })} />
                </div>
              </div>
              <label>{tr('formBuilder.gridColumns')}</label>
              {(component.components ?? []).filter((child) => child.variable).map((child) => {
                const variable = child.variable as string;
                const column = component.grid?.columns?.find((c) => c.variable === variable);
                const patchColumn = (patch: Record<string, unknown>) => onPatch({
                  grid: { ...component.grid, columns: [
                    ...(component.grid?.columns ?? []).filter((c) => c.variable !== variable),
                    { variable, ...column, ...patch },
                  ] },
                });
                return (
                  <div key={child.id} className="grid-2" style={{ alignItems: 'end' }}>
                    <div className="field">
                      <label>{variable} · {tr('formBuilder.gridColumnName')}</label>
                      <TextField value={singleTextValue(column?.label ?? child.label)} onChange={(event) => patchColumn({ label: withSingleText(event.target.value) })} />
                    </div>
                    <div className="field">
                      <label>{tr('formBuilder.gridColumnWidth')}</label>
                      <TextField type="number" value={column?.width ?? ''} onChange={(event) => patchColumn({ width: event.target.value ? Number(event.target.value) : undefined })} />
                    </div>
                    {child.type === 'number' ? (
                      <CheckboxField className="builder-check" label={tr('formBuilder.gridColumnTotal')} checked={Boolean(column?.total)} onChange={(event) => patchColumn({ total: event.target.checked || undefined })} />
                    ) : null}
                  </div>
                );
              })}
            </>) : null}
          </>) : null}
        </div>
      )}
      <div className="field">
        <label>{tr('formBuilder.layout')} <Hint text={tr('formBuilder.msg12ColumnGridSpanOffset')} />
          {component.span !== undefined || component.offset !== undefined
            ? <ChangedDot /> : <ChangedDot inherited />}
        </label>
        <div className="layout-editor">
          <div className="layout-strip" aria-hidden>
            {Array.from({ length: 12 }, (_, i) => (
              <span key={i} className={
                i >= layoutOffset(component)
                  && i < layoutOffset(component) + layoutSpan(component)
                  ? 'on' : ''} />
            ))}
          </div>
          <div className="layout-presets" role="group" aria-label={tr('formBuilder.spanNhanh')}>
            {[{ label: '12', span: 12 }, { label: '1/2', span: 6 },
              { label: '1/3', span: 4 }, { label: '1/4', span: 3 }].map((quick) => (
              <Chip active={layoutSpan(component) === quick.span} key={quick.span} onClick={() => onPatch({
                  span: quick.span >= 12 ? undefined : quick.span,
                })}>
                {quick.label}
              </Chip>
            ))}
          </div>
          <div className="layout-steppers">
            <div className="layout-stepper">
              <span>{tr('formBuilder.span')}</span>
              <DsIconBtn label={tr('formBuilder.decreaseSpan')} icon={<MinusOutlined />} dataIcon="domain:minus" size="sm" disabled={layoutSpan(component) <= 1} onClick={() => onPatch({ span: layoutSpan(component) - 1 })} />
              <strong>{layoutSpan(component)}/12</strong>
              <DsIconBtn label={tr('formBuilder.increaseSpan')} icon={<PlusOutlined />} dataIcon="plus" size="sm" disabled={layoutSpan(component) >= 12} onClick={() => onPatch({
                  span: layoutSpan(component) + 1 >= 12
                    ? undefined : layoutSpan(component) + 1,
                })} />
            </div>
            <div className="layout-stepper">
              <span>{tr('formBuilder.offset')}</span>
              <DsIconBtn label={tr('formBuilder.decreaseOffset')} icon={<MinusOutlined />} dataIcon="domain:minus" size="sm" disabled={layoutOffset(component) <= 0} onClick={() => onPatch({
                  offset: layoutOffset(component) - 1 === 0
                    ? undefined : layoutOffset(component) - 1,
                })} />
              <strong>{layoutOffset(component)}</strong>
              <DsIconBtn label={tr('formBuilder.increaseOffset')} icon={<PlusOutlined />} dataIcon="plus" size="sm" disabled={layoutOffset(component) >= 11} onClick={() => onPatch({ offset: layoutOffset(component) + 1 })} />
            </div>
          </div>
        </div>
      </div>
      </InspectorSection>
      {relevant.includes('datasource') && (
      <InspectorSection {...sectionProps('datasource')}
        defaultOpen={['scopeDetail', 'kanban', 'calendar',
          'allocationPanel'].includes(component.type)}>
        {supportsRecordBinding(component.type) && (
          <RecordBindingEditor identity={identity} locale={locale}
            component={component} variables={variables}
            onPatch={onPatch} />
        )}
        {(component.type === 'kanban'
          || component.type === 'calendar') && (
          <KanbanCalendarEditor identity={identity} locale={locale}
            component={component} onPatch={onPatch} />
        )}
        {component.type === 'allocationPanel' && (
          <AllocationPanelEditor component={component}
            onPatch={onPatch} />
        )}
        {component.type === 'scopeDetail' ? (
          <ScopeDetailEditor component={component} onPatch={onPatch} />
        ) : component.type !== 'record' && (hasPageDatasource ? (
          <PageDatasourceEditor identity={identity} component={component}
            onPatch={onPatch} />
        ) : hasDatasource ? (
          <DatasourceEditor identity={identity} component={component}
            onPatch={onPatch} />
        ) : !supportsRecordBinding(component.type)
          && component.type !== 'kanban'
          && component.type !== 'calendar'
          && component.type !== 'allocationPanel' ? (
          <p className="muted" style={{ fontSize: 12 }}>
            {tr('formBuilder.noDatasource')}
            <Hint text={tr('formBuilder.availableOnSelectRadioCheckboxGroupMultiSelectData')} />
          </p>
        ) : null)}
      </InspectorSection>
      )}
      {!simpleMode && (<InspectorSection {...sectionProps('condition')}>
      <p className="muted" style={{ fontSize: 12 }}>
        {tr('formBuilder.precedenceHint')}
      </p>
      <ConditionEditor title={tr('formBuilder.showWhen')} hint={tr('formBuilder.hintVisibleWhen')} condition={component.visibleWhen}
        variables={variables}
        onChange={(condition) => onPatch({ visibleWhen: condition })} />
      <ConditionEditor title={tr('formBuilder.enableWhen')} hint={tr('formBuilder.hintEnabledWhen')}
        condition={component.enabledWhen} variables={variables}
        onChange={(condition) => onPatch({ enabledWhen: condition })} />
      {!display && (
        <ConditionEditor title={tr('formBuilder.requiredWhen')} hint={tr('formBuilder.hintRequiredWhen')}
          condition={component.requiredWhen} variables={variables}
          onChange={(condition) => onPatch({ requiredWhen: condition })} />
      )}
      </InspectorSection>)}
      {relevant.includes('validation') && (
      <InspectorSection {...sectionProps('validation')}>
        <ValidationEditor component={component} onPatch={onPatch} />
      </InspectorSection>
      )}
      {!simpleMode && (<InspectorSection {...sectionProps('event')}>
        <EventEditor identity={identity} locale={locale}
          component={component} components={components}
          variables={variables} onPatch={onPatch} />
      </InspectorSection>)}
      {!simpleMode && relevant.includes('style') && (
      <InspectorSection {...sectionProps('style')}>
        <StyleEditor component={component} onPatch={onPatch} />
      </InspectorSection>
      )}
      {!simpleMode && (<InspectorSection {...sectionProps('advanced')}>
      <InspectorRow label={tr('formBuilder.tooltip')}
        htmlFor="prop-tooltip"
        changed={component.tooltip !== undefined}
        onReset={() => onPatch({ tooltip: undefined })}>
        <TextField id="prop-tooltip" value={singleTextValue(component.tooltip)}
          onChange={(event) => onPatch({
            tooltip: event.target.value
              ? withSingleText(event.target.value) : undefined,
          })}  />
      </InspectorRow>
      <InspectorRow label={tr('common.description')}
        htmlFor="prop-desc"
        changed={component.description !== undefined}
        onReset={() => onPatch({ description: undefined })}>
        <TextField id="prop-desc" value={singleTextValue(component.description)}
          onChange={(event) => onPatch({
            description: event.target.value
              ? withSingleText(event.target.value) : undefined,
          })}  />
      </InspectorRow>
      <InspectorRow label={tr('common.position893e')}
        htmlFor="prop-label-pos"
        changed={inheritedState(componentRecord, 'labelPosition')
          === 'overridden'}
        inherited={inheritedState(componentRecord, 'labelPosition')
          === 'inherited'}
        onReset={() => onPatch({ labelPosition: undefined })}>
        <PairedSelect id="prop-label-pos"
          ariaLabel={tr('common.position893e')}
          value={component.labelPosition ?? ''}
          onChange={(value) => onPatch({
            labelPosition: (value || undefined) as
              FormComponent['labelPosition'],
          })}
          options={[
            { value: '',
              label: tr('formBuilder.labelPositionDefault'),
              short: tr('formBuilder.labelPositionDefaultShort') },
            { value: 'top', label: tr('formBuilder.top') },
            { value: 'left', label: tr('formBuilder.left') },
            { value: 'hidden', label: tr('field.labelHidden') },
          ]} />
      </InspectorRow>
      <InspectorRow label="tabIndex" htmlFor="prop-tabindex"
        changed={component.tabIndex !== undefined}
        onReset={() => onPatch({ tabIndex: undefined })}>
        <TextField id="prop-tabindex" type="number" value={component.tabIndex ?? ''}
          onChange={(event) => onPatch({
            tabIndex: event.target.value
              ? Number(event.target.value) : undefined,
          })}  />
      </InspectorRow>
      <div className="row" style={{ marginBottom: 12 }}>
        <CheckboxField className="builder-check" label={tr('formBuilder.disabled')} checked={Boolean(component.disabled)} onChange={(event) => onPatch({
              disabled: event.target.checked || undefined,
            })} />
        {!display && (
          <span className="builder-check-row"><CheckboxField className="builder-check" label={tr('formBuilder.ignored')} checked={Boolean(component.ignored)} onChange={(event) => onPatch({
                ignored: event.target.checked || undefined,
              })} /> <Hint text={tr('formBuilder.notIncludedInTheSubmitPayload')} /></span>
        )}
      </div>
      </InspectorSection>)}
      </div>
      {noMatch && (
        <p className="muted insp-empty" data-insp-empty>
          {tr('formBuilder.propNoMatch')}
        </p>
      )}
    </div>
  );
}


/** Editor cột bảng dùng chung cho list/queryTable/masterDetail. */
/** Datatable depth settings: group/select/expandable/rules/pagination. */
function DatatableOptionsEditor({ component, onPatch }: {
  component: FormComponent;
  onPatch: (patch: Partial<FormComponent>) => void;
}) {
  const listBinding = component.recordBinding?.view === 'list'
    ? component.recordBinding : undefined;
  const patchList = (patch: Partial<RecordBinding>) => listBinding
    ? onPatch({ recordBinding: { ...listBinding, ...patch } })
    : onPatch(patch as Partial<FormComponent>);
  const rules = component.conditionalRules ?? [];
  const setRules = (next: FormComponent['conditionalRules']) =>
    onPatch({ conditionalRules: next?.length ? next : undefined });
  return (
    <div>
      <div className="grid-2">
        <div className="field"><label>{tr('common.groupBy')}</label>
          <TextField aria-label={tr('common.groupBy')} value={component.groupBy ?? ''}
            onChange={(e) => onPatch({ groupBy: e.target.value || undefined })}  /></div>
        <div className="field"><label>{tr('formBuilder.selectRow')}</label>
          <SelectField aria-label={tr('formBuilder.selectable')} value={listBinding?.selectable ?? component.selectable ?? 'none'}
            onChange={(e) => patchList({
              selectable: e.target.value as FormComponent['selectable'],
            })}>
            <option value="none">none</option>
            <option value="single">single</option>
            <option value="multiple">multiple</option>
          </SelectField></div>
        <div className="field"><label>{tr('formBuilder.selectionVariable')}</label>
          <TextField aria-label={tr('formBuilder.selectionVariable')}
            value={listBinding?.selectionVariable ?? component.selectionVariable ?? ''}
            onChange={(e) => patchList({
              selectionVariable: e.target.value || undefined,
            })}  /></div>
        <div className="field"><label>{tr('formBuilder.pageSize')}</label>
          <TextField aria-label={tr('formBuilder.pageSize')} type="number" min={1} max={200}
            value={listBinding?.pageSize ?? component.pageSize ?? ''}
            onChange={(e) => patchList({
              pageSize: e.target.value ? Number(e.target.value) : undefined,
            })}  /></div>
        <div className="field"><label>{tr('formBuilder.expandableFields')}</label>
          <TextField aria-label={tr('formBuilder.expandableFields')} placeholder={tr('formBuilder.keyTimezone')}
            value={(component.expandableFields ?? []).join(',')}
            onChange={(e) => onPatch({
              expandableFields: e.target.value.split(',')
                .map((f) => f.trim()).filter(Boolean),
            })}  /></div>
        <div className="field"><label>{tr('formBuilder.expandableWhen')}</label>
          <TextField aria-label={tr('formBuilder.expandableWhen')} placeholder={tr('formBuilder.slaTypeCompletion')}
            value={component.expandableWhen ?? ''}
            onChange={(e) => onPatch({
              expandableWhen: e.target.value || undefined,
            })}  /></div>
        <div className="field"><label>{tr('formBuilder.clickRowToOpen')}</label>
          <SelectField aria-label={tr('formBuilder.rowClickScope')}
            value={component.rowClickScopeType ?? ''}
            onChange={(e) => onPatch({
              rowClickScopeType: (e.target.value || undefined) as
                FormComponent['rowClickScopeType'],
            })}>
            <option value="">{tr('formBuilder.off')}</option>
            <option value="case">{tr('common.case')}</option>
            <option value="process">{tr('common.process')}</option>
            <option value="task">{tr('common.task')}</option>
          </SelectField></div>
        <div className="field"><label>{tr('formBuilder.iDField')}</label>
          <TextField aria-label={tr('formBuilder.rowClickIdField')} placeholder="id"
            value={component.rowClickIdField ?? ''}
            onChange={(e) => onPatch({
              rowClickIdField: e.target.value || undefined,
            })}  /></div>
        <div className="field"><label>{tr('common.noData')}</label>
          <TextField aria-label={tr('formBuilder.noDataMessage')}
            value={singleTextValue(component.noDataMessage)}
            onChange={(e) => onPatch({
              noDataMessage: e.target.value
                ? withSingleText(e.target.value) : undefined,
            })}  /></div>
      </div>
      <div className="row" style={{ marginBottom: 12 }}>
        <CheckboxField className="builder-check" label={tr('common.total')} checked={Boolean(listBinding?.showTotal ?? component.showTotal)} onChange={(e) => patchList({ showTotal: e.target.checked || undefined })} />
        <CheckboxField className="builder-check" label={tr('formBuilder.infiniteScroll')} checked={Boolean(component.infiniteScroll)} onChange={(e) => onPatch({
              infiniteScroll: e.target.checked || undefined,
            })} />
        <CheckboxField className="builder-check" label={tr('common.refresh')} checked={component.showRefresh !== false} onChange={(e) => onPatch({
              showRefresh: e.target.checked ? undefined : false,
            })} />
      </div>
      <div className="field">
        <label>{tr('formBuilder.conditionalFormatting')}</label>
        {rules.map((rule, index) => (
          <div key={index} className="builder-option" style={{ marginTop: 6 }}>
            <TextField aria-label={tr('formBuilder.ruleField')} placeholder="field" value={rule.field}
              onChange={(e) => setRules(rules.map((r, i) => i === index
                ? { ...r, field: e.target.value } : r))}  />
            <SelectField aria-label={tr('formBuilder.ruleOperator')} value={rule.operator}
              onChange={(e) => setRules(rules.map((r, i) => i === index
                ? { ...r, operator: e.target.value as typeof rule.operator } : r))}>
              {['eq', 'neq', 'contains', 'gt', 'lt', 'empty', 'notEmpty']
                .map((op) => <option key={op} value={op}>{op}</option>)}
            </SelectField>
            <TextField aria-label={tr('formBuilder.ruleValue')} placeholder="value"
              value={rule.value ?? ''}
              onChange={(e) => setRules(rules.map((r, i) => i === index
                ? { ...r, value: e.target.value || undefined } : r))}  />
            <TextField aria-label={tr('formBuilder.ruleColumn')} placeholder={tr('formBuilder.columnBlankRow')}
              value={rule.column ?? ''}
              onChange={(e) => setRules(rules.map((r, i) => i === index
                ? { ...r, column: e.target.value || undefined } : r))}  />
            <TextField aria-label={tr('formBuilder.ruleBackground')} placeholder={tr('formBuilder.f6ffed')}
              value={rule.background ?? ''}
              onChange={(e) => setRules(rules.map((r, i) => i === index
                ? { ...r, background: e.target.value || undefined } : r))}  />
            <TextField aria-label={tr('formBuilder.ruleColor')} placeholder="color"
              value={rule.color ?? ''}
              onChange={(e) => setRules(rules.map((r, i) => i === index
                ? { ...r, color: e.target.value || undefined } : r))}  />
            <RuleBadgeColorField rule={rule}
              onChange={(next) => setRules(rules.map((r, i) => i === index
                ? next : r))} />
            <DsIconBtn label={tr('formBuilder.deleteRule')} danger
              onClick={() => setRules(rules.filter((_, i) => i !== index))} icon={<DeleteOutlined />} dataIcon="trash" />
          </div>
        ))}
        <DsIconBtn label={tr('common.addRule')} onClick={() => setRules([...rules,
          { field: 'status', operator: 'eq', value: '', background: DS_TOKENS.color.successBg }])} icon={<PlusOutlined />} dataIcon="plus" />
      </div>
      <DatatableExtrasEditor component={component} onPatch={onPatch} />
    </div>
  );
}

function ColumnsEditor({ component, onPatch }: {
  component: FormComponent;
  onPatch: (patch: Partial<FormComponent>) => void;
}) {
  // Bảng bản ghi: cột nằm trong recordBinding.columns (bản publish
  // từ gói template) nên editor sửa đúng chỗ runtime đọc.
  const listBinding = component.recordBinding?.view === 'list'
    ? component.recordBinding : undefined;
  const columns = listBinding?.columns ?? component.columns ?? [];
  const setColumns = (next: FormComponent['columns']) =>
    listBinding
      ? onPatch({ recordBinding: { ...listBinding, columns: next } })
      : onPatch({ columns: next });
  return (
    <div className="field">
      <label>{tr('form.columns')} <Hint text={tr('formBuilder.nameFieldInTheDataRow')} /></label>
      {columns.map((column, index) => (
        <div key={index} className="builder-option" style={{ marginTop: 6 }}>
          <TextField aria-label={tr('formBuilder.columnNameField')} placeholder="field"
            value={column.name}
            onChange={(event) => setColumns(columns.map((c, i) => i === index
              ? { ...c, name: event.target.value } : c))}  />
          <TextField aria-label={tr('formBuilder.columnComputed')}
            placeholder="[@qty] * [@price]"
            value={typeof column.computed === 'string'
              ? column.computed : column.computed?.source ?? ''}
            onChange={(event) => setColumns(columns.map((c, i) => i === index
              ? { ...c, computed: event.target.value || undefined }
              : c))}  />
          <TextField aria-label={tr('formBuilder.columnLabelVI')} placeholder={tr('common.labelVI')}
            value={localizedValue(column.label, 'vi')}
            onChange={(event) => setColumns(columns.map((c, i) => i === index
              ? { ...c, label: withLocalizedValue(c.label, 'vi', event.target.value) }
              : c))}  />
          <TextField aria-label={tr('formBuilder.columnLabelEN')} placeholder={tr('common.labelEN')}
            value={localizedValue(column.label, 'en')}
            onChange={(event) => setColumns(columns.map((c, i) => i === index
              ? { ...c, label: withLocalizedValue(c.label, 'en', event.target.value) }
              : c))}  />
          <SelectField aria-label={tr('formBuilder.columnCellType')} value={column.cellType ?? ''}
            onChange={(event) => setColumns(columns.map((c, i) => i === index
              ? {
                  ...c,
                  cellType: (event.target.value || undefined) as
                    typeof column.cellType,
                }
              : c))}>
            <option value="">text</option>
            <option value="badge">badge</option>
            <option value="link">link</option>
            <option value="userId">user</option>
            <option value="localDate">date</option>
            <option value="number">number</option>
            <option value="currency">currency</option>
            <option value="boolean">boolean</option>
            <option value="custom">custom</option>
          </SelectField>
          {column.cellType === 'link' && (
            <TextField aria-label={tr('formBuilder.columnLinkTemplate')} placeholder="/items/{id}"
              value={column.linkTemplate ?? ''}
              onChange={(event) => setColumns(columns.map((c, i) => i === index
                ? { ...c, linkTemplate: event.target.value || undefined }
                : c))}  />
          )}
          {column.cellType === 'custom' && (
            <TextField aria-label={tr('formBuilder.columnTemplate')} placeholder={tr('formBuilder.itemKey')}
              value={column.template ?? ''}
              onChange={(event) => setColumns(columns.map((c, i) => i === index
                ? { ...c, template: event.target.value || undefined }
                : c))}  />
          )}
          {(column.cellType === 'badge' || column.cellType === 'custom') && (
            <TextField aria-label={tr('formBuilder.columnBadgeColor')} placeholder={tr('formBuilder.completionGreen')}
              value={Object.entries(column.badgeColors ?? {})
                .map(([k, v]) => `${k}=${v}`).join(',')}
              onChange={(event) => setColumns(columns.map((c, i) => i === index
                ? { ...c, badgeColors: Object.fromEntries(
                    event.target.value.split(',').map((pair) => pair.split('='))
                      .filter((pair) => pair.length === 2 && pair[0].trim())
                      .map(([k, v]) => [k.trim(), v.trim()])) }
                : c))}  />
          )}
          {(column.cellType === 'localDate' || column.cellType === 'number'
            || column.cellType === 'currency') && (
            <TextField aria-label={tr('formBuilder.columnFormat')} placeholder={tr('formBuilder.dDMMYYYYHHMm')}
              value={column.format ?? ''}
              onChange={(event) => setColumns(columns.map((c, i) => i === index
                ? { ...c, format: event.target.value || undefined }
                : c))}  />
          )}
          <SelectField aria-label={tr('formBuilder.columnAlignment')} value={column.align ?? ''}
            onChange={(event) => setColumns(columns.map((c, i) => i === index
              ? { ...c, align: (event.target.value || undefined) as typeof column.align }
              : c))}>
            <option value="">left</option>
            <option value="center">center</option>
            <option value="right">right</option>
          </SelectField>
          <TextField aria-label={tr('formBuilder.columnWidth')} type="number" placeholder="width"
            value={column.width ?? ''}
            onChange={(event) => setColumns(columns.map((c, i) => {
              if (i !== index) return c;
              const width = Number(event.target.value);
              return { ...c, width: event.target.value
                && Number.isFinite(width) && width > 0 ? width : undefined };
            }))}  />
          <CheckboxField className="builder-check" label={tr('formBuilder.hide')} checked={Boolean(column.hidden)} onChange={(event) => setColumns(columns.map((c, i) => i === index
                ? { ...c, hidden: event.target.checked || undefined } : c))} />
          <CheckboxField className="builder-check" label={tr('common.filter')} checked={Boolean(column.filterable)} onChange={(event) => setColumns(columns.map((c, i) => i === index
                ? { ...c, filterable: event.target.checked || undefined } : c))} />
          <CheckboxField className="builder-check" label={tr('common.sort')} checked={Boolean(column.sortable)} onChange={(event) => setColumns(columns.map((c, i) => i === index
                ? { ...c, sortable: event.target.checked || undefined } : c))} />
          <ColumnExtraFieldsEditor column={column}
            onChange={(next) => setColumns(columns.map((c, i) => i === index
              ? next : c))} />
          <DsIconBtn label={tr('common.up')} disabled={index === 0}
            onClick={() => setColumns(moveColumn(columns, index, -1))}
            icon={<ArrowUpOutlined />} dataIcon="chevronUp" />
          <DsIconBtn label={tr('common.down')}
            disabled={index === columns.length - 1}
            onClick={() => setColumns(moveColumn(columns, index, 1))}
            icon={<ArrowDownOutlined />} dataIcon="chevronDown" />
          <DsIconBtn label={tr('formBuilder.deleteColumn')} danger
            onClick={() => setColumns(columns.filter((_, i) => i !== index))} icon={<DeleteOutlined />} dataIcon="trash" />
          {columnProblems(columns)
            .filter((problem) => problem.index === index)
            .map((problem) => (
              <p key={problem.kind} role="alert"
                style={{ color: 'var(--ds-danger, #cf1322)', fontSize: 12, margin: '4px 0 0' }}>
                {tr(problem.kind === 'blank'
                  ? 'formBuilder.columnBlank'
                  : 'formBuilder.columnDuplicate')}
              </p>
            ))}
        </div>
      ))}
      <DsIconBtn label={tr('formBuilder.addColumn')} onClick={() => setColumns([...columns, {
          name: nextColumnName(columns),
          label: { vi: 'Cột mới', en: 'New column' },
        }])} icon={<PlusOutlined />} dataIcon="plus" />
    </div>
  );
}

function coerceFilterValue(value: string): unknown {
  const trimmed = value.trim();
  if (trimmed === 'true') return true;
  if (trimmed === 'false') return false;
  if (trimmed !== '' && !Number.isNaN(Number(trimmed))) return Number(trimmed);
  return value;
}


/** Document definitions (content types) for attachment/gallery pickers. */
function useDocumentDefinitions(identity: Identity): DocumentDefinition[] {
  const [definitions, setDefinitions] = useState<DocumentDefinition[]>([]);
  useEffect(() => {
    let alive = true;
    documentsApi.definitions(identity)
      .then((raw) => { if (alive) setDefinitions(normalizeDefinitions(raw)); })
      .catch(() => { if (alive) setDefinitions([]); });
    return () => { alive = false; };
  }, [identity]);
  return definitions;
}

function DefinitionChecks({ definitions, selected, onChange, label }: {
  definitions: DocumentDefinition[];
  selected: string[];
  onChange: (keys: string[]) => void;
  label: string;
}) {
  if (definitions.length === 0) return null;
  return (
    <div className="field">
      <label>{label}</label>
      <div className="builder-check-grid">
        {definitions.map((def) => (
          <CheckboxField key={def.key} className="builder-check" label={def.name} checked={selected.includes(def.key)} aria-label={`${label}: ${def.name}`} onChange={(event) => onChange(event.target.checked
                ? [...selected, def.key]
                : selected.filter((key) => key !== def.key))} />
        ))}
      </div>
    </div>
  );
}

/** DOC-06 file field config: multi/min/max/extensions/size/preview/
 *  autoupload/delete/content models. Short labels, grouped. */
function AttachmentPropertyEditor({ identity, component, onPatch }: {
  identity: Identity;
  component: FormComponent;
  onPatch: (patch: Partial<FormComponent>) => void;
}) {
  const definitions = useDocumentDefinitions(identity);
  const config = attachmentConfig(component);
  const [extensionsText, setExtensionsText] = useState(
    () => config.validExtensions.join(', '));
  useEffect(() => {
    setExtensionsText(attachmentConfig(component).validExtensions.join(', '));
    // Reset only when switching component.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [component.id]);
  const numberPatch = (field: 'minFiles' | 'maxFiles') =>
    (event: React.ChangeEvent<HTMLInputElement>) => onPatch({
      [field]: event.target.value ? Number(event.target.value) : undefined,
    });
  return (
    <div data-testid="attachment-props">
      <div className="builder-check-grid" style={{ marginBottom: 8 }}>
        <CheckboxField className="builder-check" label={tr('formBuilder.multipleFiles')} checked={config.multiple} aria-label={tr('formBuilder.multipleFiles')} onChange={(event) => onPatch({
              multiple: event.target.checked || undefined,
              maxFiles: event.target.checked ? component.maxFiles : undefined,
              minFiles: event.target.checked ? component.minFiles
                : (component.minFiles && component.minFiles > 1
                  ? 1 : component.minFiles),
            })} />
        <CheckboxField className="builder-check" label={tr('formBuilder.uploadNow')} checked={config.autoupload} aria-label={tr('formBuilder.uploadNow')} onChange={(event) => onPatch({
              autoupload: event.target.checked ? undefined : false,
            })} />
        <CheckboxField className="builder-check" label={tr('common.documentType')} checked={config.hasContentModel} aria-label={tr('common.documentType')} onChange={(event) => onPatch(event.target.checked
              ? { hasContentModel: true }
              : {
                  hasContentModel: undefined,
                  requireContentModel: undefined,
                  allowedContentModels: undefined,
                })} />
        {config.hasContentModel && (
          <CheckboxField className="builder-check" label={tr('formBuilder.requiredType')} checked={config.requireContentModel} aria-label={tr('formBuilder.requiredType')} onChange={(event) => onPatch({
                requireContentModel: event.target.checked || undefined,
                hasContentModel: true,
              })} />
        )}
      </div>
      <div className="grid-2">
        <div className="field">
          <label htmlFor="prop-minfiles">{tr('formBuilder.min')}</label>
          <TextField id="prop-minfiles" type="number" min={0} max={100}
            value={component.minFiles ?? ''}
            onChange={numberPatch('minFiles')}  />
        </div>
        <div className="field">
          <label htmlFor="prop-maxfiles">{tr('common.max')}</label>
          <TextField id="prop-maxfiles" type="number" min={1} max={100}
            placeholder={config.multiple ? '∞' : '1'}
            value={component.maxFiles ?? ''}
            onChange={numberPatch('maxFiles')}  />
        </div>
        <div className="field">
          <label htmlFor="prop-extensions">{tr('formBuilder.fileExtension')}</label>
          <TextField id="prop-extensions" value={extensionsText}
            placeholder={tr('formBuilder.pdfPng')}
            onChange={(event) => {
              setExtensionsText(event.target.value);
              const extensions = parseExtensionsInput(event.target.value);
              onPatch({
                validExtensions: extensions.length > 0 ? extensions : undefined,
                accept: extensions.length > 0
                  ? extensions.map((ext) => `.${ext}`).join(',')
                  : undefined,
              });
            }}  />
        </div>
        <div className="field">
          <label htmlFor="prop-maxsize">{tr('formBuilder.maxMB')}</label>
          <TextField id="prop-maxsize" type="number" min={0} step="0.5"
            value={component.maxSize
              ? Math.round(component.maxSize / 100000) / 10 : ''}
            onChange={(event) => onPatch({
              maxSize: event.target.value
                ? Math.round(Number(event.target.value) * 1_000_000)
                : undefined,
            })}  />
        </div>
        <div className="field">
          <label htmlFor="prop-preview">{tr('common.preview')}</label>
          <SelectField id="prop-preview" value={config.previewType}
            onChange={(event) => onPatch({
              previewType: event.target.value as AttachmentPreviewType,
            })}>
            {ATTACHMENT_PREVIEW_TYPES.map((type) => (
              <option key={type} value={type}>{type}</option>
            ))}
          </SelectField>
        </div>
        <div className="field">
          <label htmlFor="prop-allowdelete">{tr('form.clear')}</label>
          <SelectField id="prop-allowdelete" value={config.allowDelete}
            onChange={(event) => onPatch({
              allowDelete: event.target.value as AttachmentAllowDelete,
            })}>
            {ATTACHMENT_ALLOW_DELETE.map((policy) => (
              <option key={policy} value={policy}>{policy}</option>
            ))}
          </SelectField>
        </div>
      </div>
      {config.hasContentModel && (
        <DefinitionChecks
          label={tr('formBuilder.allowedTypes')}
          definitions={definitions}
          selected={config.allowedContentModels}
          onChange={(keys) => onPatch({
            allowedContentModels: keys.length > 0 ? keys : undefined,
            hasContentModel: true,
          })} />
      )}
    </div>
  );
}

/** DOC-06 documentGallery content query + preview + open behaviour. */
function GalleryPropertyEditor({ identity, component, onPatch }: {
  identity: Identity;
  component: FormComponent;
  onPatch: (patch: Partial<FormComponent>) => void;
}) {
  const definitions = useDocumentDefinitions(identity);
  const query = component.contentQuery ?? {};
  const patchQuery = (patch: Partial<NonNullable<
    FormComponent['contentQuery']>>) => {
    const next = { ...query, ...patch };
    const empty = !next.scopeType && !next.scopeId?.trim()
      && !next.definitionKeys?.length && !next.nameLike?.trim()
      && !next.mimeType?.trim();
    onPatch({ contentQuery: empty ? undefined : next });
  };
  return (
    <div data-testid="gallery-props">
      <div className="grid-2">
        <div className="field">
          <label htmlFor="prop-gallery-scope">{tr('common.scope')}</label>
          <SelectField id="prop-gallery-scope" value={query.scopeType ?? ''}
            onChange={(event) => patchQuery({
              scopeType: (event.target.value || undefined) as
                GalleryScopeType | undefined,
            })}>
            <option value="">—</option>
            <option value="task">{tr('common.task')}</option>
            <option value="cmmn">{tr('common.case')}</option>
            <option value="bpmn">{tr('common.process')}</option>
            <option value="user">{tr('common.user')}</option>
          </SelectField>
        </div>
        <div className="field">
          <label htmlFor="prop-gallery-scopeid">{tr('formBuilder.scopeID')}</label>
          <TextField id="prop-gallery-scopeid" value={query.scopeId ?? ''}
            placeholder={tr('formBuilder.caseInstanceId')}
            onChange={(event) => patchQuery({
              scopeId: event.target.value || undefined,
            })}  />
        </div>
        <div className="field">
          <label htmlFor="prop-gallery-name">{tr('formBuilder.nameContains')}</label>
          <TextField id="prop-gallery-name" value={query.nameLike ?? ''}
            onChange={(event) => patchQuery({
              nameLike: event.target.value || undefined,
            })}  />
        </div>
        <div className="field">
          <label htmlFor="prop-gallery-mime">
            {tr('formBuilder.fileType')}</label>
          <SelectField id="prop-gallery-mime" value={query.mimeType ?? ''}
            onChange={(event) => patchQuery({
              mimeType: event.target.value || undefined,
            })}>
            <option value="">{tr('formBuilder.fileTypeAll')}</option>
            <option value="application/pdf">
              {tr('formBuilder.fileTypePdf')}</option>
            <option value="image/">
              {tr('formBuilder.fileTypeImage')}</option>
            <option value="application/msword">
              {tr('formBuilder.fileTypeWord')}</option>
            <option value="application/vnd.ms-excel">
              {tr('formBuilder.fileTypeExcel')}</option>
            {query.mimeType && !['application/pdf', 'image/',
              'application/msword', 'application/vnd.ms-excel']
              .includes(query.mimeType) ? (
              <option value={query.mimeType}>{query.mimeType}</option>
            ) : null}
          </SelectField>
        </div>
        <div className="field">
          <label htmlFor="prop-gallery-preview">{tr('common.preview')}</label>
          <SelectField id="prop-gallery-preview"
            value={attachmentConfig(component).previewType}
            onChange={(event) => onPatch({
              previewType: event.target.value as AttachmentPreviewType,
            })}>
            {ATTACHMENT_PREVIEW_TYPES.map((type) => (
              <option key={type} value={type}>{type}</option>
            ))}
          </SelectField>
        </div>
        <div className="field">
          <label htmlFor="prop-gallery-maxrows">{tr('formBuilder.maxRows')}</label>
          <TextField id="prop-gallery-maxrows" type="number" min={1}
            value={component.maxRows ?? ''}
            onChange={(event) => onPatch({
              maxRows: event.target.value
                ? Number(event.target.value) : undefined,
            })}  />
        </div>
      </div>
      <CheckboxField className="builder-check builder-check-mb8" label={tr('formBuilder.openDocument')} checked={component.openDocument !== false} aria-label={tr('formBuilder.openDocument')} onChange={(event) => onPatch({
            openDocument: event.target.checked ? undefined : false,
          })} />
      <div className="grid-2" data-testid="gallery-enhance-props">
        <div className="field">
          <label htmlFor="prop-gallery-layout">
            {tr('formBuilder.galleryLayout')}</label>
          <SelectField id="prop-gallery-layout"
            value={component.documentGallery?.layout ?? 'grid'}
            onChange={(event) => onPatch({
              documentGallery: {
                ...component.documentGallery,
                layout: event.target.value as 'grid' | 'list',
              },
            })}>
            <option value="grid">{tr('formBuilder.galleryGrid')}</option>
            <option value="list">{tr('formBuilder.galleryList')}</option>
          </SelectField>
        </div>
        <div className="field">
          <label htmlFor="prop-gallery-pagesize">
            {tr('formBuilder.galleryPageSize')}</label>
          <TextField id="prop-gallery-pagesize" type="number" min={1}
            value={component.documentGallery?.pageSize ?? ''}
            placeholder="12"
            onChange={(event) => onPatch({
              documentGallery: {
                ...component.documentGallery,
                pageSize: event.target.value
                  ? Number(event.target.value) : undefined,
              },
            })} />
        </div>
      </div>
      <CheckboxField className="builder-check builder-check-mb8"
        label={tr('formBuilder.galleryFilterByType')}
        checked={component.documentGallery?.filterByType !== false}
        onChange={(event) => onPatch({
          documentGallery: {
            ...component.documentGallery,
            filterByType: event.target.checked,
          },
        })} />
      <CheckboxField className="builder-check builder-check-mb8"
        label={tr('formBuilder.gallerySearch')}
        checked={component.documentGallery?.search !== false}
        onChange={(event) => onPatch({
          documentGallery: {
            ...component.documentGallery,
            search: event.target.checked,
          },
        })} />
      <CheckboxField className="builder-check builder-check-mb8"
        label={tr('formBuilder.galleryLightbox')}
        checked={component.documentGallery?.lightbox !== false}
        onChange={(event) => onPatch({
          documentGallery: {
            ...component.documentGallery,
            lightbox: event.target.checked,
          },
        })} />
      <DefinitionChecks
        label={tr('common.documentType')}
        definitions={definitions}
        selected={query.definitionKeys ?? []}
        onChange={(keys) => patchQuery({
          definitionKeys: keys.length > 0 ? keys : undefined,
        })} />
    </div>
  );
}

/** Thuộc tính tối thiểu cho 12 component parity mới. */
function ParityPropertyEditor({ identity, component, onPatch }: {
  identity: Identity;
  component: FormComponent;
  onPatch: (patch: Partial<FormComponent>) => void;
}) {
  const type = component.type;
  const isList = type === 'taskList' || type === 'processList'
    || type === 'caseList' || type === 'queryTable' || type === 'masterDetail'
    || type === 'dataObjectTable' || type === 'serviceModelTable';
  if (!isList && type !== 'documentGallery' && type !== 'pdfViewer'
    && type !== 'blankSpace' && type !== 'textList' && type !== 'iframe'
    && type !== 'groupOfPeople' && type !== 'link'
    && type !== 'createInstanceButton' && type !== 'userEventListenerButton'
    && type !== 'expressionButton' && type !== 'serviceButton'
    && type !== 'attachmentList' && type !== 'imageGallery'
    && type !== 'list' && type !== 'person' && type !== 'work-action'
    && type !== 'dataObjectSelect' && type !== 'serviceModelSelect') {
    return null;
  }
  const query = component.query
    ?? { source: 'dataObject' as const, definitionKey: '', filters: [] };
  return (
    <div>
      {type === 'taskList' && (
        <span className="builder-check-row"><CheckboxField className="builder-check builder-check-mb12" label={tr('formBuilder.myTasks')} checked={Boolean(component.mineOnly)} onChange={(event) => onPatch({
              mineOnly: event.target.checked || undefined,
            })} /> <Hint text={tr('formBuilder.hintMineOnly')} /></span>
      )}
      {isList && (
        <div className="field">
          <label htmlFor="prop-maxrows">{tr('formBuilder.maxRows')}
            <Hint text={type === 'queryTable' || type === 'dataObjectTable'
              ? tr('formBuilder.hintMaxRowsPerPage')
              : tr('formBuilder.hintMaxRows')} />
          </label>
          <TextField id="prop-maxrows" type="number" min={1}
            value={component.maxRows ?? ''}
            onChange={(event) => onPatch({
              maxRows: event.target.value
                ? Number(event.target.value) : undefined,
            })}  />
        </div>
      )}
      {type === 'queryTable' && (
        <div className="field">
          <label htmlFor="prop-query-source">{tr('common.source')} <Hint text={tr('formBuilder.hintQuerySource')} /></label>
          <SelectField id="prop-query-source" value={query.source}
            onChange={(event) => onPatch({
              query: {
                ...query,
                source: event.target.value as typeof query.source,
              },
            })}>
            <option value="dataObject">{tr('common.dataObject')}</option>
        <option value="dictionary">{tr('formBuilder.dictionary')}</option>
        <option value="record">{tr('formBuilder.recordType')}</option>
            <option value="processVariables">{tr('common.variables')}</option>
          </SelectField>
          <div className="field" style={{ marginTop: 8 }}>
            <label htmlFor="prop-query-key">{tr('common.definitionKey')}</label>
            <TextField id="prop-query-key" value={query.definitionKey ?? ''}
              placeholder={tr('formBuilder.vdDefinitionKey')}
              onChange={(event) => onPatch({
                query: { ...query, definitionKey: event.target.value },
              })}  />
          </div>
          <label>{tr('common.filter')} <Hint text={tr('formBuilder.hintQueryFilter')} /></label>
          {query.filters.map((filter, index) => (
            <div key={index} className="builder-option" style={{ marginTop: 6 }}>
              <TextField aria-label={tr('formBuilder.filterField')} placeholder="field"
                value={filter.field}
                onChange={(event) => onPatch({
                  query: {
                    ...query,
                    filters: query.filters.map((f, i) => i === index
                      ? { ...f, field: event.target.value } : f),
                  },
                })}  />
              <TextField aria-label={tr('formBuilder.filterOperator')} placeholder="eq"
                value={filter.operator}
                onChange={(event) => onPatch({
                  query: {
                    ...query,
                    filters: query.filters.map((f, i) => i === index
                      ? { ...f, operator: event.target.value } : f),
                  },
                })}  />
              <TextField aria-label={tr('common.filterValue')} placeholder="value"
                value={String(filter.value ?? '')}
                onChange={(event) => onPatch({
                  query: {
                    ...query,
                    filters: query.filters.map((f, i) => i === index
                      ? { ...f, value: coerceFilterValue(event.target.value) }
                      : f),
                  },
                })}  />
              <DsIconBtn label={tr('formBuilder.deleteFilter')} danger onClick={() => onPatch({
                  query: {
                    ...query,
                    filters: query.filters.filter((_, i) => i !== index),
                  },
                })} icon={<DeleteOutlined />} dataIcon="trash" />
            </div>
          ))}
          <DsIconBtn label={tr('formBuilder.addFilter')} onClick={() => onPatch({
              query: {
                ...query,
                filters: [...query.filters,
                  { field: '', operator: 'eq', value: '' }],
              },
            })} icon={<PlusOutlined />} dataIcon="plus" />
        </div>
      )}
      {type === 'documentGallery' && (
        <GalleryPropertyEditor identity={identity}
          component={component} onPatch={onPatch} />
      )}
      {(type === 'documentGallery' || type === 'pdfViewer'
        || type === 'attachmentList' || type === 'imageGallery') && (
        <div className="field">
          <label htmlFor="prop-fileids">{tr('formBuilder.fileIDs')}
            <Hint text={type === 'pdfViewer'
              ? tr('formBuilder.takeTheFirstElement') : tr('formBuilder.oneIdPerLineItem')} />
          </label>
          <TextAreaField id="prop-fileids" rows={3}
            style={{ width: '100%', fontFamily: 'monospace', fontSize: 12 }}
            value={(component.fileIds ?? []).join('\n')}
            placeholder={tr('formBuilder.oneIdPerLineItem')}
            onChange={(event) => onPatch({
              fileIds: event.target.value
                .split(/[\n,]/).map((id) => id.trim()).filter(Boolean),
            })}  />
          <Hint text={tr('formBuilder.orLeaveBlankAndBindVariableFile')} />
        </div>
      )}
      {(type === 'blankSpace' || type === 'iframe' || type === 'pdfViewer'
        || type === 'documentGallery' || type === 'imageGallery') && (
        <div className="field">
          <label htmlFor="prop-height">{tr('formBuilder.heightPx')}
            {type === 'documentGallery' || type === 'imageGallery'
              ? <Hint text={tr('formBuilder.thumbnailSize')} /> : null}
          </label>
          <TextField id="prop-height" type="number" min={0}
            value={component.height ?? ''}
            onChange={(event) => onPatch({
              height: event.target.value
                ? Number(event.target.value) : undefined,
            })}  />
        </div>
      )}
      {type === 'pdfViewer' && (
        <div className="grid-2" data-testid="pdf-props">
          <CheckboxField className="builder-check"
            label={tr('formBuilder.pdfToolbar')}
            checked={component.pdfToolbar !== false}
            aria-label={tr('formBuilder.pdfToolbar')}
            onChange={(event) => onPatch({
              pdfToolbar: event.target.checked ? undefined : false,
            })} />
          <div className="field">
            <label htmlFor="prop-pdf-page">
              {tr('formBuilder.pdfInitialPage')}</label>
            <TextField id="prop-pdf-page" type="number" min={1} max={10000}
              value={component.pdfInitialPage ?? ''}
              placeholder="1"
              onChange={(event) => onPatch({
                pdfInitialPage: event.target.value
                  ? Number(event.target.value) : undefined,
              })}  />
          </div>
        </div>
      )}
      {type === 'imageGallery' && (
        <div className="grid-2" data-testid="image-props">
          <div className="field">
            <label htmlFor="prop-image-fit">
              {tr('formBuilder.imageFit')}</label>
            <SelectField id="prop-image-fit"
              value={component.imageFit ?? 'cover'}
              onChange={(event) => onPatch({
                imageFit: event.target.value === 'contain'
                  ? 'contain' : undefined,
              })}>
              <option value="cover">{tr('formBuilder.imageFitCover')}</option>
              <option value="contain">
                {tr('formBuilder.imageFitContain')}</option>
            </SelectField>
          </div>
          <CheckboxField className="builder-check"
            label={tr('formBuilder.previewable')}
            checked={component.previewable !== false}
            aria-label={tr('formBuilder.previewable')}
            onChange={(event) => onPatch({
              previewable: event.target.checked ? undefined : false,
            })} />
        </div>
      )}
      {(type === 'textList' || type === 'list') && (
        <div className="field">
          <label>{tr('common.items')}</label>
          {(component.items ?? []).map((item, index) => (
            <div key={index} className="builder-option" style={{ marginTop: 6 }}>
              <TextField aria-label={tr('formBuilder.vITextLine')} placeholder="VI"
                value={localizedValue(item, 'vi')}
                onChange={(event) => onPatch({
                  items: (component.items ?? []).map((it, i) => i === index
                    ? withLocalizedValue(it, 'vi', event.target.value) : it),
                })}  />
              <TextField aria-label={tr('formBuilder.eNTextLine')} placeholder="EN"
                value={localizedValue(item, 'en')}
                onChange={(event) => onPatch({
                  items: (component.items ?? []).map((it, i) => i === index
                    ? withLocalizedValue(it, 'en', event.target.value) : it),
                })}  />
              <DsIconBtn label={tr('form.removeRow98b8')} danger onClick={() => onPatch({
                  items: (component.items ?? []).filter((_, i) => i !== index),
                })} icon={<DeleteOutlined />} dataIcon="trash" />
            </div>
          ))}
          <DsIconBtn label={tr('common.addRow')} onClick={() => onPatch({
              items: [...(component.items ?? []),
                { vi: 'Dòng mới', en: 'New item' }],
            })} icon={<PlusOutlined />} dataIcon="plus" />
        </div>
      )}
      {type === 'link' && (
        <div className="field">
          <label htmlFor="prop-href">{tr('formBuilder.href')} <Hint text={tr('formBuilder.onlyHttpHttpsMailtoTelOrA')} /></label>
          <TextField id="prop-href" value={component.href ?? ''}
            placeholder={tr('formBuilder.httpsOrPathVariable')}
            onChange={(event) => onPatch({
              href: event.target.value || undefined,
            })}  />
        </div>
      )}
      {type === 'createInstanceButton' && (
        <>
          <div className="field">
            <label htmlFor="prop-instance-kind">{tr('common.kind')} <Hint text={tr('formBuilder.hintInstanceKind')} /></label>
            <SelectField id="prop-instance-kind"
              value={component.instanceKind ?? 'process'}
              onChange={(event) => onPatch({
                instanceKind: event.target.value as
                  FormComponent['instanceKind'],
              })}>
              <option value="process">{tr('common.process')}</option>
              <option value="case">{tr('common.case')}</option>
            </SelectField>
          </div>
          <div className="field">
            <label htmlFor="prop-definition-key">{tr('common.definitionKey')}
              <Hint text={tr('formBuilder.processCaseToCreatePOSTApiForms')} />
            </label>
            <TextField id="prop-definition-key"
              value={component.definitionKey ?? ''}
              placeholder={tr('formBuilder.vdDefinitionKey')}
              onChange={(event) => onPatch({
                definitionKey: event.target.value,
              })}  />
          </div>
        </>
      )}
      {type === 'work-action' && (
        <WorkActionProps identity={identity} component={component}
          onPatch={onPatch} />
      )}
      {type === 'userEventListenerButton' && (
        <>
          <div className="field">
            <label htmlFor="prop-plan-item">{tr('formBuilder.planItemID')}</label>
            <TextField id="prop-plan-item"
              value={component.planItemDefinitionId ?? ''}
              placeholder={tr('formBuilder.vdPlanItem')}
              onChange={(event) => onPatch({
                planItemDefinitionId: event.target.value,
              })}  />
          </div>
          <div className="field">
            <label htmlFor="prop-case-var">{tr('formBuilder.caseVariable')}
              <Hint text={tr('formBuilder.caseInstanceIdVariableVariableHoldingTheCaseInstance')} />
            </label>
            <TextField id="prop-case-var"
              value={component.caseInstanceIdVariable ?? ''}
              placeholder={tr('formBuilder.vdCaseVariable')}
              onChange={(event) => onPatch({
                caseInstanceIdVariable: event.target.value || undefined,
              })}  />
          </div>
        </>
      )}
      {type === 'expressionButton' && (
        <div className="field">
          <label htmlFor="prop-expression">{tr('common.expression')}</label>
          <TextAreaField id="prop-expression" rows={3}
            style={{ width: '100%', fontFamily: 'monospace', fontSize: 12 }}
            value={component.expression ?? ''}
            placeholder={"status = 'done'; amount = 100"}
            onChange={(event) => onPatch({
              expression: event.target.value,
            })}  />
          <Hint text={tr('formBuilder.assignVariableSafeExpressionLikeActionButton')} />
        </div>
      )}
      {type === 'dataObjectTable' && (
        <div className="field">
          <label htmlFor="prop-do-table-key">{tr('common.definitionKey')}</label>
          <TextField id="prop-do-table-key"
            value={component.definitionKey ?? query.definitionKey ?? ''}
            placeholder={tr('formBuilder.vdDefinitionKey')}
            onChange={(event) => onPatch({
              definitionKey: event.target.value,
              query: {
                source: 'dataObject',
                definitionKey: event.target.value,
                filters: query.filters,
              },
            })}  />
          <Hint text={tr('formBuilder.pOSTApiFormsQueryTableSourceDataObject')} />
        </div>
      )}
      {type === 'serviceButton' && (
        <div className="field"><label>{tr('common.service')}
          <Hint text={tr('formBuilder.viaTheServiceRegistryDatasourceBelowServiceKeyOperat')} />
        </label></div>
      )}
      {type === 'serviceModelTable' && (
        <Hint text={tr('formBuilder.tableFromTheItemsOfTheService')} />
      )}
      {type === 'list' && (
        <Hint text={tr('formBuilder.prefersTheArrayInVariableThenThe')} />
      )}
      {type === 'person' && (
        <Hint text={tr('formBuilder.selectAUserFromApiIdentityUsers')} />
      )}
      {type === 'dataObjectSelect' && (
        <Hint text={tr('formBuilder.selectADataObjectRecordViaThe')} />
      )}
      {type === 'serviceModelSelect' && (
        <Hint text={tr('formBuilder.selectAnItemFromTheServiceRegistry')} />
      )}
      {type === 'attachmentList' && (
        <Hint text={tr('formBuilder.downloadableFileListFromTheFileIDs')} />
      )}
      {type === 'imageGallery' && (
        <Hint text={tr('formBuilder.imagesFromFileIDsVariableFileOr')} />
      )}
      {type === 'groupOfPeople' && (
        <Hint text={tr('formBuilder.selectMultipleGroupsFromApiIdentityGroups')} />
      )}
      {type === 'masterDetail' && (
        <Hint text={tr('formBuilder.masterListComesFromTheDatasourceBelow')} />
      )}
      {isList && <ColumnsEditor component={component} onPatch={onPatch} />}
    </div>
  );
}



/** Thuộc tính lát B P0: gridData/master-detail splitter/property
 *  grid/splitter. Nguồn dữ liệu chi tiết ở tab Nguồn dữ liệu. */
function SplitterConfigEditor({ config, onChange }: {
  config: SplitterConfig | undefined;
  onChange: (next: SplitterConfig) => void;
}) {
  const current: SplitterConfig = config ?? {};
  const patch = (next: Partial<SplitterConfig>) =>
    onChange({ ...current, ...next });
  return (
    <div className="grid-2">
      <div className="field">
        <label>{tr('formBuilder.orientation')}</label>
        <SelectField value={current.orientation ?? 'horizontal'}
          onChange={(event) => patch({
            orientation: event.target.value as SplitterConfig['orientation'],
          })}>
          <option value="horizontal">{tr('formBuilder.horizontal')}</option>
          <option value="vertical">{tr('formBuilder.vertical')}</option>
        </SelectField>
      </div>
      <div className="field">
        <label>{tr('formBuilder.paneSize')}</label>
        <TextField type="number" min={5} max={95}
          value={current.sizes?.[0] ?? 50}
          onChange={(event) => {
            const first = Number(event.target.value) || 50;
            patch({ sizes: [first, 100 - first] });
          }} />
      </div>
      <div className="field">
        <label>{tr('formBuilder.paneMinSize')}</label>
        <TextField type="number" min={5} max={45}
          value={current.minSizes?.[0] ?? 20}
          onChange={(event) => {
            const min = Number(event.target.value) || 20;
            patch({ minSizes: [min, min] });
          }} />
      </div>
      <div className="field">
        <label>{tr('formBuilder.paneHeight')}</label>
        <TextField type="number" min={160} max={1200}
          value={current.height ?? 420}
          onChange={(event) => patch({
            height: Number(event.target.value) || 420,
          })} />
      </div>
      <CheckboxField className="builder-check"
        label={tr('formBuilder.collapsiblePane')}
        checked={Boolean(current.collapsible?.[0])}
        onChange={(event) => patch({
          collapsible: [event.target.checked, event.target.checked],
        })} />
    </div>
  );
}

function P0GridPropertyEditor({ component, onPatch }: {
  component: FormComponent;
  onPatch: (patch: Partial<FormComponent>) => void;
}) {
  const type = component.type;
  if (type !== 'gridData' && type !== 'propertyGrid'
    && type !== 'splitter' && type !== 'masterDetail') {
    return null;
  }
  const query = component.query
    ?? { source: 'dataObject' as const, definitionKey: '', filters: [] };
  const fields = component.propertyGrid?.fields ?? [];
  const setFields = (next: PropertyField[]) => onPatch({
    propertyGrid: { ...component.propertyGrid, fields: next },
  });
  return (
    <div>
      <Hint text={type === 'gridData'
        ? tr('formBuilder.gridDataHint')
        : type === 'propertyGrid'
          ? tr('formBuilder.propertyGridHint')
          : type === 'splitter'
            ? tr('formBuilder.splitterHint')
            : tr('formBuilder.masterDetailSplitterHint')} />
      {(type === 'gridData' || type === 'masterDetail') && (
        <>
          <div className="grid-2">
            <div className="field">
              <label>{tr('common.source')}</label>
              <SelectField value={query.source}
                onChange={(event) => onPatch({
                  query: {
                    ...query,
                    source: event.target.value as typeof query.source,
                  },
                })}>
                <option value="dataObject">{tr('common.dataObject')}</option>
                <option value="processVariables">{tr('common.variables')}</option>
              </SelectField>
            </div>
            <div className="field">
              <label>{tr('common.definitionKey')}</label>
              <TextField value={query.definitionKey ?? ''}
                placeholder={tr('formBuilder.vdDefinitionKey')}
                onChange={(event) => onPatch({
                  query: { ...query, definitionKey: event.target.value },
                })} />
            </div>
            <div className="field">
              <label>{tr('formBuilder.rowKeyField')}</label>
              <TextField
                value={type === 'gridData'
                  ? component.gridData?.rowKeyField ?? 'id'
                  : component.masterDetail?.rowKeyField ?? 'id'}
                onChange={(event) => (type === 'gridData'
                  ? onPatch({
                    gridData: {
                      ...component.gridData,
                      rowKeyField: event.target.value,
                    },
                  })
                  : onPatch({
                    masterDetail: {
                      ...component.masterDetail,
                      rowKeyField: event.target.value,
                    },
                  }))} />
            </div>
            <div className="field">
              <label>{tr('formBuilder.searchFields')}</label>
              <TextField
                value={((type === 'gridData'
                  ? component.gridData?.searchFields
                  : component.masterDetail?.searchFields) ?? []).join(', ')}
                onChange={(event) => {
                  const searchFields = event.target.value
                    .split(',').map((item) => item.trim()).filter(Boolean);
                  if (type === 'gridData') {
                    onPatch({
                      gridData: { ...component.gridData, searchFields },
                    });
                  } else {
                    onPatch({
                      masterDetail: {
                        ...component.masterDetail, searchFields,
                      },
                    });
                  }
                }} />
            </div>
            <div className="field">
              <label>{tr('formBuilder.pageSize')}</label>
              <TextField type="number" min={1} max={200}
                value={component.pageSize ?? 10}
                onChange={(event) => onPatch({
                  pageSize: Number(event.target.value) || 10,
                })} />
            </div>
            {type === 'gridData' && (
              <div className="field">
                <label>{tr('formBuilder.selectable')}</label>
                <SelectField value={component.selectable ?? component.gridData?.selectable ?? 'single'}
                  onChange={(event) => onPatch({
                    selectable: event.target.value as
                      FormComponent['selectable'],
                  })}>
                  <option value="none">{tr('formBuilder.selectNone')}</option>
                  <option value="single">{tr('formBuilder.selectSingle')}</option>
                  <option value="multiple">{tr('formBuilder.selectMultiple')}</option>
                </SelectField>
              </div>
            )}
          </div>
          {type === 'gridData' && (
            <div className="grid-2">
              <CheckboxField className="builder-check"
                label={tr('formBuilder.gridEditing')}
                checked={Boolean(component.gridData?.editing?.enabled)}
                onChange={(event) => onPatch({
                  gridData: { ...component.gridData,
                    editing: { ...component.gridData?.editing,
                      enabled: event.target.checked } },
                })} />
              <CheckboxField className="builder-check"
                label={tr('formBuilder.gridServerAnalysis')}
                checked={component.gridData?.serverAnalysis !== false}
                onChange={(event) => onPatch({
                  gridData: { ...component.gridData,
                    serverAnalysis: event.target.checked },
                })} />
              <CheckboxField className="builder-check"
                label={tr('formBuilder.gridInfiniteScroll')}
                checked={Boolean(component.gridData?.infiniteScroll)}
                onChange={(event) => onPatch({
                  gridData: { ...component.gridData,
                    infiniteScroll: event.target.checked },
                })} />
              <div className="field">
                <label>{tr('formBuilder.gridEditingColumns')}</label>
                <TextField
                  value={(component.gridData?.editing?.columns ?? [])
                    .join(', ')}
                  onChange={(event) => {
                    const columns = event.target.value.split(',')
                      .map((item) => item.trim()).filter(Boolean);
                    onPatch({ gridData: { ...component.gridData,
                      editing: { ...component.gridData?.editing,
                        columns: columns.length ? columns : undefined } } });
                  }} />
              </div>
              <div className="field">
                <label>{tr('formBuilder.gridTreeParentField')}</label>
                <TextField
                  value={component.gridData?.treeParentField ?? ''}
                  placeholder="parentId"
                  onChange={(event) => onPatch({
                    gridData: { ...component.gridData,
                      treeParentField: event.target.value || undefined },
                  })} />
              </div>
            </div>
          )}
          {type === 'masterDetail' && (
            <div className="grid-2">
              <div className="field">
                <label>{tr('formBuilder.masterDetailKey')}</label>
                <TextField
                  value={component.masterDetail?.detailDefinitionKey ?? ''}
                  onChange={(event) => onPatch({
                    masterDetail: { ...component.masterDetail,
                      detailDefinitionKey: event.target.value || undefined },
                  })} />
              </div>
              <div className="field">
                <label>{tr('formBuilder.masterDetailParentField')}</label>
                <TextField
                  value={component.masterDetail?.detailParentField ?? ''}
                  placeholder="orderId"
                  onChange={(event) => onPatch({
                    masterDetail: { ...component.masterDetail,
                      detailParentField: event.target.value || undefined },
                  })} />
              </div>
            </div>
          )}
          <ColumnsEditor component={component} onPatch={onPatch} />
        </>
      )}
      {type === 'masterDetail' && (
        <SplitterConfigEditor
          config={component.masterDetail}
          onChange={(next) => onPatch({
            masterDetail: { ...component.masterDetail, ...next },
          })} />
      )}
      {type === 'splitter' && (
        <SplitterConfigEditor
          config={component.splitter}
          onChange={(next) => onPatch({ splitter: next })} />
      )}
      {type === 'propertyGrid' && (
        <div>
          <div className="field">
            <label>{tr('formBuilder.propertyColumns')}</label>
            <SelectField value={String(component.propertyGrid?.columns ?? 1)}
              onChange={(event) => onPatch({
                propertyGrid: {
                  fields,
                  columns: Number(event.target.value) === 2 ? 2 : 1,
                },
              })}>
              <option value="1">1</option>
              <option value="2">2</option>
            </SelectField>
          </div>
          {fields.map((field, index) => (
            <div key={index} className="builder-option"
              style={{ marginTop: 6 }}>
              <TextField aria-label={tr('formBuilder.propertyFieldName')}
                placeholder="name" value={field.name}
                onChange={(event) => setFields(fields.map((item, i) =>
                  i === index
                    ? { ...item, name: event.target.value } : item))} />
              <TextField aria-label={tr('common.labelVI')}
                placeholder={tr('common.labelVI')}
                value={localizedValue(field.label, 'vi')}
                onChange={(event) => setFields(fields.map((item, i) =>
                  i === index ? {
                    ...item,
                    label: withLocalizedValue(
                      item.label, 'vi', event.target.value),
                  } : item))} />
              <SelectField
                aria-label={tr('formBuilder.propertyFieldType')}
                value={field.type ?? 'text'}
                onChange={(event) => setFields(fields.map((item, i) =>
                  i === index ? {
                    ...item,
                    type: event.target.value as PropertyFieldType,
                  } : item))}>
                {PROPERTY_FIELD_TYPES.map((fieldType) => (
                  <option key={fieldType} value={fieldType}>
                    {fieldType}
                  </option>
                ))}
              </SelectField>
              <TextField
                aria-label={tr('formBuilder.propertyFieldGroup')}
                placeholder={tr('formBuilder.propertyFieldGroup')}
                value={localizedValue(field.group, 'vi')}
                onChange={(event) => setFields(fields.map((item, i) =>
                  i === index ? {
                    ...item,
                    group: event.target.value
                      ? withLocalizedValue(
                        item.group, 'vi', event.target.value)
                      : undefined,
                  } : item))} />
              <CheckboxField className="builder-check"
                label={tr('common.required')}
                checked={Boolean(field.required)}
                onChange={(event) => setFields(fields.map((item, i) =>
                  i === index ? {
                    ...item,
                    required: event.target.checked || undefined,
                  } : item))} />
              <CheckboxField className="builder-check"
                label={tr('formBuilder.readOnly')}
                checked={Boolean(field.readOnly)}
                onChange={(event) => setFields(fields.map((item, i) =>
                  i === index ? {
                    ...item,
                    readOnly: event.target.checked || undefined,
                  } : item))} />
              <CheckboxField className="builder-check"
                label={tr('formBuilder.sensitive')}
                checked={Boolean(field.sensitive)}
                onChange={(event) => setFields(fields.map((item, i) =>
                  i === index ? {
                    ...item,
                    sensitive: event.target.checked || undefined,
                  } : item))} />
              <DsIconBtn label={tr('formBuilder.deletePropertyField')}
                danger
                onClick={() => setFields(
                  fields.filter((_, i) => i !== index))}
                icon={<DeleteOutlined />} dataIcon="trash" />
            </div>
          ))}
          <DsIconBtn label={tr('formBuilder.addPropertyField')}
            onClick={() => setFields([...fields, {
              name: `property${fields.length + 1}`,
              label: { vi: 'Thuộc tính mới', en: 'New property' },
              type: 'text',
            }])} icon={<PlusOutlined />} dataIcon="plus" />
        </div>
      )}
    </div>
  );
}

function DatasourceEditor({ identity, component, onPatch }: {
  identity: Identity;
  component: FormComponent;
  onPatch: (patch: Partial<FormComponent>) => void;
}) {
  const datasource = normalizeDatasource(component.datasource);
  const kind = datasource?.type ?? '';
  const setDatasource = (next: Datasource | undefined) => onPatch({ datasource: next });
  return (
    <div className="field">
      <label htmlFor="prop-ds-kind">{tr('formBuilder.datasource')}</label>
      <SelectField id="prop-ds-kind" value={kind}
        onChange={(event) => {
          const next = event.target.value;
          if (next === '') setDatasource(undefined);
          else if (next === 'static') {
            setDatasource(datasource?.type === 'static' ? datasource : {
              type: 'static',
              options: [{ label: { vi: 'Lựa chọn 1', en: 'Option 1' }, value: 'option1' }],
            });
          } else if (next === 'masterData') {
            setDatasource({ type: 'masterData', collectionKey: '' });
          } else if (next === 'dataObject') {
            setDatasource({ type: 'dataObject', definitionKey: '' });
          } else if (next === 'dictionary') {
            setDatasource({ type: 'dictionary', dictionaryKey: '', typeName: '' });
          } else if (next === 'record') {
            setDatasource({ type: 'record', typeKey: '' });
          } else if (next === 'registry') {
            setDatasource({ type: 'registry', sourceId: '', fields: [] });
          } else {
            setDatasource({ type: 'serviceRegistry', serviceKey: '', operationKey: '' });
          }
        }}>
        <option value="">{tr('common.no')}</option>
        <option value="static">{tr('formBuilder.static')}</option>
        <option value="masterData">{tr('common.masterData')}</option>
        <option value="dataObject">{tr('common.dataObject')}</option>
        <option value="serviceRegistry">{tr('common.service')}</option>
        <option value="registry">{tr('dataSource.registry')}</option>
      </SelectField>
      {datasource?.type === 'static' && (
        <div style={{ marginTop: 8 }}>
          {datasource.options.map((option, index) => (
            <div key={index} className="builder-option">
              <TextField aria-label={tr('formBuilder.optionLabelVI')} placeholder={tr('common.labelVI')}
                value={localizedValue(option.label, 'vi')}
                onChange={(event) => setDatasource({
                  type: 'static',
                  options: datasource.options.map((o, i) => i === index
                    ? { ...o, label: withLocalizedValue(o.label, 'vi', event.target.value) }
                    : o),
                })}  />
              <TextField aria-label={tr('formBuilder.optionLabelEN')} placeholder={tr('common.labelEN')}
                value={localizedValue(option.label, 'en')}
                onChange={(event) => setDatasource({
                  type: 'static',
                  options: datasource.options.map((o, i) => i === index
                    ? { ...o, label: withLocalizedValue(o.label, 'en', event.target.value) }
                    : o),
                })}  />
              <TextField aria-label={tr('formBuilder.optionValue')} placeholder="value" value={option.value}
                onChange={(event) => setDatasource({
                  type: 'static',
                  options: datasource.options.map((o, i) => i === index
                    ? { ...o, value: event.target.value } : o),
                })}  />
              <DsIconBtn label={tr('formBuilder.deleteOption')} danger onClick={() => setDatasource({
                  type: 'static',
                  options: datasource.options.filter((_, i) => i !== index),
                })} icon={<DeleteOutlined />} dataIcon="trash" />
            </div>
          ))}
          <DsIconBtn label={tr('formBuilder.addOption')} onClick={() => setDatasource({
              type: 'static',
              options: [...datasource.options, {
                label: { vi: 'Lựa chọn mới', en: 'New option' },
                value: `option${datasource.options.length + 1}`,
              }],
            })} icon={<PlusOutlined />} dataIcon="plus" />
        </div>
      )}
      {datasource?.type === 'masterData' && (
        <div style={{ marginTop: 8 }}>
          <div className="field">
            <label htmlFor="prop-ds-collection">{tr('formBuilder.collectionKey')}</label>
            <TextField id="prop-ds-collection" value={datasource.collectionKey}
              placeholder="businessTypes"
              onChange={(event) => setDatasource({
                ...datasource, collectionKey: event.target.value,
              })}  />
          </div>
          <DatasourceFieldMapping datasource={datasource} setDatasource={setDatasource} />
        </div>
      )}
      {datasource?.type === 'dataObject' && (
        <div style={{ marginTop: 8 }}>
          <div className="field">
            <label htmlFor="prop-ds-definition">{tr('common.definitionKey')}</label>
            <TextField id="prop-ds-definition" value={datasource.definitionKey}
              onChange={(event) => setDatasource({
                ...datasource, definitionKey: event.target.value,
              })}  />
          </div>
          <DatasourceFieldMapping datasource={datasource} setDatasource={setDatasource} />
        </div>
      )}
      {datasource?.type === 'dictionary' && (
        <div style={{ marginTop: 8 }}>
          <div className="field">
            <label htmlFor="prop-ds-dictionary">{tr('formBuilder.dictionaryKey')}</label>
            <TextField id="prop-ds-dictionary" value={datasource.dictionaryKey}
              onChange={(event) => setDatasource({
                ...datasource, dictionaryKey: event.target.value,
              })}  />
          </div>
          <div className="field">
            <label htmlFor="prop-ds-type-name">{tr('formBuilder.typeName')}</label>
            <TextField id="prop-ds-type-name" value={datasource.typeName}
              onChange={(event) => setDatasource({
                ...datasource, typeName: event.target.value,
              })}  />
          </div>
          <DatasourceFieldMapping datasource={datasource} setDatasource={setDatasource} />
        </div>
      )}
      {datasource?.type === 'record' && (
        <div style={{ marginTop: 8 }}>
          <div className="field">
            <label htmlFor="prop-ds-type-key">{tr('formBuilder.typeKey')}</label>
            <TextField id="prop-ds-type-key" value={datasource.typeKey}
              placeholder="product"
              onChange={(event) => setDatasource({
                ...datasource, typeKey: event.target.value,
              })}  />
          </div>
          <DatasourceFieldMapping datasource={datasource} setDatasource={setDatasource} />
        </div>
      )}
      {datasource?.type === 'registry' && (
        <div style={{ marginTop: 8 }}>
          <DataSourcePicker identity={identity}
            value={{
              sourceId: datasource.sourceId,
              fields: datasource.fields ?? [],
            }}
            onChange={(next) => setDatasource({
              ...datasource, sourceId: next.sourceId, fields: next.fields,
            })} />
          <DatasourceFieldMapping datasource={datasource}
            setDatasource={setDatasource} />
        </div>
      )}
      {datasource?.type === 'serviceRegistry' && (
        <div style={{ marginTop: 8 }}>
          <div className="field">
            <label htmlFor="prop-ds-service">{tr('formBuilder.serviceKey')}</label>
            <TextField id="prop-ds-service" value={datasource.serviceKey}
              onChange={(event) => setDatasource({
                ...datasource, serviceKey: event.target.value,
              })}  />
          </div>
          <div className="field">
            <label htmlFor="prop-ds-operation">{tr('formBuilder.operationKey')}</label>
            <TextField id="prop-ds-operation" value={datasource.operationKey}
              onChange={(event) => setDatasource({
                ...datasource, operationKey: event.target.value,
              })}  />
          </div>
          <DatasourceFieldMapping datasource={datasource} setDatasource={setDatasource} />
          <Hint text={tr('formBuilder.fixedParametersIfAnyAreEditedVia')} />
        </div>
      )}
    </div>
  );
}

function DatasourceFieldMapping({ datasource, setDatasource }: {
  datasource: Extract<Datasource,
    { type: 'masterData' | 'serviceRegistry' | 'dataObject'
      | 'dictionary' | 'record' | 'registry' }>;
  setDatasource: (next: Datasource) => void;
}) {
  return (
    <div className="grid-2">
      <div className="field">
        <label>{tr('formBuilder.labelField')}</label>
        <TextField value={datasource.labelField ?? ''} placeholder={tr('form.reset')}
          onChange={(event) => setDatasource({
            ...datasource, labelField: event.target.value || undefined,
          })}  />
      </div>
      <div className="field">
        <label>{tr('formBuilder.valueField')}</label>
        <TextField value={datasource.valueField ?? ''} placeholder={tr('form.reset')}
          onChange={(event) => setDatasource({
            ...datasource, valueField: event.target.value || undefined,
          })}  />
      </div>
      <div className="field">
        <label>{tr('formBuilder.searchFields')}</label>
        <TextField value={(datasource.searchFields ?? []).join(', ')}
          placeholder="code, name"
          onChange={(event) => setDatasource({
            ...datasource,
            searchFields: event.target.value.split(',')
              .map((f) => f.trim()).filter(Boolean).length
              ? event.target.value.split(',').map((f) => f.trim()).filter(Boolean)
              : undefined,
          })}  />
      </div>
      <div className="field">
        <label>{tr('formBuilder.fillMapping')}</label>
        <TextField
          value={Object.entries(datasource.fill ?? {})
            .map(([target, source]) => `${target}=${source}`).join(', ')}
          placeholder="productName=name, unit=unit, price=price"
          onChange={(event) => {
            const fill: Record<string, string> = {};
            for (const pair of event.target.value.split(',')) {
              const [target, source] = pair.split('=').map((x) => x?.trim());
              if (target && source) fill[target] = source;
            }
            setDatasource({
              ...datasource,
              fill: Object.keys(fill).length ? fill : undefined,
            });
          }}  />
      </div>
    </div>
  );
}

/** Cấu hình tab container doanh nghiệp: vị trí/kiểu/lazy/đóng-thêm. */
function TabsConfigEditor({ component, onPatch }: {
  component: FormComponent;
  onPatch: (patch: Partial<FormComponent>) => void;
}) {
  const config = component.tabConfig ?? {};
  const set = (patch: Partial<TabConfig>) =>
    onPatch({ tabConfig: { ...config, ...patch } });
  return (
    <div className="field">
      <div className="grid-2">
        <div className="field">
          <label htmlFor="prop-tab-position">{tr('formBuilder.tabPosition')}</label>
          <SelectField id="prop-tab-position" value={config.position ?? 'top'}
            onChange={(event) => set({
              position: event.target.value as TabConfig['position'],
            })}>
            <option value="top">top</option>
            <option value="bottom">bottom</option>
            <option value="left">left</option>
            <option value="right">right</option>
          </SelectField>
        </div>
        <div className="field">
          <label htmlFor="prop-tab-type">{tr('formBuilder.tabType')}</label>
          <SelectField id="prop-tab-type" value={config.type ?? 'line'}
            onChange={(event) => set({
              type: event.target.value as TabConfig['type'],
            })}>
            <option value="line">line</option>
            <option value="card">card</option>
            <option value="editable-card">editable-card</option>
          </SelectField>
        </div>
        <div className="field">
          <label htmlFor="prop-tab-default">{tr('formBuilder.tabDefaultKey')}</label>
          <TextField id="prop-tab-default" value={config.defaultTabKey ?? ''}
            onChange={(event) => set({
              defaultTabKey: event.target.value || undefined,
            })} />
        </div>
        <div className="field">
          <label htmlFor="prop-tab-active-var">{tr('formBuilder.tabActiveVariable')}</label>
          <TextField id="prop-tab-active-var" value={config.activeVariable ?? ''}
            onChange={(event) => set({
              activeVariable: event.target.value || undefined,
            })} />
        </div>
      </div>
      <CheckboxField className="builder-check" label={tr('formBuilder.tabLazy')}
        checked={Boolean(config.lazy)}
        onChange={(event) => set({ lazy: event.target.checked || undefined })} />
      <CheckboxField className="builder-check"
        label={tr('formBuilder.tabDestroyInactive')}
        checked={Boolean(config.destroyInactive)}
        onChange={(event) => set({
          destroyInactive: event.target.checked || undefined,
        })} />
      <CheckboxField className="builder-check" label={tr('formBuilder.tabClosable')}
        checked={Boolean(config.closable)}
        onChange={(event) => set({ closable: event.target.checked || undefined })} />
      <CheckboxField className="builder-check" label={tr('formBuilder.tabAddable')}
        checked={Boolean(config.addable)}
        onChange={(event) => set({ addable: event.target.checked || undefined })} />
    </div>
  );
}

function SectionsEditor({ component, variables, onPatch }: {
  component: FormComponent;
  variables: string[];
  onPatch: (patch: Partial<FormComponent>) => void;
}) {
  const noun = sectionNoun(component.type);
  const sections = sectionListOf(component);
  const setSections = (next: typeof sections) => {
    if (component.type === 'wizard') onPatch({ steps: next });
    else if (component.type === 'accordion'
      || component.type === 'splitter') onPatch({ sections: next });
    else onPatch({ tabs: next });
  };
  return (
    <div className="field">
      <label>{noun} <Hint text={tr('formBuilder.dragComponentsIntoEachOnTheCanvas', [noun.toLowerCase()])} /></label>
      {sections.map((section, index) => (
        <div key={index}>
        <div className="builder-option">
          <TextField aria-label={`Label ${noun} VI`} placeholder={tr('common.labelVI')}
            value={localizedValue(section.label, 'vi')}
            onChange={(event) => setSections(sections.map((t, i) => i === index
              ? { ...t, label: withLocalizedValue(t.label, 'vi', event.target.value) }
              : t))}  />
          <TextField aria-label={`Label ${noun} EN`} placeholder={tr('common.labelEN')}
            value={localizedValue(section.label, 'en')}
            onChange={(event) => setSections(sections.map((t, i) => i === index
              ? { ...t, label: withLocalizedValue(t.label, 'en', event.target.value) }
              : t))}  />
          <span className="muted" style={{ fontSize: 12 }}
            title={`${section.components.length} component`}>
            {section.components.length}
          </span>
          <DsIconBtn label={tr('common.delete0034', [noun.toLowerCase()])} danger
            onClick={() => setSections(sections.filter((_, i) => i !== index))} icon={<DeleteOutlined />} dataIcon="trash" />
        </div>
        {/* ui-3: điều kiện từng mục — runtime đã tôn trọng
            visibleWhen/enabledWhen/disabled, editor sửa được tại đây. */}
        <div style={{ marginLeft: 12 }}>
          {component.type === 'wizard' && (
            <div className="field">
              <label>{tr('element.stepDescription')}</label>
              <TextField aria-label={tr('element.stepDescription')}
                value={localizedValue(section.description, 'vi')}
                onChange={(event) => setSections(sections.map((t, i) =>
                  i === index ? {
                    ...t,
                    description: event.target.value
                      ? withLocalizedValue(t.description, 'vi',
                          event.target.value)
                      : undefined,
                  } : t))} />
            </div>
          )}
          <ConditionEditor
            title={`${noun} ${index + 1} — ${tr('formBuilder.showWhen')}`}
            hint={tr('formBuilder.hintVisibleWhen')} condition={section.visibleWhen}
            variables={variables}
            onChange={(condition) => {
              const patch = patchSection(component, index,
                { visibleWhen: condition });
              if (patch) onPatch(patch);
            }} />
          <ConditionEditor
            title={`${noun} ${index + 1} — ${tr('formBuilder.enableWhen')}`}
            hint={tr('formBuilder.hintEnabledWhen')} condition={section.enabledWhen}
            variables={variables}
            onChange={(condition) => {
              const patch = patchSection(component, index,
                { enabledWhen: condition });
              if (patch) onPatch(patch);
            }} />
          <CheckboxField className="builder-check" label={`${noun} ${index + 1} — ${tr('formBuilder.disabled')}`} checked={Boolean(section.disabled)} onChange={(event) => {
                const patch = patchSection(component, index,
                  { disabled: event.target.checked || undefined });
                if (patch) onPatch(patch);
              }} />
          {component.type === 'tabs' && (
            <div className="grid-2">
              <div className="field">
                <label>{tr('formBuilder.tabKey')}</label>
                <TextField aria-label={tr('formBuilder.tabKey')}
                  value={(section as FormTab).key ?? ''}
                  onChange={(event) => {
                    const patch = patchSection(component, index,
                      { key: event.target.value || undefined });
                    if (patch) onPatch(patch);
                  }} />
              </div>
              <div className="field">
                <label>{tr('formBuilder.tabBadgeVariable')}</label>
                <TextField aria-label={tr('formBuilder.tabBadgeVariable')}
                  value={(section as FormTab).badgeVariable ?? ''}
                  onChange={(event) => {
                    const patch = patchSection(component, index,
                      { badgeVariable: event.target.value || undefined });
                    if (patch) onPatch(patch);
                  }} />
              </div>
              <div className="field">
                <label>{tr('formBuilder.tabPermissionGroups')}</label>
                <TextField aria-label={tr('formBuilder.tabPermissionGroups')}
                  value={((section as FormTab).permissionGroups ?? []).join(', ')}
                  onChange={(event) => {
                    const groups = event.target.value.split(',')
                      .map((group) => group.trim()).filter(Boolean);
                    const patch = patchSection(component, index,
                      { permissionGroups: groups.length ? groups : undefined });
                    if (patch) onPatch(patch);
                  }} />
              </div>
              <CheckboxField className="builder-check"
                label={tr('formBuilder.tabClosable')}
                checked={Boolean((section as FormTab).closable)}
                onChange={(event) => {
                  const patch = patchSection(component, index,
                    { closable: event.target.checked || undefined });
                  if (patch) onPatch(patch);
                }} />
            </div>
          )}
        </div>
        </div>
      ))}
      <DsIconBtn label={tr('common.add7904', [noun.toLowerCase()])}
        onClick={() => setSections([...sections, {
          label: {
            vi: `${noun} ${sections.length + 1}`,
            en: `${noun} ${sections.length + 1}`,
          },
          components: [],
        }])} icon={<PlusOutlined />} dataIcon="plus" />
    </div>
  );
}

function ActionEditor({ component, onPatch }: {
  component: FormComponent;
  onPatch: (patch: Partial<FormComponent>) => void;
}) {
  const action = component.action ?? { kind: 'script' as const };
  const setAction = (next: FormComponent['action']) => onPatch({ action: next });
  return (
    <div className="field">
      <label htmlFor="prop-action-kind">{tr('common.action')}</label>
      <SelectField id="prop-action-kind"
        value={component.type === 'button' && !component.action
          ? '' : action.kind}
        onChange={(event) => setAction(event.target.value === ''
          ? undefined
          : event.target.value === 'service'
            ? { kind: 'service', serviceKey: '', operationKey: '' }
            : event.target.value === 'event'
              ? { kind: 'event', channelKey: '', eventKey: '' }
              : { kind: 'script', script: "status = 'done'" })}>
        {component.type === 'button' && (
          <option value="">{tr('common.no')}</option>
        )}
        <option value="script">{tr('common.script')}</option>
        <option value="service">{tr('common.service')}</option>
        <option value="event">{tr('common.event')}</option>
      </SelectField>
      {component.type === 'button' && !component.action ? null
        : action.kind === 'event' ? (
        <div className="grid-2">
          <div className="field">
            <label htmlFor="prop-action-channel">{tr('formBuilder.channelKey')}</label>
            <TextField id="prop-action-channel" value={action.channelKey ?? ''}
              placeholder="loanInternalInbound"
              onChange={(event) => setAction({
                ...action, channelKey: event.target.value,
              })}  />
          </div>
          <div className="field">
            <label htmlFor="prop-action-event">{tr('common.eventKey')}</label>
            <TextField id="prop-action-event" value={action.eventKey ?? ''}
              placeholder="loanApproved"
              onChange={(event) => setAction({
                ...action, eventKey: event.target.value,
              })}  />
          </div>
          <Hint text={tr('formBuilder.clickingPublishesAnEventWithTheCurrent')} />
        </div>
      ) : action.kind === 'script' ? (
        <>
          <TextAreaField aria-label={tr('formBuilder.assignmentExpressionScript')} rows={3}
            style={{ width: '100%', fontFamily: 'monospace', fontSize: 12 }}
            value={action.script ?? ''}
            placeholder={"status = 'done'; amount = 100"}
            onChange={(event) => setAction({
              kind: 'script', script: event.target.value,
            })}  />
          <Hint text={tr('formBuilder.assignVariableSafeExpressionSeparatedByE')} />
        </>
      ) : (
        <div className="grid-2">
          <div className="field">
            <label htmlFor="prop-action-service">{tr('formBuilder.serviceKey')}</label>
            <TextField id="prop-action-service" value={action.serviceKey ?? ''}
              onChange={(event) => setAction({
                ...action, serviceKey: event.target.value,
              })}  />
          </div>
          <div className="field">
            <label htmlFor="prop-action-operation">{tr('formBuilder.operationKey')}</label>
            <TextField id="prop-action-operation" value={action.operationKey ?? ''}
              onChange={(event) => setAction({
                ...action, operationKey: event.target.value,
              })}  />
          </div>
          <div className="field">
            <label htmlFor="prop-action-parameters">{tr('common.parameters')} <Hint text={tr('formBuilder.hintActionParametersJson')} /></label>
            <TextAreaField id="prop-action-parameters" rows={2}
              style={{ width: '100%', fontFamily: 'monospace', fontSize: 12 }}
              defaultValue={JSON.stringify(action.parameters ?? {})}
              key={component.id}
              placeholder={tr('formBuilder.customerIdC1')}
              onBlur={(event) => {
                try {
                  const parsed = JSON.parse(event.target.value || '{}') as unknown;
                  if (parsed && typeof parsed === 'object' && !Array.isArray(parsed)) {
                    setAction({
                      ...action,
                      parameters: parsed as Record<string, unknown>,
                    });
                  }
                } catch { /* JSON sai: giữ parameters cũ */ }
              }}  />
          </div>
        </div>
      )}
    </div>
  );
}

/** Tab Validation: rule pattern/min/max/độ dài/email/url/custom. */
function ValidationEditor({ component, onPatch }: {
  component: FormComponent;
  onPatch: (patch: Partial<FormComponent>) => void;
}) {
  const rules = component.validations ?? [];
  const setRules = (next: ComponentValidation[]) => onPatch({
    validations: next.length ? next : undefined,
  });
  const patchRule = (index: number, patch: Partial<ComponentValidation>) =>
    setRules(rules.map((rule, i) => (i === index ? { ...rule, ...patch } : rule)));
  const [patternTests, setPatternTests] = useState<Record<number, string>>({});
  if (isDisplayComponent(component.type)) {
    return <p className="muted" style={{ fontSize: 12 }}>{tr('formBuilder.noValidation')}</p>;
  }
  return (
    <div>
      {(component.type === 'text' || component.type === 'number'
        || component.type === 'slider') && (
        <div className="row" style={{ marginBottom: 8 }}>
          {component.type === 'text' && (
            <Btn variant="secondary" size="sm" className="builder-mini"
              onClick={() => setRules(applyValidationPreset(rules, 'cccd'))}>
              {tr('formBuilder.validationPresetCccd')}
            </Btn>
          )}
          {component.type !== 'text' && (
            <Btn variant="secondary" size="sm" className="builder-mini"
              onClick={() => setRules(applyValidationPreset(rules, 'limit'))}>
              {tr('formBuilder.validationPresetLimit')}
            </Btn>
          )}
        </div>
      )}
      {rules.map((rule, index) => (
        <div key={index} style={{ marginBottom: 10 }}>
          <div className="builder-option">
            <SelectField aria-label={tr('formBuilder.validationType')} value={rule.type}
              onChange={(event) => patchRule(index, {
                type: event.target.value as ComponentValidation['type'],
              })}>
              {VALIDATION_TYPES.map((type) => (
                <option key={type} value={type}>{type}</option>
              ))}
            </SelectField>
            {rule.type === 'pattern' && (
              <TextField aria-label={tr('formBuilder.pattern')} placeholder="^[A-Z]+$"
                value={rule.pattern ?? ''}
                onChange={(event) => patchRule(index, {
                  pattern: event.target.value || undefined,
                })}  />
            )}
            {['min', 'max', 'minLength', 'maxLength'].includes(rule.type) && (
              <TextField aria-label={tr('formBuilder.validationValue')} type="number"
                value={rule.value ?? ''}
                onChange={(event) => patchRule(index, {
                  value: event.target.value
                    ? Number(event.target.value) : undefined,
                })}  />
            )}
            {rule.type === 'custom' && (
              typeof rule.condition === 'string' || rule.condition === undefined ? (
                <TextField aria-label={tr('formBuilder.customCondition')}
                  placeholder={tr('formBuilder.lenValue3')}
                  value={typeof rule.condition === 'string' ? rule.condition : ''}
                  onChange={(event) => patchRule(index, {
                    condition: event.target.value || undefined,
                  })}  />
              ) : (
                <span className="muted" style={{ fontSize: 12 }}>
                  {JSON.stringify(rule.condition)}
                </span>
              )
            )}
            <DsIconBtn label={tr('formBuilder.deleteRule')} danger
              onClick={() => setRules(rules.filter((_, i) => i !== index))} icon={<DeleteOutlined />} dataIcon="trash" />
          </div>
          {rule.type === 'pattern' && rule.pattern && (
            <div className="field" style={{ marginTop: 4 }}>
              {compilePattern(rule.pattern) === null ? (
                <span role="alert" style={{ fontSize: 12 }}>
                  {tr('formBuilder.patternInvalid')}
                </span>
              ) : (
                <span className="row">
                  <TextField aria-label={tr('formBuilder.patternTest')}
                    placeholder={tr('formBuilder.patternTest')}
                    value={patternTests[index] ?? ''}
                    onChange={(event) => setPatternTests({
                      ...patternTests, [index]: event.target.value,
                    })} />
                  {patternTests[index] && (
                    <span style={{ fontSize: 12 }}>
                      {compilePattern(rule.pattern)
                        ?.test(patternTests[index])
                        ? tr('formBuilder.patternMatch')
                        : tr('formBuilder.patternNoMatch')}
                    </span>
                  )}
                </span>
              )}
            </div>
          )}
          <div className="field" style={{ marginTop: 4 }}>
            <TextField aria-label={tr('formBuilder.validationMessage')} placeholder={tr('common.message')}
              value={singleTextValue(rule.message)}
              onChange={(event) => patchRule(index, {
                message: event.target.value
                  ? withSingleText(event.target.value) : undefined,
              })}  />
          </div>
        </div>
      ))}
      <DsIconBtn label={tr('common.addRule')} onClick={() => setRules([...rules,
        { type: 'pattern', pattern: '' }])} icon={<PlusOutlined />} dataIcon="plus" />
    </div>
  );
}

function collectComponentIds(components: FormComponent[]): string[] {
  const ids: string[] = [];
  const walk = (list: FormComponent[]): void => {
    for (const component of list) {
      ids.push(component.id);
      walk(component.components ?? []);
      walk(component.detailComponents ?? []);
      for (const section of [...(component.tabs ?? []),
        ...(component.steps ?? []), ...(component.sections ?? [])]) {
        walk(section.components);
      }
    }
  };
  walk(components);
  return ids;
}

const ACTION_KIND_LABELS: Record<FormAction['kind'], string> = {
  script: 'Script', assign: 'Assign', service: 'Service', event: 'Event',
  createInstance: 'Create instance', navigation: 'Navigation',
  reload: 'Reload',
};

/** Danh sách action dùng chung cho actions[] (nút) và onChange (input). */
function ActionListEditor({ label, actions, componentIds, onChange }: {
  label: string;
  actions: FormAction[];
  componentIds: string[];
  onChange: (next: FormAction[]) => void;
}) {
  const patchAction = (index: number, patch: Partial<FormAction>) =>
    onChange(actions.map((action, i) => (i === index
      ? { ...action, ...patch } : action)));
  const move = (index: number, direction: -1 | 1) => {
    const target = index + direction;
    if (target < 0 || target >= actions.length) return;
    const next = [...actions];
    [next[index], next[target]] = [next[target], next[index]];
    onChange(next);
  };
  const textField = (
    index: number, field: keyof FormAction, placeholder: string,
  ) => (
    <TextField aria-label={`${label} ${field}`} placeholder={placeholder}
      value={String(actions[index][field] ?? '')}
      onChange={(event) => patchAction(index, {
        [field]: event.target.value || undefined,
      })}  />
  );
  return (
    <div className="field">
      <label>{label}</label>
      {actions.map((action, index) => (
        <div key={index} style={{ marginBottom: 8 }}>
          <div className="builder-option">
            <SelectField aria-label={`${label} kind`} value={action.kind}
              onChange={(event) => patchAction(index, {
                kind: event.target.value as FormAction['kind'],
              })}>
              {FORM_ACTION_KINDS.map((kind) => (
                <option key={kind} value={kind}>
                  {ACTION_KIND_LABELS[kind]}
                </option>
              ))}
            </SelectField>
            <DsIconBtn label={tr('common.up')} onClick={() => move(index, -1)} icon={<ArrowUpOutlined />} dataIcon="chevronUp" />
            <DsIconBtn label={tr('common.down')} onClick={() => move(index, 1)} icon={<ArrowDownOutlined />} dataIcon="chevronDown" />
            <DsIconBtn label={tr('formBuilder.deleteAction')} danger
              onClick={() => onChange(actions.filter((_, i) => i !== index))} icon={<DeleteOutlined />} dataIcon="trash" />
          </div>
          <div className="grid-2" style={{ marginTop: 4 }}>
            {action.kind === 'script' && (
              <TextAreaField aria-label={`${label} script`} rows={2}
                style={{ fontFamily: 'monospace', fontSize: 12 }}
                placeholder={"status = 'done'; total = amount * qty"}
                value={action.script ?? ''}
                onChange={(event) => patchAction(index, {
                  script: event.target.value || undefined,
                })}  />
            )}
            {action.kind === 'assign' && (<>
              {textField(index, 'targetVariable', 'targetVariable')}
              {textField(index, 'expression', 'amount * qty')}
            </>)}
            {action.kind === 'service' && (<>
              {textField(index, 'serviceKey', 'serviceKey')}
              {textField(index, 'operationKey', 'operationKey')}
            </>)}
            {action.kind === 'event' && (<>
              {textField(index, 'channelKey', 'channelKey')}
              {textField(index, 'eventKey', 'eventKey')}
            </>)}
            {action.kind === 'createInstance' && (<>
              {textField(index, 'definitionKey', 'definitionKey')}
              <SelectField aria-label={`${label} instanceKind`}
                value={action.instanceKind ?? 'process'}
                onChange={(event) => patchAction(index, {
                  instanceKind: event.target.value as 'process' | 'case',
                })}>
                <option value="process">{tr('common.process')}</option>
                <option value="case">{tr('common.case')}</option>
              </SelectField>
              {textField(index, 'navigationUrl', '#/work/...')}
            </>)}
            {action.kind === 'navigation'
              && textField(index, 'navigationUrl', '#/work/...')}
            {action.kind === 'reload' && (
              <>
                <TextField aria-label={`${label} targetComponentId`}
                  placeholder="targetComponentId" list="builder-component-ids"
                  value={action.targetComponentId ?? ''}
                  onChange={(event) => patchAction(index, {
                    targetComponentId: event.target.value || undefined,
                  })}  />
                <datalist id="builder-component-ids">
                  {componentIds.map((id) => <option key={id} value={id} />)}
                </datalist>
              </>
            )}
          </div>
        </div>
      ))}
      <DsIconBtn label={tr('common.add7904', [label.toLowerCase()])}
        onClick={() => onChange([...actions,
          { kind: 'assign', targetVariable: '', expression: '' }])} icon={<PlusOutlined />} dataIcon="plus" />
    </div>
  );
}

const BUTTON_TYPES = [
  'button', 'actionButton', 'createInstanceButton',
  'userEventListenerButton', 'expressionButton', 'serviceButton',
];

/** Tab Sự kiện: default/computed (input), confirm/quyền/mapping/actions
 *  (nút), onChange (input). */
function EventEditor({ identity, locale, component, components,
  variables, onPatch }: {
  identity: Identity;
  locale: Locale;
  component: FormComponent;
  components: FormComponent[];
  variables: string[];
  onPatch: (patch: Partial<FormComponent>) => void;
}) {
  const isButton = BUTTON_TYPES.includes(component.type);
  const isInput = !isDisplayComponent(component.type);
  const componentIds = collectComponentIds(components);
  const mappingEntries = Object.entries(component.responseMapping ?? {});
  const setMapping = (entries: [string, string][]) => onPatch({
    responseMapping: entries.length
      ? Object.fromEntries(entries) : undefined,
  });
  return (
    <div>
      {isInput && (
        <ValueSourceEditor identity={identity} locale={locale}
          component={component} variables={variables}
          onPatch={onPatch} />
      )}
      {isButton && (<>
        <CheckboxField className="builder-check builder-check-mb8" label={tr('common.confirm')} checked={Boolean(component.confirm)} onChange={(event) => onPatch({
              confirm: event.target.checked ? {} : undefined,
            })} />
        {component.confirm && (
          <div className="grid-2">
            <div className="field">
              <label htmlFor="prop-confirm-title">{tr('common.title')}</label>
              <TextField id="prop-confirm-title"
                value={singleTextValue(component.confirm.title)}
                onChange={(event) => onPatch({
                  confirm: {
                    ...component.confirm,
                    title: event.target.value
                      ? withSingleText(event.target.value) : undefined,
                  },
                })}  />
            </div>
            <div className="field">
              <label htmlFor="prop-confirm-message">{tr('common.body')}</label>
              <TextField id="prop-confirm-message"
                value={singleTextValue(component.confirm.message)}
                onChange={(event) => onPatch({
                  confirm: {
                    ...component.confirm,
                    message: event.target.value
                      ? withSingleText(event.target.value) : undefined,
                  },
                })}  />
            </div>
          </div>
        )}
        <div className="field">
          <label htmlFor="prop-permission-groups">{tr('common.groups')}</label>
          <TextField id="prop-permission-groups" placeholder={tr('formBuilder.adminManager')}
            value={(component.permissionGroups ?? []).join(', ')}
            onChange={(event) => {
              const groups = event.target.value.split(',')
                .map((group) => group.trim()).filter(Boolean);
              onPatch({
                permissionGroups: groups.length ? groups : undefined,
              });
            }}  />
        </div>
        {component.type === 'createInstanceButton' && (
          <div className="field">
            <label htmlFor="prop-nav-url">{tr('formBuilder.navigationURL')}</label>
            <TextField id="prop-nav-url" placeholder={tr('formBuilder.workResponseId')}
              value={component.navigationUrl ?? ''}
              onChange={(event) => onPatch({
                navigationUrl: event.target.value || undefined,
              })}  />
          </div>
        )}
        <div className="field">
          <label>{tr('formBuilder.responseMapping')}</label>
          {mappingEntries.map(([variable, path], index) => (
            <div key={index} className="builder-option" style={{ marginTop: 4 }}>
              <TextField aria-label={tr('formBuilder.mappingVariable')} placeholder="createdId"
                value={variable}
                onChange={(event) => setMapping(mappingEntries.map(
                  (entry, i) => (i === index
                    ? [event.target.value, entry[1]] : entry)))}  />
              <TextField aria-label={tr('formBuilder.mappingPath')}
                placeholder={tr('formBuilder.dataItems0Id')} value={path}
                onChange={(event) => setMapping(mappingEntries.map(
                  (entry, i) => (i === index
                    ? [entry[0], event.target.value] : entry)))}  />
              <DsIconBtn label={tr('common.deleteMapping')} danger
                onClick={() => setMapping(
                  mappingEntries.filter((_, i) => i !== index))} icon={<DeleteOutlined />} dataIcon="trash" />
            </div>
          ))}
          <DsIconBtn label={tr('formBuilder.addMapping')}
            onClick={() => setMapping([...mappingEntries, ['', 'id']])} icon={<PlusOutlined />} dataIcon="plus" />
        </div>
        <ActionListEditor label={tr('common.actions')}
          actions={component.actions ?? []} componentIds={componentIds}
          onChange={(next) => onPatch({
            actions: next.length ? next : undefined,
          })} />
      </>)}
      {isInput && (
        <ActionListEditor label="onChange"
          actions={component.onChange ?? []} componentIds={componentIds}
          onChange={(next) => onPatch({
            onChange: next.length ? next : undefined,
          })} />
      )}
      {isInput && (
        <ActionListEditor label="onBlur"
          actions={component.onBlur ?? []} componentIds={componentIds}
          onChange={(next) => onPatch({
            onBlur: next.length ? next : undefined,
          })} />
      )}
      {isInput && (
        <ActionListEditor label="onFocus"
          actions={component.onFocus ?? []} componentIds={componentIds}
          onChange={(next) => onPatch({
            onFocus: next.length ? next : undefined,
          })} />
      )}
      {!isButton && (isInput || supportsRecordBinding(component.type)) && (
        <ActionListEditor label="onClick"
          actions={component.onClick ?? []} componentIds={componentIds}
          onChange={(next) => onPatch({
            onClick: next.length ? next : undefined,
          })} />
      )}
      {!isButton && !isInput
        && !supportsRecordBinding(component.type) && (
        <p className="muted" style={{ fontSize: 12 }}>{tr('formBuilder.noEvent')}</p>
      )}
    </div>
  );
}

function ChartEditor({ component, onPatch }: {
  component: FormComponent;
  onPatch: (patch: Partial<FormComponent>) => void;
}) {
  const data = component.data ?? [];
  const setData = (next: FormComponent['data']) => onPatch({ data: next });
  return (
    <div className="field">
      <label htmlFor="prop-chart-type">{tr('common.chart')}</label>
      <SelectField id="prop-chart-type" value={component.chartType ?? 'bar'}
        onChange={(event) => onPatch({
          chartType: event.target.value as FormComponent['chartType'],
        })}>
        <option value="bar">{tr('formBuilder.bar')}</option>
        <option value="line">{tr('formBuilder.line')}</option>
        <option value="pie">{tr('formBuilder.pie')}</option>
      </SelectField>
      {data.map((point, index) => (
        <div key={index} className="builder-option" style={{ marginTop: 6 }}>
          <TextField aria-label={tr('formBuilder.dataPointLabelVI')} placeholder={tr('common.labelVI')}
            value={localizedValue(point.label, 'vi')}
            onChange={(event) => setData(data.map((d, i) => i === index
              ? { ...d, label: withLocalizedValue(d.label, 'vi', event.target.value) }
              : d))}  />
          <TextField aria-label={tr('formBuilder.dataPointLabelEN')} placeholder={tr('common.labelEN')}
            value={localizedValue(point.label, 'en')}
            onChange={(event) => setData(data.map((d, i) => i === index
              ? { ...d, label: withLocalizedValue(d.label, 'en', event.target.value) }
              : d))}  />
          <TextField aria-label={tr('formBuilder.dataPointValue')} type="number" value={point.value}
            onChange={(event) => setData(data.map((d, i) => i === index
              ? { ...d, value: Number(event.target.value) || 0 } : d))}  />
          <DsIconBtn label={tr('formBuilder.deletePoint')} danger
            onClick={() => setData(data.filter((_, i) => i !== index))} icon={<DeleteOutlined />} dataIcon="trash" />
        </div>
      ))}
      <DsIconBtn label={tr('formBuilder.addPoint')} onClick={() => setData([...data, {
          label: { vi: 'Mục mới', en: 'New' }, value: 0,
        }])} icon={<PlusOutlined />} dataIcon="plus" />
    </div>
  );
}

function ConditionEditor({ title, hint, condition, variables, onChange }: {
  title: string;
  hint?: string;
  condition: Condition | undefined;
  variables: string[];
  onChange: (condition: Condition | undefined) => void;
}) {
  const simple = parseSimpleCondition(condition);
  const complex = isComplexCondition(condition);
  const listId = `builder-vars-${title.replace(/[^A-Za-z]/g, '')}`;
  if (complex) {
    return (
      <div className="field">
        <label>{title}{hint && <Hint text={hint} />}</label>
        <Hint text={tr('formBuilder.theCurrentComplexConditionIsKeptAs')} />
        <pre style={{ maxHeight: 120 }}>
          {typeof condition === 'string' ? condition : JSON.stringify(condition, null, 2)}
        </pre>
        <div className="row">
          <DsIconBtn label={tr('formBuilder.deleteCondition')} danger
            onClick={() => onChange(undefined)} icon={<DeleteOutlined />} dataIcon="trash" />
          <DsIconBtn label={tr('formBuilder.simpleCondition')}
            onClick={() => onChange(buildSimpleCondition({
              variable: variables[0] ?? '', op: 'eq', value: '',
            }))} icon={<SwapOutlined />} dataIcon="domain:swap" />
        </div>
      </div>
    );
  }
  return (
    <div className="field">
      <span className="builder-check-row"><CheckboxField className="builder-check" label={title} checked={Boolean(simple)} onChange={(event) => onChange(event.target.checked
            ? buildSimpleCondition({ variable: variables[0] ?? '', op: 'eq', value: '' })
            : undefined)} /> {hint && <Hint text={hint} />}</span>
      {simple && (
        <div className="builder-option" style={{ marginTop: 6 }}>
          <TextField aria-label={tr('formBuilder.conditionVariable')} list={listId} value={simple.variable}
            placeholder="variable"
            onChange={(event) => onChange(buildSimpleCondition({
              ...simple, variable: event.target.value,
            }))}  />
          <datalist id={listId}>
            {variables.map((variable) => <option key={variable} value={variable} />)}
          </datalist>
          <SelectField aria-label={tr('formBuilder.conditionOperator')} value={simple.op}
            onChange={(event) => onChange(buildSimpleCondition({
              ...simple, op: event.target.value as SimpleConditionOp,
            }))}>
            {SIMPLE_CONDITION_OPS.map(({ op, label }) => (
              <option key={op} value={op}>{label}</option>
            ))}
          </SelectField>
          {simple.op !== 'empty' && simple.op !== 'notEmpty' && (
            <TextField aria-label={tr('formBuilder.conditionValue')} value={simple.value}
              placeholder={tr('formBuilder.value')} title={tr('formBuilder.trueFalseNumberString')}
              onChange={(event) => onChange(buildSimpleCondition({
                ...simple, value: event.target.value,
              }))}  />
          )}
        </div>
      )}
    </div>
  );
}

// --- Canvas đệ quy: danh sách gốc và danh sách con của subform/panel/tabs ---

interface BuilderListProps {
  components: FormComponent[];
  parentId: string | null;
  parentType?: ComponentType;
  tabIndex?: number;
  listKey?: 'components' | 'detailComponents';
  depth: number;
  locale: Locale;
  currentUser?: string;
  selectedId: string | null;
  dropTarget: DropTarget | null;
  dragType: ComponentType | null;
  onSelect: (id: string) => void;
  onDuplicate: (id: string) => void;
  onRemove: (id: string) => void;
  onDragStartItem: (event: DragEvent, component: FormComponent) => void;
  onDragEnd: () => void;
  onDragOverTarget: (target: DropTarget | null) => void;
  onDropTarget: (target: DropTarget) => void;
  showGrid?: boolean;
  gridHighlight?: GridHighlight | null;
  onGridHighlight?: (highlight: GridHighlight | null) => void;
  onResize: (id: string, span: number) => void;
  onResizeLeft?: (id: string, span: number, offset: number) => void;
  onMoveSibling: (id: string, direction: -1 | 1) => void;
  onRename: (id: string, label: string) => void;
}

function BuilderList(props: BuilderListProps) {
  const {
    components, parentId, parentType, tabIndex, listKey, depth,
    dropTarget, dragType,
  } = props;
  const blocked = dragType !== null && !canInsertInto(parentType ?? null, dragType);
  // Kéo qua vùng trống của list: điểm chèn gần nhất theo hình học
  // flow (canvasDrop), không mặc định cuối danh sách.
  const nearestTarget = (event: DragEvent): DropTarget => {
    const list = event.currentTarget as HTMLElement;
    const rects = [...list.querySelectorAll<HTMLElement>(
      ':scope > .builder-item')]
      .map((el) => el.getBoundingClientRect());
    return {
      parentId, tabIndex, listKey,
      index: nearestInsertionIndex(rects, event.clientX, event.clientY),
    };
  };
  const activeDrop = dropTarget
    && dropTarget.parentId === parentId
    && dropTarget.tabIndex === tabIndex
    && dropTarget.listKey === listKey ? dropTarget : null;
  return (
    <div
      className={(depth === 0 ? 'builder-canvas' : 'builder-nested')
        + (props.showGrid ? ' grid-on' : '')}
      data-drop-index={activeDrop ? activeDrop.index : undefined}
      style={blocked ? { outline: '2px dashed var(--ds-danger-fill)' } : undefined}
      onDragOver={(event) => {
        event.preventDefault();
        event.stopPropagation();
        if (event.target === event.currentTarget) {
          props.onDragOverTarget(nearestTarget(event));
        }
      }}
      onDrop={(event) => {
        event.preventDefault();
        event.stopPropagation();
        props.onDropTarget(activeDrop ?? nearestTarget(event));
      }}
      onDragLeave={(event) => {
        if (event.target === event.currentTarget) props.onDragOverTarget(null);
      }}
    >
      {props.showGrid && (
        <GridOverlay labels={depth === 0}
          highlight={depth === 0 ? props.gridHighlight : null} />
      )}
      {components.length === 0 && (depth === 0 ? (
        <div className="builder-empty">
          <div className="builder-empty-icon" aria-hidden>
            <CanonicalIcon action="grid" />
          </div>
          <strong>{blocked ? tr('formBuilder.cannotDropHere') : tr('common.empty8fc0')}</strong>
          {!blocked && <span>{tr('formBuilder.dragFromPalette')}</span>}
        </div>
      ) : (
        <p className="muted" style={{ margin: '4px 0', fontSize: 12 }}>
          {blocked ? tr('formBuilder.cannotDropHere') : tr('common.empty8fc0')}
        </p>
      ))}
      {components.map((component, index) => (
        <BuilderItem
          key={component.id}
          {...props}
          component={component}
          index={index}
          listLength={components.length}
        />
      ))}
    </div>
  );
}

function BuilderItem(props: BuilderListProps & {
  component: FormComponent;
  index: number;
  listLength: number;
}) {
  const {
    component, index, parentId, tabIndex, listKey, locale, selectedId,
    dropTarget,
  } = props;
  const before: DropTarget = { parentId, tabIndex, listKey, index };
  const after: DropTarget = { parentId, tabIndex, listKey, index: index + 1 };
  const isDropBefore = dropTarget !== null && dropKey(dropTarget) === dropKey(before);
  const isDropAfter = dropTarget !== null
    && dropKey(dropTarget) === dropKey(after)
    && index === props.listLength - 1;
  const targetAt = (event: DragEvent): DropTarget => {
    // Item nằm cạnh nhau theo hàng lưới: chia chéo để quyết định
    // thả trước/sau đúng cả khi xếp ngang lẫn xếp dọc.
    const rect = event.currentTarget.getBoundingClientRect();
    const ratio = (event.clientX - rect.left) / Math.max(1, rect.width)
      + (event.clientY - rect.top) / Math.max(1, rect.height);
    return ratio < 1 ? before : after;
  };
  const span = layoutSpan(component);
  const offset = layoutOffset(component);
  const [resizingSpan, setResizingSpan] = useState<number | null>(null);
  const [editingLabel, setEditingLabel] = useState<string | null>(null);
  const [menuOpen, setMenuOpen] = useState(false);
  const isSelected = component.id === selectedId;
  const commitLabel = () => {
    if (editingLabel !== null) props.onRename(component.id, editingLabel);
    setEditingLabel(null);
  };
  const highlightAt = (element: HTMLElement, nextSpan: number,
    nextOffset: number) => {
    const canvas = element.closest('.builder-canvas');
    if (!canvas || !props.onGridHighlight) return;
    const canvasRect = canvas.getBoundingClientRect();
    const itemRect = element.getBoundingClientRect();
    const columnWidth = canvasRect.width / 12;
    const start = Math.max(0, Math.min(11,
      Math.round((itemRect.left - canvasRect.left) / columnWidth)));
    props.onGridHighlight({
      start, span: nextSpan,
      label: tr('formBuilder.columnsSpan12', [start + 1, start + nextSpan, nextSpan])
        + (nextOffset > 0 ? ` · offset ${nextOffset}` : ''),
    });
  };
  const startResize = (event: React.PointerEvent) => {
    event.preventDefault();
    event.stopPropagation();
    const item = (event.currentTarget as HTMLElement).parentElement;
    const list = item?.parentElement;
    if (!item || !list) return;
    const columnWidth = list.getBoundingClientRect().width / 12;
    const startX = event.clientX;
    const startSpan = span;
    const maxSpan = 12 - offset;
    setResizingSpan(startSpan);
    highlightAt(item, startSpan, offset);
    const onMove = (move: PointerEvent) => {
      const next = Math.max(1, Math.min(maxSpan,
        Math.round(startSpan + (move.clientX - startX) / columnWidth)));
      setResizingSpan(next);
      props.onResize(component.id, next);
      highlightAt(item, next, offset);
    };
    const onUp = () => {
      setResizingSpan(null);
      props.onGridHighlight?.(null);
      window.removeEventListener('pointermove', onMove);
      window.removeEventListener('pointerup', onUp);
    };
    window.addEventListener('pointermove', onMove);
    window.addEventListener('pointerup', onUp);
  };
  const startResizeLeft = (event: React.PointerEvent) => {
    event.preventDefault();
    event.stopPropagation();
    const item = (event.currentTarget as HTMLElement).parentElement;
    const list = item?.parentElement;
    if (!item || !list || !props.onResizeLeft) return;
    const columnWidth = list.getBoundingClientRect().width / 12;
    const startX = event.clientX;
    const startSpan = span;
    const startOffset = offset;
    setResizingSpan(startSpan);
    highlightAt(item, startSpan, startOffset);
    const onMove = (move: PointerEvent) => {
      const delta = Math.round((move.clientX - startX) / columnWidth);
      const nextOffset = Math.max(0,
        Math.min(startOffset + startSpan - 1, startOffset + delta));
      const nextSpan = startSpan - (nextOffset - startOffset);
      setResizingSpan(nextSpan);
      props.onResizeLeft?.(component.id, nextSpan, nextOffset);
      highlightAt(item, nextSpan, nextOffset);
    };
    const onUp = () => {
      setResizingSpan(null);
      props.onGridHighlight?.(null);
      window.removeEventListener('pointermove', onMove);
      window.removeEventListener('pointerup', onUp);
    };
    window.addEventListener('pointermove', onMove);
    window.addEventListener('pointerup', onUp);
  };
  return (
    <div data-align-item
      className={`builder-item${component.id === selectedId ? ' selected' : ''}`
        + `${isDropBefore ? ' drop-before' : ''}${isDropAfter ? ' drop-after' : ''}`
        + `${resizingSpan !== null ? ' resizing' : ''}`
        + `${['panel', 'tabs', 'accordion', 'wizard', 'subform', 'datatable',
          'kpi', 'chart', 'scopeDetail', 'list'].includes(component.type)
          ? ` ${componentClassName(component, 'flw-styled') ?? ''}` : ''}`}
      style={{
        flex: `0 0 calc(${(span / 12) * 100}% - ${8 * (1 - span / 12)}px)`,
        marginLeft: offset > 0 ? `${(offset / 12) * 100}%` : undefined,
        ...(['panel', 'tabs', 'accordion', 'wizard', 'subform', 'datatable',
          'kpi', 'chart', 'scopeDetail', 'list'].includes(component.type)
          ? componentCssStyle(component.style) : {}),
      }}
      title={`${resolveLabel(component.label, locale)} · ${component.type}${component.variable ? ` · ${component.variable}` : ''}`}
      data-canvas-item={component.id}
      data-component-type={component.type}
      tabIndex={isSelected || (selectedId === null
        && props.depth === 0 && index === 0) ? 0 : -1}
      role="button"
      aria-label={`${resolveLabel(component.label, locale)} · ${component.type}`}
      aria-pressed={isSelected}
      aria-keyshortcuts="ArrowDown ArrowUp Alt+ArrowDown Alt+ArrowUp Shift+ArrowRight Shift+ArrowLeft Delete"
      onKeyDown={(event) => {
        // P1-C canvas keyboard trọn vòng: mũi tên chọn item kề (roving
        // tabIndex, focus theo selection), Alt+mũi tên di chuyển thứ tự,
        // Shift+mũi tên ngang / [ ] resize span, Delete xoá rồi focus
        // item kề, Enter/Space chọn. Undo/redo Ctrl+Z/Y handler toàn cục.
        if (event.target !== event.currentTarget) return;
        const el = event.currentTarget as HTMLElement;
        const items = [...(el.closest('.builder-canvas')
          ?.querySelectorAll<HTMLElement>('[data-canvas-item]') ?? [])]
          .filter((node) => node.offsetParent !== null);
        const at = items.indexOf(el);
        const focusItem = (node: HTMLElement | undefined) => {
          if (!node) return;
          props.onSelect(node.dataset.canvasItem ?? component.id);
          node.focus();
        };
        const resizeBy = (delta: number) => {
          props.onSelect(component.id);
          props.onResize(component.id, Math.max(1,
            Math.min(12 - offset, span + delta)));
        };
        if (event.altKey && event.key.startsWith('Arrow')) {
          event.preventDefault(); event.stopPropagation();
          props.onSelect(component.id);
          props.onMoveSibling(component.id,
            event.key === 'ArrowDown' || event.key === 'ArrowRight' ? 1 : -1);
          requestAnimationFrame(() => el.focus());
        } else if (event.shiftKey
          && (event.key === 'ArrowRight' || event.key === 'ArrowLeft')) {
          event.preventDefault(); event.stopPropagation();
          resizeBy(event.key === 'ArrowRight' ? 1 : -1);
        } else if (event.key === 'ArrowDown' || event.key === 'ArrowRight') {
          event.preventDefault(); event.stopPropagation();
          focusItem(items[Math.min(items.length - 1, at + 1)]);
        } else if (event.key === 'ArrowUp' || event.key === 'ArrowLeft') {
          event.preventDefault(); event.stopPropagation();
          focusItem(items[Math.max(0, at - 1)]);
        } else if (event.key === 'Home' || event.key === 'End') {
          event.preventDefault(); event.stopPropagation();
          focusItem(event.key === 'Home' ? items[0] : items[items.length - 1]);
        } else if (event.key === 'Delete' || event.key === 'Backspace') {
          event.preventDefault(); event.stopPropagation();
          const neighbour = items[at + 1] ?? items[at - 1];
          props.onRemove(component.id);
          if (neighbour) {
            const neighbourId = neighbour.dataset.canvasItem;
            requestAnimationFrame(() => {
              const node = document.querySelector<HTMLElement>(
                `[data-canvas-item="${neighbourId}"]`);
              if (node) { props.onSelect(neighbourId ?? ''); node.focus(); }
            });
          }
        } else if (event.key === 'Enter' || event.key === ' ') {
          event.preventDefault(); event.stopPropagation();
          props.onSelect(component.id);
        } else if (event.key === '[' || event.key === ']') {
          event.preventDefault(); event.stopPropagation();
          resizeBy(event.key === ']' ? 1 : -1);
        }
      }}
      draggable={resizingSpan === null}
      onDragStart={(event) => {
        event.stopPropagation();
        props.onDragStartItem(event, component);
      }}
      onDragEnd={props.onDragEnd}
      onDragOver={(event) => {
        event.preventDefault();
        event.stopPropagation();
        props.onDragOverTarget(targetAt(event));
        highlightAt(event.currentTarget as HTMLElement, span, offset);
      }}
      onDrop={(event) => {
        event.preventDefault();
        event.stopPropagation();
        props.onDropTarget(targetAt(event));
      }}
      onClick={(event) => {
        event.stopPropagation();
        props.onSelect(component.id);
      }}
    >
      {resizingSpan !== null ? (
        <span className="builder-span-badge">
          {offset > 0 ? `${tr('formBuilder.offset')} ${offset} · ` : ''}{resizingSpan}/12
        </span>
      ) : isSelected && props.showGrid ? (
        <span className="builder-span-badge">
          {offset > 0 ? `${tr('formBuilder.offset')} ${offset} · ` : ''}{span}/12
        </span>
      ) : null}
      {editingLabel !== null ? (
        <TextField className="builder-inline-label" autoFocus
          aria-label={tr('formBuilder.editLabelInline')}
          value={editingLabel}
          onClick={(event) => event.stopPropagation()}
          onChange={(event) => setEditingLabel(event.target.value)}
          onBlur={commitLabel}
          onKeyDown={(event) => {
            if (event.key === 'Enter') commitLabel();
            if (event.key === 'Escape') setEditingLabel(null);
            event.stopPropagation();
          }}  />
      ) : ['heading','label','textDisplay','divider','blankSpace','checkbox','switch',
        'button','actionButton','createInstanceButton','userEventListenerButton',
        'expressionButton','serviceButton','link','badge','alert'].includes(component.type) ? null : (
        <span className="builder-item-label"
          title={tr('formBuilder.doubleClickToEditLabel')}
          onDoubleClick={(event) => {
            event.stopPropagation();
            setEditingLabel(resolveLabel(component.label, locale));
          }}>
          {canvasDisplayText(resolveLabel(component.label, locale),
            props.currentUser) || '—'}
          {component.required ? ' *' : ''}
        </span>
      )}
      <CanvasMock component={component} locale={locale} currentUser={props.currentUser} />
      {isSelected && (<>
        <span className="builder-floating-toolbar" role="toolbar"
          aria-label={tr('formBuilder.componentActions')}>
          <DsIconBtn label={tr('common.duplicate')} icon={<CopyOutlined />} dataIcon="copy" size="sm" onClick={(event) => { event.stopPropagation(); props.onDuplicate(component.id); }} />
          <DsIconBtn label={tr('work.moreActions')}
            icon={<CanonicalIcon action="more" />} dataIcon="more" size="sm"
            aria-haspopup="menu" aria-expanded={menuOpen}
            onClick={(event) => { event.stopPropagation(); setMenuOpen((v) => !v); }} />
        </span>
        {menuOpen && (
          <span className="builder-item-menu" role="menu"
            aria-label={tr('formBuilder.componentActions')}
            onClick={(event) => event.stopPropagation()}
            onKeyDown={(event) => {
              if (event.key === 'Escape') {
                event.stopPropagation(); setMenuOpen(false);
              }
            }}
            onBlur={(event) => {
              if (!event.currentTarget.contains(event.relatedTarget as Node)) {
                setMenuOpen(false);
              }
            }}>
            <button type="button" role="menuitem" className="builder-item-menu-item"
              onClick={() => {
                setMenuOpen(false);
                setEditingLabel(resolveLabel(component.label, locale));
              }}>
              {tr('documents.rename')}
            </button>
            <button type="button" role="menuitem"
              className="builder-item-menu-item danger"
              onClick={() => { setMenuOpen(false); props.onRemove(component.id); }}>
              {tr('common.delete')}
            </button>
          </span>
        )}
      </>)}
      {(component.type === 'subform' || component.type === 'panel'
        || component.type === 'modal' || component.type === 'sidePanel') && (
        <div className="builder-nested-wrap">
          <BuilderList
            {...props}
            components={component.components ?? []}
            parentId={component.id}
            parentType={component.type}
            tabIndex={undefined}
            listKey={undefined}
            depth={props.depth + 1}
          />
        </div>
      )}
      {component.type === 'masterDetail' && (
        <div className="builder-nested-wrap">
          <div className="muted" style={{ fontSize: 12, marginBottom: 4 }}>
            {tr('formBuilder.detail')}
          </div>
          <BuilderList
            {...props}
            components={component.detailComponents ?? []}
            parentId={component.id}
            parentType={component.type}
            tabIndex={undefined}
            listKey="detailComponents"
            depth={props.depth + 1}
          />
        </div>
      )}
      {(component.type === 'tabs' || component.type === 'wizard'
        || component.type === 'accordion'
        || component.type === 'splitter') && (
        <div className="builder-nested-wrap">
          {sectionListOf(component).map((section, sectionIdx) => (
            <div key={sectionIdx} style={{ marginBottom: 8 }}>
              <div className="muted" style={{ fontSize: 12, marginBottom: 4 }}>
                {canvasDisplayText(resolveLabel(section.label, locale),
                  props.currentUser)
                  || `${sectionNoun(component.type)} ${sectionIdx + 1}`}
              </div>
              <BuilderList
                {...props}
                components={section.components}
                parentId={component.id}
                parentType={component.type}
                tabIndex={sectionIdx}
                listKey={undefined}
                depth={props.depth + 1}
              />
            </div>
          ))}
          {sectionListOf(component).length === 0 && (
            <p className="muted" style={{ fontSize: 12 }}>
              {tr('common.empty8fc0')}
            </p>
          )}
        </div>
      )}
      {isSelected && (
        <span className="builder-resize-handle-left" role="separator"
          aria-label={tr('formBuilder.dragTheLeftEdgeToChangeOffsete272', [resolveLabel(component.label, locale)])}
          title={tr('formBuilder.dragTheLeftEdgeToChangeOffset')}
          onPointerDown={startResizeLeft}
          onClick={(event) => event.stopPropagation()} />
      )}
      <span className="builder-resize-handle" role="separator"
        aria-label={tr('formBuilder.dragToResize', [resolveLabel(component.label, locale)])}
        title={tr('formBuilder.dragTheRightEdgeToChangeWidth')}
        onPointerDown={startResize}
        onClick={(event) => event.stopPropagation()} />
    </div>
  );
}

/** Mock WYSIWYG gọn trên canvas: gợi hình control thật, không thay preview antd.
 *  Canvas = preview = runtime về nhãn/trạng thái (sổ tay §4): radio hiện
 *  nhãn lựa chọn, switch là công tắc, progress có %, badge đủ tương phản,
 *  KPI/chart không lặp nhãn làm placeholder, binding không lộ biến thô. */

/** MockControl lớp chung: mock canvas gắn cùng hook spec với runtime
 *  (data-ds-kind/part/slot/mock-of/state) để linter quy chuẩn đo được;
 *  part là flex item riêng, icon svg CanonicalIcon/CSS, cấm glyph text. */
function MockControl({ kind, state = 'closed', className, style, children }: {
  kind: string; state?: string; className?: string;
  style?: React.CSSProperties; children?: React.ReactNode;
}) {
  return (
    <span data-mock data-ds-kind={kind} data-ds-mock-of={kind}
      data-ds-state={state} className={className} style={style}>
      {children}
    </span>
  );
}

function MockPart({ part, slot, className, children }: {
  part: string; slot: number; className?: string;
  children?: React.ReactNode;
}) {
  return (
    <span data-ds-part={part} data-ds-slot={slot} className={className}>
      {children}
    </span>
  );
}

function CanvasMock({ component, locale, currentUser }: {
  component: FormComponent; locale: Locale; currentUser?: string;
}) {
  const label = canvasDisplayText(resolveLabel(component.label, locale), currentUser);
  // Placeholder không nhân đôi nhãn đã hiện trên item: trống thì để
  // ô mock trống (nbsp giữ chiều cao), không chép label vào ô.
  const placeholder = canvasDisplayText(
    resolveLabel(component.placeholder, locale), currentUser) || '\u00a0';
  const options = component.datasource && 'options' in component.datasource
    ? component.datasource.options : [];
  switch (component.type) {
    case 'heading':
      return (
        <span data-mock className={componentClassName(component, 'builder-mock mock-heading')}
          style={componentCssStyle(component.style)}>{label}</span>
      );
    case 'label': case 'textDisplay':
      return (
        <span data-mock className={componentClassName(component, 'builder-mock')}
          style={componentCssStyle(component.style)}>
          {canvasDisplayText(resolveLabel(component.text, locale), currentUser) || label}
        </span>
      );
    case 'divider': return <span data-mock className="builder-mock mock-divider" aria-hidden />;
    case 'blankSpace': return <span data-mock className="builder-mock muted">{tr('common.empty')}</span>;
    case 'checkbox':
      return (
        <MockControl kind="checkbox"
          state={component.defaultValue ? 'checked' : 'closed'}
          className="builder-mock mock-check">
          <MockPart part="handle" slot={0}
            className={`mock-checkbox${component.defaultValue ? ' is-checked' : ''}`} />
          <MockPart part="value" slot={1}>{label}</MockPart>
        </MockControl>
      );
    case 'switch':
      return (
        <MockControl kind="switch"
          state={component.defaultValue ? 'checked' : 'closed'}
          className="builder-mock mock-check">
          <MockPart part="handle" slot={0}
            className={`mock-switch${component.defaultValue ? ' is-on' : ''}`}>
            <i />
          </MockPart>
          <MockPart part="value" slot={1}>{label}</MockPart>
        </MockControl>
      );
    case 'radio': case 'checkboxGroup':
      return (
        <MockControl kind="radio" className="builder-mock mock-options">
          {(options.length > 0 ? options.slice(0, 4) : [null, null]).map(
            (option, index) => {
              const selected = option !== null
                && component.defaultValue !== undefined
                && String(component.defaultValue) === String(
                  (option as { value?: unknown }).value ?? '');
              return (
                <span key={index} className="mock-option">
                  <MockPart part="handle" slot={0}
                    className={component.type === 'radio'
                      ? `mock-radio${selected ? ' is-checked' : ''}`
                      : `mock-checkbox${selected ? ' is-checked' : ''}`} />
                  <MockPart part="value" slot={1}>
                    {option
                      ? canvasDisplayText(
                        resolveLabel(option.label, locale), currentUser)
                      : '…'}
                  </MockPart>
                </span>
              );
            })}
        </MockControl>
      );
    case 'select': case 'multiSelect': case 'userPicker': case 'person':
    case 'groupOfPeople': case 'dataObjectSelect': case 'serviceModelSelect':
      // Suffix là flex item riêng neo cuối phải như Select thật; gộp
      // placeholder + glyph một text node làm space-between vô hiệu,
      // mũi tên dính trái khi placeholder trống (không config trái).
      return (
        <MockControl kind="select"
          className="builder-mock mock-input mock-select">
          <MockPart part="value" slot={1} className="mock-input-text">
            {placeholder}
          </MockPart>
          <MockPart part="suffix" slot={3} className="mock-input-suffix">
            <CanonicalIcon action="chevronDown" />
          </MockPart>
        </MockControl>
      );
    case 'lookup': case 'tagbox': case 'treeSelect':
      return (
        <span data-mock className="builder-mock mock-input mock-select">
          <span className="mock-input-text">{placeholder}</span>
          <CanonicalIcon action="chevronDown" className="mock-input-suffix" />
        </span>
      );
    case 'masked':
      return <span data-mock className="builder-mock mock-input">{component.masked?.mask ?? placeholder}</span>;
    case 'currency':
      return (
        <span data-mock className="builder-mock mock-input mock-select">
          <span className="mock-input-text">{placeholder}</span>
          <span className="mock-input-suffix">{component.currency?.code ?? 'VND'}</span>
        </span>
      );
    case 'dateRange':
      return (
        <span data-mock className="builder-mock mock-input mock-select">
          <span className="mock-input-text">{placeholder}</span>
          <CanonicalIcon action="calendar" className="mock-input-suffix" />
        </span>
      );
    case 'textarea':
      return <span data-mock className="builder-mock mock-textarea">{placeholder}</span>;
    case 'date':
      return (
        <MockControl kind="date-picker"
          className="builder-mock mock-input mock-select">
          <MockPart part="value" slot={0} className="mock-input-text">
            {placeholder}
          </MockPart>
          <MockPart part="suffix" slot={2} className="mock-input-suffix">
            <CanonicalIcon action="calendar" />
          </MockPart>
        </MockControl>
      );
    case 'richText':
      return (
        <span data-mock className="builder-mock mock-textarea"
          style={{ justifyContent: 'flex-start', gap: 10 }}>
          <b>B</b><i>I</i><u>U</u><span>{placeholder}</span>
        </span>
      );
    case 'queryBuilder':
      return (
        <span data-mock className="builder-mock mock-textarea">
          {(component.queryBuilder?.fields ?? []).slice(0, 3).map((f) =>
            resolveLabel(f.label, locale) || f.name).join(' · ')
            || placeholder}
        </span>
      );
    case 'number': case 'slider':
      return component.type === 'slider' ? (
        <MockControl kind="slider" className="builder-mock mock-slider">
          <MockPart part="track" slot={0} className="mock-slider-track">
            <i />
          </MockPart>
        </MockControl>
      ) : (
        <MockControl kind="number"
          className="builder-mock mock-input mock-select">
          <MockPart part="value" slot={0} className="mock-input-text">
            {placeholder}
          </MockPart>
          <MockPart part="stepper" slot={1} className="mock-stepper">
            <CanonicalIcon action="chevronUp" />
            <CanonicalIcon action="chevronDown" />
          </MockPart>
        </MockControl>
      );
    case 'password':
      return (
        <MockControl kind="password"
          className="builder-mock mock-input mock-select">
          <MockPart part="value" slot={0} className="mock-input-text">
            ••••••••
          </MockPart>
          <MockPart part="suffix" slot={1} className="mock-input-suffix">
            <CanonicalIcon action="eye" />
          </MockPart>
        </MockControl>
      );
    case 'file': case 'signature':
      return (
        <MockControl kind="file" className="builder-mock mock-dashed">
          <MockPart part="prefix" slot={0} className="mock-input-prefix">
            <CanonicalIcon
              action={component.type === 'file' ? 'upload' : 'edit'} />
          </MockPart>
          <MockPart part="value" slot={1}>
            {component.type === 'file'
              ? tr('formBuilder.file') : tr('formBuilder.sign')}
          </MockPart>
        </MockControl>
      );
    case 'button': case 'actionButton': case 'createInstanceButton':
    case 'userEventListenerButton': case 'expressionButton': case 'serviceButton':
    case 'modal':
      return (
        <span data-mock className={mockButtonClass(component)}
          style={componentCssStyle(component.style)}>
          {component.type === 'modal'
            ? canvasDisplayText(
              resolveLabel(component.triggerLabel ?? component.label, locale),
              currentUser)
            : label}
        </span>
      );
    case 'link':
      return (
        <MockControl kind="link" className="builder-mock mock-link">
          <MockPart part="value" slot={0}>{label}</MockPart>
          <MockPart part="suffix" slot={1} className="mock-input-suffix">
            <CanonicalIcon action="external" />
          </MockPart>
        </MockControl>
      );
    case 'badge':
      return (
        <span data-mock className="builder-mock mock-badge-row">
          {label && <span className="mock-badge-label">{label}</span>}
          <span className={componentClassName(
            component, `badge ${component.level ?? 'info'}`)}
            style={componentCssStyle(component.style)}>
            {canvasDisplayText(resolveLabel(component.text, locale), currentUser) || label}
          </span>
        </span>
      );
    case 'alert':
      return (
        <MockControl kind="alert"
          className={componentClassName(component, 'builder-mock mock-alert')}
          style={componentCssStyle(component.style)}>
          <MockPart part="prefix" slot={0} className="mock-input-prefix">
            <CanonicalIcon action={component.level === 'danger'
              || component.level === 'warning' ? 'warning' : 'info'} />
          </MockPart>
          <MockPart part="value" slot={1}>
            {canvasDisplayText(resolveLabel(component.text, locale), currentUser) || label}
          </MockPart>
        </MockControl>
      );
    case 'progress': {
      const value = Math.max(0, Math.min(100, component.value ?? 0));
      return (
        <MockControl kind="progress"
          className="builder-mock mock-progress-row">
          <MockPart part="track" slot={0} className="mock-progress">
            <i style={{ width: `${value}%` }} />
          </MockPart>
          <MockPart part="value" slot={1} className="mock-progress-value">
            {value}%
          </MockPart>
        </MockControl>
      );
    }
    case 'image': case 'imageGallery': case 'documentGallery':
      return (
        <MockControl kind="file" className="builder-mock mock-dashed">
          <MockPart part="prefix" slot={0} className="mock-input-prefix">
            {component.type === 'documentGallery'
              ? <FileTextOutlined aria-hidden />
              : <CanonicalIcon action="eye" />}
          </MockPart>
          <MockPart part="value" slot={1}>{label}</MockPart>
        </MockControl>
      );
    case 'kpi': {
      // Datasource tĩnh: đếm/tổng thật từ items khai trong definition;
      // nguồn động chưa tải thì empty state trung tính, không số giả.
      const ds = component.pageDatasource;
      const items = ds && ds.type === 'static'
        ? ((ds as { options?: unknown[] }).options
          ?? (ds as { items?: unknown[] }).items ?? [])
        : null;
      if (items) {
        return (
          <span data-mock className="builder-mock mock-empty-data">
            <span className="mock-kpi">{items.length}</span>
          </span>
        );
      }
      return (
        <span data-mock className="builder-mock mock-empty-data">
          <span className="mock-kpi">—</span>
          <span className="muted">{tr('common.noData')}</span>
        </span>
      );
    }
    case 'chart': {
      // Dữ liệu tĩnh khai trong definition: vẽ đúng loại biểu đồ
      // (cột/tròn/đường) như runtime; không data thì empty state.
      const points = component.data ?? [];
      if (points.length > 0 && component.chartType === 'pie') {
        const slices = points.slice(0, 6).map((point) => ({
          ...point, value: Math.max(0, point.value),
        }));
        const total = slices.reduce((a, p) => a + p.value, 0) || 1;
        let acc = 0;
        const gradient = slices.map((point, index) => {
          const start = (acc / total) * 360;
          acc += point.value;
          const end = (acc / total) * 360;
          const colors = DS_TOKENS.chart;
          return `${colors[index % colors.length]} ${start}deg ${end}deg`;
        });
        return (
          <span data-mock className="builder-mock mock-chart-pie-wrap">
            <span className="mock-chart-pie" aria-hidden style={{
              background: `conic-gradient(${gradient.join(',')})`,
            }} />
            <span className="mock-chart-legend">
              {slices.map((point, index) => (
                <span key={index}>{canvasDisplayText(
                  resolveLabel(point.label, locale), currentUser)}
                  {': '}{point.value}</span>
              ))}
            </span>
          </span>
        );
      }
      if (points.length > 0 && component.chartType === 'line') {
        const shown = points.slice(0, 6);
        const max = Math.max(...shown.map((p) => p.value), 1);
        const coords = shown.map((point, index) => {
          const x = shown.length === 1 ? 50
            : 4 + (index * 92) / (shown.length - 1);
          const y = 56 - (Math.max(0, point.value) / max) * 48;
          return `${x},${y}`;
        }).join(' ');
        return (
          <span data-mock className="builder-mock mock-chart-line-wrap">
            <svg className="mock-chart-line" viewBox="0 0 100 64"
              preserveAspectRatio="none" aria-hidden>
              <polyline fill="none" strokeWidth={2}
                stroke={DS_TOKENS.color.primary} points={coords} />
            </svg>
            <span className="mock-chart-legend">
              {shown.map((point, index) => (
                <span key={index}>{canvasDisplayText(
                  resolveLabel(point.label, locale), currentUser)}</span>
              ))}
            </span>
          </span>
        );
      }
      if (points.length > 0) {
        const max = Math.max(...points.map((point) => point.value), 1);
        return (
          <span data-mock className="builder-mock mock-chart">
            {points.slice(0, 6).map((point, index) => (
              <span key={index} className="mock-chart-col">
                <i style={{ height: `${Math.max(12,
                  Math.round((point.value / max) * 56))}px` }} />
                <span>{canvasDisplayText(
                  resolveLabel(point.label, locale), currentUser)}</span>
              </span>
            ))}
          </span>
        );
      }
      return (
        <span data-mock className="builder-mock mock-empty-data">
          <CanonicalIcon action="grid" />
          <span className="muted">{tr('form.noChartData')}</span>
        </span>
      );
    }
    case 'record':
      return (
        <span data-mock className="builder-mock mock-empty-data">
          <CanonicalIcon action="grid" />
          <span className="muted">{label}</span>
        </span>
      );
    case 'kanban': {
      const columns = (component.kanban?.statusOrder?.length
        ? component.kanban.statusOrder : ['', '', '']).slice(0, 4);
      return (
        <span data-mock className="builder-mock mock-kanban"
          aria-label={label}>
          {columns.map((status, index) => (
            <span key={index} className="mock-kanban-col">
              <span className="mock-kanban-head">{status || '…'}</span>
              <i /><i />
            </span>
          ))}
        </span>
      );
    }
    case 'allocationPanel':
      return (
        <span data-mock className="builder-mock mock-empty-data"
          aria-label={label}>
          <CanonicalIcon action="grid" />
          <span className="muted">
            {component.allocationPanel?.poolKey
              || component.allocationPanel?.matchGroupKey || label}
          </span>
        </span>
      );
    case 'calendar':
      return (
        <span data-mock className="builder-mock mock-calendar"
          aria-label={label}>
          {Array.from({ length: 14 }, (_, index) => (
            <i key={index} className={index === 3 || index === 9
              ? 'mock-calendar-event' : undefined} />
          ))}
        </span>
      );
    case 'taskList': case 'processList': case 'caseList': case 'queryTable':
    case 'dataObjectTable': case 'serviceModelTable': case 'list':
    case 'textList': case 'attachmentList': case 'datatable': {
      // Bảng: tiêu đề cột thật từ definition + dòng dữ liệu tĩnh nếu
      // có; nguồn động thì dòng skeleton dưới header (không bịa số).
      const columns = (component.columns ?? []).slice(0, 5);
      const ds = component.pageDatasource;
      const rows = ds && ds.type === 'static'
        ? (((ds as { options?: Record<string, unknown>[] }).options
          ?? (ds as { items?: Record<string, unknown>[] }).items ?? [])
          .slice(0, 3))
        : [];
      if (columns.length === 0) {
        return <span data-mock className="builder-mock mock-table" aria-hidden><i /><i /><i /></span>;
      }
      return (
        <span data-mock className="builder-mock mock-table-real">
          <span className="mock-table-head">
            {columns.map((column) => (
              <span key={column.name}>{canvasDisplayText(
                resolveLabel(column.label, locale), currentUser)}</span>
            ))}
          </span>
          {rows.length > 0 ? rows.map((row, index) => (
            <span key={index} className="mock-table-row">
              {columns.map((column) => (
                <span key={column.name}>
                  {row[column.name] === undefined
                    ? '—' : String(row[column.name])}
                </span>
              ))}
            </span>
          )) : [0, 1, 2].map((index) => (
            <span key={index} className="mock-table-row mock-table-skeleton"
              aria-hidden><i /></span>
          ))}
        </span>
      );
    }
    case 'savedView': {
      const views = component.savedView?.views ?? [];
      return (
        <MockControl kind="saved-view" className="builder-mock mock-options">
          {(views.length ? views.slice(0, 3) : [null]).map((view, index) => (
            <span key={index} className="mock-option">
              <MockPart part="prefix" slot={0} className="mock-input-prefix">
                <CanonicalIcon action="filter" />
              </MockPart>
              <MockPart part="value" slot={1}>
                {view ? canvasDisplayText(
                  resolveLabel(view.label, locale), currentUser) : label}
              </MockPart>
            </span>
          ))}
        </MockControl>
      );
    }
    case 'activityTimeline': {
      const events = component.activityTimeline?.events ?? [];
      return (
        <MockControl kind="activity-timeline"
          className="builder-mock mock-options">
          {(events.length ? events.slice(0, 3) : [null]).map(
            (event, index) => (
              <span key={index} className="mock-option">
                <MockPart part="handle" slot={0}
                  className="mock-radio is-checked" />
                <MockPart part="value" slot={1}>
                  {event ? canvasDisplayText(
                    resolveLabel(event.title, locale), currentUser) : label}
                </MockPart>
              </span>
            ))}
        </MockControl>
      );
    }
    case 'approvalChecklist': {
      const steps = component.approvalChecklist?.steps ?? [];
      return (
        <MockControl kind="approval-checklist"
          className="builder-mock mock-options">
          {(steps.length ? steps.slice(0, 3) : [null]).map((step, index) => (
            <span key={index} className="mock-option">
              <MockPart part="handle" slot={0} className="mock-checkbox" />
              <MockPart part="value" slot={1}>
                {step ? canvasDisplayText(
                  resolveLabel(step.label, locale), currentUser) : label}
              </MockPart>
            </span>
          ))}
        </MockControl>
      );
    }
    case 'importWizard':
      return (
        <MockControl kind="import-wizard"
          className="builder-mock mock-dashed">
          <MockPart part="prefix" slot={0} className="mock-input-prefix">
            <CanonicalIcon action="upload" />
          </MockPart>
          <MockPart part="value" slot={1}>{label}</MockPart>
        </MockControl>
      );
    case 'cardList': {
      const items = (component.cardList?.items ?? []).slice(0, 3);
      return (
        <span data-mock className="builder-mock mock-options"
          style={{ display: 'grid', gap: 8,
            gridTemplateColumns: 'repeat(3, minmax(0, 1fr))' }}>
          {(items.length > 0 ? items : [null]).map((item, index) => (
            <span key={item?.id ?? index} className="mock-option"
              style={{ display: 'flex', flexDirection: 'column',
                alignItems: 'flex-start', gap: 4, minWidth: 0,
                border: '1px solid var(--ds-border-subtle)',
                borderRadius: 8, padding: 8 }}>
              <MockPart part="prefix" slot={0}
                className="mock-input-prefix">
                <CanonicalIcon action="grid" />
              </MockPart>
              <MockPart part="value" slot={1}>
                {item ? canvasDisplayText(
                  resolveLabel(item.title, locale), currentUser)
                  : label}
              </MockPart>
            </span>
          ))}
        </span>
      );
    }
    case 'smartInput': case 'unitDuration': {
      // Suffix đúng nghĩa theo kind; kind không có biểu tượng đủ
      // nghĩa (segmented/color/otp/address) thì không suffix trang trí.
      const smartKind = component.smartInput?.kind ?? 'phone';
      const suffix = component.type === 'unitDuration'
        ? <ClockCircleOutlined aria-hidden />
        : smartKind === 'phone'
          ? <MobileOutlined aria-hidden />
          : smartKind === 'email'
            ? <MailOutlined aria-hidden />
            : null;
      return (
        <MockControl kind="select"
          className="builder-mock mock-input mock-select">
          <MockPart part="value" slot={1} className="mock-input-text">
            {placeholder}
          </MockPart>
          {suffix ? (
            <MockPart part="suffix" slot={3}
              className="mock-input-suffix">{suffix}</MockPart>
          ) : null}
        </MockControl>
      );
    }
    case 'barcode':
      return (
        <MockControl kind="file" className="builder-mock mock-dashed">
          <MockPart part="prefix" slot={0} className="mock-input-prefix">
            <QrcodeOutlined aria-hidden />
          </MockPart>
          <MockPart part="value" slot={1}>
            {component.barcode?.displayValue || label}
          </MockPart>
        </MockControl>
      );
    case 'mapPicker':
      return (
        <MockControl kind="file" className="builder-mock mock-dashed">
          <MockPart part="prefix" slot={0} className="mock-input-prefix">
            <EnvironmentOutlined aria-hidden />
          </MockPart>
          <MockPart part="value" slot={1}>{label}</MockPart>
        </MockControl>
      );
    case 'auditDiff': {
      const entries = component.auditDiff?.entries ?? [];
      return (
        <MockControl kind="audit-diff" className="builder-mock mock-options">
          {(entries.length ? entries.slice(0, 3) : [null]).map(
            (entry, index) => (
              <span key={index} className="mock-option">
                <MockPart part="prefix" slot={0}
                  className="mock-input-prefix">
                  <CanonicalIcon action="sync" />
                </MockPart>
                <MockPart part="value" slot={1}>
                  {entry ? `${canvasDisplayText(
                    resolveLabel(entry.label, locale), currentUser)}: `
                    + `${entry.before ?? '—'} → ${entry.after ?? '—'}`
                    : label}
                </MockPart>
              </span>
            ))}
        </MockControl>
      );
    }
    case 'notificationCenter': {
      const items = component.notificationCenter?.items ?? [];
      const unread = items.filter((item) => !item.read).length;
      return (
        <MockControl kind="notification-center"
          className="builder-mock mock-input mock-select">
          <MockPart part="prefix" slot={0} className="mock-input-prefix">
            <CanonicalIcon action="bell" />
          </MockPart>
          <MockPart part="value" slot={1} className="mock-input-text">
            {label}
          </MockPart>
          <MockPart part="suffix" slot={3} className="mock-input-suffix">
            {unread > 0 ? String(unread) : ''}
          </MockPart>
        </MockControl>
      );
    }
    case 'miniChart': {
      const kind = component.miniChart?.kind ?? 'gauge';
      const points = component.miniChart?.points ?? [];
      return (
        <MockControl kind="mini-chart"
          className="builder-mock mock-chart">
          <MockPart part="value" slot={0}>
            <svg viewBox="0 0 120 56" width={120} height={56}
              aria-hidden>
              {kind === 'gauge' ? (<>
                <path d="M 12 50 A 48 48 0 0 1 108 50" fill="none"
                  stroke="currentColor" strokeOpacity={0.25}
                  strokeWidth={9} strokeLinecap="round" />
                <path d="M 12 50 A 48 48 0 0 1 84 14" fill="none"
                  stroke="currentColor" strokeWidth={9}
                  strokeLinecap="round" />
              </>) : kind === 'sparkline' ? (
                <polyline fill="none" stroke="currentColor" strokeWidth={3}
                  points="6,44 34,28 62,36 90,14 114,20" />
              ) : kind === 'heatmap' ? (<>
                {[0, 1, 2, 3, 4, 5, 6, 7].map((index) => (
                  <rect key={index} x={6 + (index % 4) * 28}
                    y={6 + Math.floor(index / 4) * 24} width={24}
                    height={20} rx={3} fill="currentColor"
                    opacity={0.2 + (index % 4) * 0.2} />
                ))}
              </>) : (<>
                {[100, 72, 48].map((width, index) => (
                  <rect key={index} x={10} y={6 + index * 17}
                    width={width} height={12} rx={3}
                    fill="currentColor" opacity={1 - index * 0.25} />
                ))}
              </>)}
            </svg>
          </MockPart>
          <MockPart part="label" slot={1}>
            {points[0]
              ? canvasDisplayText(
                resolveLabel(points[0].label, locale), currentUser)
              : label}
          </MockPart>
        </MockControl>
      );
    }
    case 'orgChart': {
      const nodes = (component.orgChart?.nodes ?? []).slice(0, 4);
      return (
        <MockControl kind="org-chart" className="builder-mock mock-chart">
          <MockPart part="value" slot={0}>
            <svg viewBox="0 0 120 56" width={120} height={56} aria-hidden>
              <rect x={42} y={4} width={36} height={16} rx={4}
                fill="none" stroke="currentColor" />
              <path d="M60 20 V30 M24 30 H96 M24 30 V38 M96 30 V38"
                fill="none" stroke="currentColor" />
              <rect x={6} y={38} width={36} height={16} rx={4}
                fill="none" stroke="currentColor" />
              <rect x={78} y={38} width={36} height={16} rx={4}
                fill="none" stroke="currentColor" />
            </svg>
          </MockPart>
          <MockPart part="label" slot={1}>
            {nodes[0]
              ? canvasDisplayText(
                resolveLabel(nodes[0].name, locale), currentUser)
              : label}
          </MockPart>
        </MockControl>
      );
    }
    case 'chatThread':
      return (
        <MockControl kind="chat-thread" className="builder-mock mock-chart">
          <MockPart part="value" slot={0}>
            <svg viewBox="0 0 120 56" width={120} height={56} aria-hidden>
              <rect x={6} y={6} width={62} height={18} rx={8}
                fill="none" stroke="currentColor" />
              <rect x={52} y={30} width={62} height={18} rx={8}
                fill="currentColor" opacity={0.35} />
            </svg>
          </MockPart>
          <MockPart part="suffix" slot={1}>
            <CanonicalIcon action="send" />
          </MockPart>
        </MockControl>
      );
    case 'a11yToolbar':
      return (
        <MockControl kind="a11y-toolbar"
          className="builder-mock mock-input mock-select">
          <MockPart part="prefix" slot={0} className="mock-input-prefix">
            <CanonicalIcon action="eye" />
          </MockPart>
          <MockPart part="value" slot={1} className="mock-input-text">
            {label}
          </MockPart>
          <MockPart part="suffix" slot={2} className="mock-input-suffix">
            <CanonicalIcon action="question" />
          </MockPart>
        </MockControl>
      );
    case 'navigationBar': {
      const items = (component.navigationBar?.items ?? []).slice(0, 4);
      return (
        <MockControl kind="navigation-bar"
          className="builder-mock mock-options">
          {(items.length ? items : [null]).map((item, index) => (
            <span key={item?.id ?? index} className="mock-option">
              <MockPart part="value" slot={1}>
                {item ? canvasDisplayText(
                  resolveLabel(item.label, locale), currentUser) : label}
              </MockPart>
            </span>
          ))}
        </MockControl>
      );
    }
    case 'recordSummary':
      return (
        <MockControl kind="record-summary"
          className="builder-mock mock-chart">
          <MockPart part="prefix" slot={0} className="mock-input-prefix">
            <CanonicalIcon action="eye" />
          </MockPart>
          <MockPart part="value" slot={1}>{label}</MockPart>
        </MockControl>
      );
    case 'mediaViewer':
      return (
        <MockControl kind="media-viewer"
          className="builder-mock mock-dashed">
          <MockPart part="prefix" slot={0} className="mock-input-prefix">
            <CanonicalIcon action="grid" />
          </MockPart>
          <MockPart part="value" slot={1}>{label}</MockPart>
        </MockControl>
      );
    case 'ledgerHistory':
      return (
        <MockControl kind="ledger-history"
          className="builder-mock mock-dashed">
          <MockPart part="prefix" slot={0} className="mock-input-prefix">
            <CanonicalIcon action="grid" />
          </MockPart>
          <MockPart part="value" slot={1}>{label}</MockPart>
        </MockControl>
      );
    case 'operationsPanel': {
      const items = (component.operationsPanel?.items ?? []).slice(0, 3);
      return (
        <MockControl kind="operations-panel"
          className="builder-mock mock-options">
          {(items.length ? items : [null]).map((item, index) => (
            <span key={item?.id ?? index} className="mock-option">
              <MockPart part="handle" slot={0} className="mock-checkbox" />
              <MockPart part="value" slot={1}>
                {item ? canvasDisplayText(
                  resolveLabel(item.label, locale), currentUser) : label}
              </MockPart>
            </span>
          ))}
        </MockControl>
      );
    }
    case 'commandBar': {
      const items = (component.commandBar?.items ?? []).slice(0, 4);
      return (
        <MockControl kind="command-bar"
          className="builder-mock mock-options">
          {(items.length ? items : [null]).map((item, index) => (
            <span key={item?.id ?? index} className="mock-option">
              <MockPart part="value" slot={1}>
                {item ? canvasDisplayText(
                  resolveLabel(item.label, locale), currentUser) : label}
              </MockPart>
            </span>
          ))}
        </MockControl>
      );
    }
    case 'sidePanel':
      return null;
    case 'codeEditor':
      return <span data-mock className="builder-mock mock-textarea">{placeholder}</span>;
    case 'gridData': case 'propertyGrid':
      return <span data-mock className="builder-mock mock-table" aria-hidden><i /><i /><i /></span>;    case 'subform': case 'panel': case 'tabs': case 'wizard':
    case 'accordion': case 'masterDetail': case 'splitter': case 'sidePanel':
      // Container: nội dung con lồng bên dưới là hình thật; mock lặp nhãn
      // chỉ làm canvas khác preview/runtime.
      return null;
    case 'text':
      return (
        <MockControl kind="text"
          className="builder-mock mock-input">
          <MockPart part="value" slot={1} className="mock-input-text">
            {placeholder}
          </MockPart>
        </MockControl>
      );
    case 'iframe': case 'pdfViewer': case 'scopeDetail':
    case 'validationPanel':
      return (
        <MockControl kind="file" className="builder-mock mock-dashed">
          <MockPart part="prefix" slot={0} className="mock-input-prefix">
            <CanonicalIcon
              action={component.type === 'validationPanel'
                ? 'warning' : 'eye'} />
          </MockPart>
          <MockPart part="value" slot={1}>{label}</MockPart>
        </MockControl>
      );
    case 'work-action':
      return (
        <span data-mock className={mockButtonClass(component)}
          style={componentCssStyle(component.style)}>
          {label}
        </span>
      );
    default:
      return isDisplayComponent(component.type)
        ? <span data-mock className="builder-mock">{label}</span>
        : <span data-mock className="builder-mock mock-input">{placeholder}</span>;
  }
}
