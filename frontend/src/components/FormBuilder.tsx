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
import { createRoot, Root } from 'react-dom/client';
import { Identity } from '../api/types';
import { DS_TOKENS } from '../designSystem';
import {
  CloseOutlined, DeleteOutlined, DesktopOutlined, MinusOutlined,
  ArrowDownOutlined, ArrowUpOutlined, CopyOutlined, DeleteOutlined as DeleteIcon,
  DownOutlined, MobileOutlined, RedoOutlined, RightOutlined,
  RocketOutlined, TabletOutlined, UndoOutlined,
  EyeInvisibleOutlined, EyeOutlined, SettingOutlined,
  ClockCircleOutlined, EnvironmentOutlined, FileTextOutlined,
  MailOutlined,
  QrcodeOutlined,
  PlusOutlined, ReloadOutlined, FolderOpenOutlined, FileAddOutlined,
  SwapOutlined, BorderOutlined, HolderOutlined,
  EllipsisOutlined, QuestionCircleOutlined,
} from '@ant-design/icons';
import { Drawer, Modal, Tag, Tooltip } from 'antd';
import { DataSourcePicker } from './datasource/DataSourcePicker';
import {
  QueryBuilderPropertyEditor, RichTextPropertyEditor, WizardPropertyEditor,
} from './elements/P0ePropertyEditors';
import {
  BuilderCanvasControls, BuilderModeToggle, BuilderPanelRail, CanvasZoom,
  Hint, InlineError, ScrollCue, useToastNotice,
} from './ui';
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
  localizedValue,
  moveComponentTo,
  moveSibling,
  PALETTE,
  PALETTE_GROUPS,
  paletteGroupOf,
  paletteIcon,
  patchSection,
  previewDataFromValues,
  reconcilePreviewData,
  removeComponent,
  removeOutcome,
  advancedPaletteItems,
  isBusinessPaletteType,
  BUSINESS_MIGRATION,
  searchPrebuiltBlocks,
  canvasDisplayText,
  diffComponents,
  inspectorTabConfigured,
  isAdvancedPaletteType,
  PaletteMode,
  popularPaletteItems,
  searchPalette,
  dataPresetsFor,
  defaultDataPresetId,
  searchDataPresets,
  applyDataPreset,
  variantPresetsFor,
  currentVariantId,
  applyVariantPreset,
  legacyVariantOf,
  migrateLegacyPatch,
  searchVariantPresets,
  createPresetComponent,
  isPaletteHiddenType,
  STARTER_BLOCKS,
  makeCustomBlock,
  instantiateBlock,
  normalizeCustomBlock,
  countBlockElements,
  suggestExposedProps,
  applyExposedProp,
  detachBlock,
  CustomBlock,
  CustomBlockAccess,
  shortPaletteLabel,
  deployConfigIssues,
  updateComponent,
  updateOutcome,
  withLocalizedValue,
} from '../formspike/builder';
import { nearestInsertionIndex } from '../formspike/dndGeometry';
import {
  customBlockAdapter, CustomBlockSource,
} from '../formspike/customBlocks';
import {
  PLUGIN_CATALOG, PluginManifest, findPlugin, instantiatePlugin,
  upgradePluginInstance, validatePluginManifest,
} from '../formspike/plugins';
import { PluginFrame, PluginHostEvent } from './PluginFrame';
import { resolveTemplateValue } from '../formspike/expression';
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
  effectiveComponentType,
  isContainerComponent,
  isDisplayComponent,
  layoutOffset,
  layoutSpan,
  Locale,
  ComponentStyle, PickerKind, resolveLabel, STYLE_CLASSES, StyleClass,
  ComponentValidation, FormAction, FORM_ACTION_KINDS, VALIDATION_TYPES,
  ATTACHMENT_ALLOW_DELETE, ATTACHMENT_PREVIEW_TYPES,
  AttachmentAllowDelete, AttachmentPreviewType, GalleryScopeType,
  FormTab, RecordBinding, PROPERTY_FIELD_TYPES, PropertyField,
  MiniChartKind, OrgChartNode, PRESENCE_STATES, PresenceState,
  PropertyFieldType, SplitterConfig, TabConfig, GridContainerConfig,
} from '../formspike/schema';
import {
  buttonPreset, componentClassName, componentCssStyle, contrastRatio,
  isButtonComponent, mockButtonClass, supportsStyle,
} from '../formspike/styling';
import {
  formatContextParams, parseContextParams,
} from '../formspike/actions';
import { AntdFormView } from './AntdFormView';
import { GridOverlay, GridHighlight } from './GridOverlay';
import { FormProblems } from './FormProblems';
import { PaletteTypeIcon } from './PaletteIcons';
import { CanonicalIcon } from '../icons';
import { AssignmentTargetPicker } from './assignment/AssignmentTargetPicker';
import {
  AssignmentTargetType, parseAssignmentTarget,
  serializeAssignmentTarget,
} from './assignment/assignmentTarget';
import { supportsRecordBinding } from '../formspike/recordBinding';
import { compilePattern } from '../formspike/validation';
import {
  bindingFieldOptions, buildLogicGroup, localizedMessage, LOGIC_OPS,
  LogicGroup, LogicOp, moveLogicRow, parseLogicGroup,
  VALIDATOR_PRESETS, withLocalizedMessage,
} from '../formspike/logicBinding';
import {
  RecordBindingEditor, ValueSourceEditor,
} from './RecordFieldEditors';
import { KanbanCalendarEditor } from './elements/KanbanCalendarEditor';
import {
  applyColumnFormatPreset, COLUMN_FORMAT_PRESETS, columnFormatPreset,
  ColumnFormatPreset, resetColumn,
} from '../formspike/tableChart';
import { AllocationPanelEditor } from './elements/AllocationPanelEditor';
import {
  DATE_FORMAT_PRESETS,
  type DateColumnConfig, type NumericColumnConfig,
} from '../formspike/columnFormat';

// Builder kéo-thả tự xây trên schema riêng (KHÔNG editor ngoài: editor đó sửa
// antd schema, còn nguồn sự thật ở đây là schema của mình). HTML5 drag-drop
// thuần, không thêm dependency.
// WYSIWYG: danh sách canvas kéo-thả nằm cạnh/trên preview antd thật
// (AntdFormView qua adapter) cập nhật trực tiếp — không overlay lên DOM của
// antd vì DOM đó do renderer sinh ra, overlay theo tọa độ sẽ vỡ khi antd
// đổi layout/theme. Canvas là nơi chọn/sắp xếp, preview là bản render thật.

type DragPayload =
  | { kind: 'palette'; type: ComponentType }
  | { kind: 'preset'; type: ComponentType; presetId: string }
  | { kind: 'block'; type: ComponentType; blockId: string }
  | { kind: 'plugin'; type: ComponentType; pluginId: string }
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
.form-builder-root{min-width:0;max-width:100%}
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
.form-builder-root .builder-prop-head{display:flex;align-items:center;gap:6px;flex-wrap:wrap;margin-bottom:8px}
.form-builder-root .builder-prop-search{margin-bottom:8px}
.form-builder-root .builder-prop-sections{display:flex;flex-direction:column}
.form-builder-root .builder-prop-section{display:flex;align-items:center;gap:6px;width:100%;justify-content:flex-start;font-weight:600;padding:8px 2px;border-top:1px solid var(--ds-border,#e5e7eb)}
.form-builder-root .builder-prop-section span:last-child{margin-left:auto}
.form-builder-root .builder-prop-section-body{padding:4px 0 10px}
.form-builder-root .builder-prop-fx-row{display:flex;gap:6px;align-items:center}
.form-builder-root .builder-prop-fx-row>*:first-child{flex:1;min-width:0}
.form-builder-root .builder-prop-fx-btn{font-style:italic;font-weight:700;min-width:30px}
.form-builder-root .builder-prop-fx-btn.active{color:var(--ds-primary,#2563eb)}
.form-builder-root .builder-prop-segmented{display:flex;gap:0}
.form-builder-root .builder-prop-segmented button{flex:1}
.form-builder-root .builder-prop-error{color:var(--ds-danger,#dc2626);font-size:12px;margin-top:4px}
/* R56 logic/binding/keyboard/states đồng bộ style R55 */
.form-builder-root .builder-logic-row{display:flex;flex-direction:row;flex-wrap:nowrap;gap:4px;align-items:center;margin-top:6px}
.form-builder-root .builder-logic-row>.ds-field{flex:1 1 0;min-width:0;width:auto;height:auto}
.form-builder-root .builder-logic-row .ds-text-field,.form-builder-root .builder-logic-row .ds-select-field{height:34px;min-height:34px;width:100%;flex:0 0 auto}
.form-builder-root .builder-link-btn{background:none;border:0;padding:2px 0;color:var(--ds-primary,#0f766e);font:inherit;font-size:12px;cursor:pointer;text-decoration:underline}
.form-builder-root :focus-visible{outline:2px solid var(--ds-accent,#14b8a6);outline-offset:2px;border-radius:6px}
.form-builder-root .builder-empty{border:1.5px dashed var(--ds-border,#cbd5e1);border-radius:12px;padding:28px 16px;text-align:center;color:var(--ds-text-muted,#4b5f68);background:var(--ds-surface-2,#f4faf8)}
.form-builder-root .builder-state-loading{border-radius:12px;padding:16px;background:linear-gradient(100deg,var(--ds-surface-2,#f4faf8) 40%,var(--ds-tint,#e2f4ef) 50%,var(--ds-surface-2,#f4faf8) 60%);background-size:200% 100%;animation:builder-shimmer 1.2s infinite;color:var(--ds-text-muted,#4b5f68);font-size:13px}
@keyframes builder-shimmer{to{background-position:-200% 0}}
@media (prefers-reduced-motion:reduce){.form-builder-root .builder-state-loading{animation:none}}
/* R48 boolean trong panel properties thành switch (Appsmith/SurveyJS),
   semantics checkbox native giữ nguyên cho a11y/test. */
.form-builder-root .builder-properties .ds-checkbox__input{appearance:none;-webkit-appearance:none;width:36px;height:20px;border-radius:999px;background:var(--ds-border,#d1d5db);position:relative;transition:background .15s;outline-offset:2px}
.form-builder-root .builder-properties .ds-checkbox__input::after{content:"";position:absolute;top:2px;left:2px;width:16px;height:16px;border-radius:50%;background:#fff;box-shadow:0 1px 2px rgba(0,0,0,.25);transition:left .15s}
.form-builder-root .builder-properties .ds-checkbox__input:checked{background:var(--ds-primary,#2563eb)}
.form-builder-root .builder-properties .ds-checkbox__input:checked::after{left:18px}
.form-builder-root .builder-prop-gutter{display:flex;gap:2px;align-items:center;flex:0 0 auto}
.form-builder-root .builder-prop-reset{position:relative;min-width:26px;padding:2px 4px;color:var(--ds-text-muted,#6b7280)}
.form-builder-root .builder-prop-reset .builder-prop-modified-dot{position:absolute;top:2px;right:2px;width:6px;height:6px;border-radius:50%;background:var(--ds-primary,#2563eb)}
.form-builder-root .builder-choice-drag{cursor:grab;color:var(--ds-text-muted,#6b7280);padding:4px 2px;user-select:none;touch-action:none}
.form-builder-root .builder-choice-drag:active{cursor:grabbing}
.form-builder-root .builder-option.drag-over{outline:1.5px dashed var(--ds-primary,#2563eb);outline-offset:2px}
.form-builder-root .builder-choice-row{display:flex;flex-wrap:wrap;gap:6px;align-items:flex-start;margin-top:6px}
.form-builder-root .builder-choice-row>.ds-field{flex:1 1 72px;min-width:0;width:auto;height:auto}
.form-builder-root .builder-choice-row .ds-text-field{height:36px;min-height:36px;flex:0 0 auto}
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
  /** Deploy từ ngoài builder (save-all ở shell): nonce tăng mỗi lần
   *  deploy thành công để builder xoá dirty + cập nhật version,
   *  tránh nhãn trạng thái nói dối sau khi shell đã deploy. */
  externalDeployed?: { nonce: number; version?: unknown };
  /** Đóng editor (nút đóng top bar): panel cha chuyển về tab Chạy form. */
  onClose?: () => void;
  /** Hợp nhất Page/Form: 'page' dùng palette page, ẩn outcomes,
   *  validate/deploy qua /api/pages. */
  modelType?: 'form' | 'page';
}

/** R123 properties container GridControl kiểu DockPanel UWP/MAUI. */
function GridContainerPropertyEditor({ value, onChange }: {
  value?: GridContainerConfig;
  onChange: (next: GridContainerConfig) => void;
}) {
  const patch = (next: Partial<GridContainerConfig>) => onChange({
    ...value, ...next,
  });
  const num = (raw: string) => (raw ? Number(raw) : undefined);
  return (
    <div className="grid-2" data-grid-container-props="true">
      <div className="field">
        <label htmlFor="prop-grid-dock">Dock (UWP/MAUI)</label>
        <SelectField id="prop-grid-dock" value={value?.dock ?? 'none'}
          onChange={(e) => patch({
            dock: e.target.value as GridContainerConfig['dock'] })}>
          <option value="none">Không dock</option>
          <option value="fill">Fill — chiếm phần còn lại</option>
          <option value="top">Top — neo trên</option>
          <option value="bottom">Bottom — neo dưới</option>
          <option value="left">Left — neo trái</option>
          <option value="right">Right — neo phải</option>
        </SelectField>
      </div>
      <div className="field">
        <label htmlFor="prop-grid-height-mode">Chiều cao container</label>
        <SelectField id="prop-grid-height-mode"
          value={value?.heightMode ?? 'auto'}
          onChange={(e) => patch({
            heightMode: e.target.value as GridContainerConfig['heightMode'] })}>
          <option value="auto">Tự động</option>
          <option value="fixed">Cố định (px)</option>
          <option value="percent">% form/page</option>
        </SelectField>
      </div>
      {value?.heightMode === 'fixed' && (
        <div className="field">
          <label htmlFor="prop-grid-height-px">Chiều cao (px)</label>
          <TextField id="prop-grid-height-px" type="number" min={120}
            value={value.heightPx ?? 420}
            onChange={(e) => patch({ heightPx: num(e.target.value) })} />
        </div>)}
      {value?.heightMode === 'percent' && (
        <div className="field">
          <label htmlFor="prop-grid-height-percent">Chiều cao (% form/page)</label>
          <TextField id="prop-grid-height-percent" type="number"
            min={5} max={100} value={value.heightPercent ?? 60}
            onChange={(e) => patch({ heightPercent: num(e.target.value) })} />
        </div>)}
      {(value?.dock === 'left' || value?.dock === 'right') && (
        <div className="field">
          <label htmlFor="prop-grid-width-percent">Chiều rộng (% form/page)</label>
          <TextField id="prop-grid-width-percent" type="number"
            min={5} max={100} value={value.widthPercent ?? 50}
            onChange={(e) => patch({ widthPercent: num(e.target.value) })} />
        </div>)}
      <div className="field">
        <label htmlFor="prop-grid-min-height">Chiều cao tối thiểu (px)</label>
        <TextField id="prop-grid-min-height" type="number" min={0}
          value={value?.minHeightPx ?? ''}
          onChange={(e) => patch({ minHeightPx: num(e.target.value) })} />
      </div>
      <div className="field">
        <label htmlFor="prop-grid-max-height">Chiều cao tối đa (px)</label>
        <TextField id="prop-grid-max-height" type="number" min={120}
          value={value?.maxHeightPx ?? ''}
          onChange={(e) => patch({ maxHeightPx: num(e.target.value) })} />
      </div>
    </div>
  );
}

export function FormBuilder({
  identity, locale, schema, onSchemaChange, handlers, onDeployed, onClose,
  externalDeployed, modelType = 'form',
}: FormBuilderProps) {
  const isPage = modelType === 'page';
  const [selectedId, setSelectedId] = useState<string | null>(null);
  // R54 multi-select: Shift/Ctrl-click chọn nhiều, thanh công cụ nhóm.
  const [selectedIds, setSelectedIds] = useState<string[]>([]);
  const selectComponent = (id: string, additive?: boolean) => {
    if (additive) {
      setSelectedIds((prev) => {
        const base = prev.length ? prev : (selectedId ? [selectedId] : []);
        return base.includes(id)
          ? base.filter((x) => x !== id) : [...base, id];
      });
      setSelectedId(id);
    } else {
      setSelectedIds([id]);
      setSelectedId(id);
    }
  };
  const [mode, setMode] = useState<'drag' | 'json'>('drag');
  const [editorText, setEditorText] = useState('');
  const [jsonError, setJsonError] = useState<string | null>(null);
  const [definitions, setDefinitions] = useState<FormDefinitionSummary[]>([]);
  const [openKey, setOpenKey] = useState('');
  const [newKey, setNewKey] = useState('');
  const [newName, setNewName] = useState('');
  const [problems, setProblems] = useState<FormProblem[] | null>(null);
  const [message, setMessage] = useState<string | null>(null);
  const [announce, setAnnounce] = useState('');
  useToastNotice(message, null, 'info');
  const [busy, setBusy] = useState(false);
  const [dropTarget, setDropTarget] = useState<DropTarget | null>(null);
  const [dragPayload, setDragPayload] = useState<DragPayload | null>(null);
  const dragRef = useRef<DragPayload | null>(null);
  const [paletteQuery, setPaletteQuery] = useState('');
  // UI loop v7.4 pilot: Cơ bản = Phổ biến + nhóm thường; Nâng cao
  // hiện thêm nhóm thành phần nâng cao và mở tab Nâng cao ở inspector.
  const [paletteMode, setPaletteMode] = useState<PaletteMode>('basic');
  // R45 Custom = block nhóm element: block mẫu + block user lưu
  // từ nhóm đang chọn (localStorage, prototype declarative).
  const [customBlocks, setCustomBlocks] = useState<CustomBlock[]>(() => {
    try {
      const raw = window.localStorage.getItem('builder-custom-blocks-v2')
        ?? window.localStorage.getItem('builder-custom-blocks');
      const saved = raw ? JSON.parse(raw) as Array<Partial<CustomBlock>
        & { root: FormComponent }> : [];
      return [...saved.filter((entry) => entry.root)
        .map((entry) => normalizeCustomBlock(entry)), ...STARTER_BLOCKS];
    } catch { return STARTER_BLOCKS; }
  });
  // R50: nguồn Custom thật hay mock/local — ghi rõ, không giả vờ server.
  const [customSource, setCustomSource] =
    useState<CustomBlockSource>('mock');
  const [customQuery, setCustomQuery] = useState('');
  const [collapsedCustomSections, setCollapsedCustomSections] =
    useState<Set<string>>(() => new Set(['workspace']));
  const [blockName, setBlockName] = useState('');
  const [blockDescription, setBlockDescription] = useState('');
  const [exposedChecked, setExposedChecked] = useState<Set<string>>(
    () => new Set());
  const [shareAccess, setShareAccess] = useState<
    Record<string, CustomBlockAccess>>({});
  const [blockError, setBlockError] = useState('');
  // R51 plugin host action mẫu: event plugin -> gán biến host +
  // phát sự kiện trang; trạng thái đo được ở inspector plugin.
  const [pluginHostState, setPluginHostState] = useState<
    Record<string, unknown>>({});
  const [pluginLastEvent, setPluginLastEvent] = useState('');
  useEffect(() => {
    const onPluginEvent = (event: Event) => {
      const detail = (event as CustomEvent<PluginHostEvent>).detail;
      if (!detail) return;
      const variable = String(detail.payload.variable ?? 'pluginStatus');
      const value = detail.payload.value ?? detail.event;
      setPluginHostState((prev) => ({ ...prev, [variable]: value }));
      setPluginLastEvent(`${detail.pluginId}:${detail.event}`);
      window.dispatchEvent(new CustomEvent('flowable:plugin-event',
        { detail }));
    };
    window.addEventListener('flowable:plugin-host-action', onPluginEvent);
    return () => window.removeEventListener(
      'flowable:plugin-host-action', onPluginEvent);
  }, []);
  useEffect(() => {
    let alive = true;
    customBlockAdapter.list().then((result) => {
      if (!alive) return;
      setCustomBlocks(result.blocks);
      setCustomSource(result.source);
    }).catch(() => { /* giữ local, banner mock đã ghi rõ */ });
    return () => { alive = false; };
  }, []);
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
  // P1-5a canvas phẳng: khung thành phần mặc định TẮT, chrome chỉ
  // hiện khi hover/chọn/focus; bật tay khi cần xem cấu trúc.
  const [showFrames, setShowFrames] = useState(false);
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
  const [treeQuery, setTreeQuery] = useState('');
  const [collapsed, setCollapsed] = useState<Set<string>>(new Set());
  const [treeDropId, setTreeDropId] = useState<string | null>(null);
  const [dirty, setDirty] = useState(false);
  const [deployedVersion, setDeployedVersion] = useState<unknown>(null);
  const schemaRef = useRef(schema);
  schemaRef.current = schema;
  // Save-all ở shell deploy thay builder: đồng bộ dirty/version.
  const externalDeployedNonce = externalDeployed?.nonce ?? 0;
  useEffect(() => {
    if (externalDeployedNonce > 0) {
      setDirty(false);
      deployedSnapshotRef.current = schemaRef.current;
      if (externalDeployed?.version != null) {
        setDeployedVersion(externalDeployed.version);
      }
    }
    // Chỉ chạy khi nonce đổi (một lần deploy ngoài mới).
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [externalDeployedNonce]);
  // Ctrl+S gọi deploy mới nhất mà không cần handler phím phụ thuộc
  // closure deploy (định nghĩa phía dưới).
  const deployRef = useRef<() => Promise<void>>(async () => {});
  // Snapshot schema lần deploy/mở gần nhất để modal Thay đổi so diff
  // thành phần thêm/sửa/xoá trước khi triển khai (v7.4).
  const deployedSnapshotRef = useRef<FormSchema | null>(null);
  const [diffOpen, setDiffOpen] = useState(false);
  // Schema sạch (mới load từ backend/deep-link, chưa sửa) là baseline
  // diff; bắt đầu sửa (dirty) thì snapshot đóng băng tại bản đã deploy.
  useEffect(() => {
    if (!dirty) deployedSnapshotRef.current = schema;
  }, [dirty, schema]);
  // Undo/redo: stack schema trước mỗi thay đổi; gõ liên tục (<700ms) gộp một bước.
  const undoStack = useRef<FormSchema[]>([]);
  const redoStack = useRef<FormSchema[]>([]);
  const lastHistoryPush = useRef(0);
  const [historyCounts, setHistoryCounts] = useState({ undo: 0, redo: 0 });
  const syncHistoryCounts = () => setHistoryCounts({
    undo: undoStack.current.length, redo: redoStack.current.length,
  });

  const previewSchema = useDeferredValue(schema);
  // Property search: lọc field panel phải theo tên label.
  useEffect(() => {
    const foldProp = (v: string) => v.toLowerCase()
      .normalize('NFD').replace(/[\u0300-\u036f]/g, '')
      .replace(/đ/g, 'd');
    const q = foldProp(propQuery.trim());
    document.querySelectorAll<HTMLElement>('.builder-properties .field')
      .forEach((field) => {
        const text = foldProp(
          field.querySelector('label')?.textContent ?? '');
        // R47: tìm theo section (Sự kiện/Dữ liệu...) hiện cả
        // section khớp, không chỉ hàng có nhãn chứa từ khoá.
        const body = field.closest('.builder-prop-section-body');
        const header = body?.previousElementSibling;
        const sectionText = header?.classList
          .contains('builder-prop-section')
          ? foldProp(header.textContent ?? '') : '';
        field.style.display = !q || text.includes(q)
          || sectionText.includes(q) ? '' : 'none';
      });
  }, [propQuery, selectedId]);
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
    () => reconcilePreviewData(
      previewDataRef.current, previewSchemaRef.current, previewSchema),
    // Chỉ tính lại khi schema preview đổi; dữ liệu nhập nằm trong ref.
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [previewSchema, previewNonce],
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
    const now = Date.now();
    if (now - lastHistoryPush.current >= 700) {
      undoStack.current = [...undoStack.current.slice(-49), schema];
      redoStack.current = [];
      syncHistoryCounts();
    }
    lastHistoryPush.current = now;
    setDirty(true);
    onSchemaChange(next, { dirty: true });
  };
  const undo = useCallback(() => {
    const previous = undoStack.current[undoStack.current.length - 1];
    if (!previous) return;
    undoStack.current = undoStack.current.slice(0, -1);
    redoStack.current = [...redoStack.current, schema];
    lastHistoryPush.current = 0;
    syncHistoryCounts();
    setDirty(true);
    onSchemaChange(previous, { dirty: true });
    setSelectedId((current) => (current
      && findComponent(previous.components, current) ? current : null));
  }, [schema, onSchemaChange]);
  const redo = useCallback(() => {
    const next = redoStack.current[redoStack.current.length - 1];
    if (!next) return;
    redoStack.current = redoStack.current.slice(0, -1);
    undoStack.current = [...undoStack.current, schema];
    lastHistoryPush.current = 0;
    syncHistoryCounts();
    setDirty(true);
    onSchemaChange(next, { dirty: true });
    setSelectedId((current) => (current
      && findComponent(next.components, current) ? current : null));
  }, [schema, onSchemaChange]);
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
        // Không có lưu nháp cho Page/Form: Ctrl+S = Triển khai như
        // nút Deploy (cùng ngữ nghĩa save-all của shell), chặn hộp
        // thoại lưu trang của trình duyệt kể cả khi đang gõ.
        event.preventDefault();
        if (!busy) void deployRef.current();
      } else if (event.key === 'Escape' && !editing && selectedId
        && !target?.closest('.ant-modal, .ant-dropdown,'
          + ' .ant-select-dropdown, [role="dialog"], [role="menu"]')) {
        setSelectedId(null);
      } else if (mod && event.key.toLowerCase() === 'z' && !event.shiftKey) {
        if (!editing) { event.preventDefault(); undo(); }
      } else if (mod && (event.key.toLowerCase() === 'y'
        || (event.key.toLowerCase() === 'z' && event.shiftKey))) {
        if (!editing) { event.preventDefault(); redo(); }
      } else if (mod && event.key.toLowerCase() === 'd') {
        if (!editing && selectedId) { event.preventDefault(); duplicateSelected(); }
      } else if ((event.key === 'Delete' || event.key === 'Backspace')
        && !editing && selectedId) {
        event.preventDefault(); removeSelected();
      } else if (event.altKey && ['i', 'p', 'c'].includes(
        event.key.toLowerCase())) {
        // R56 rút ngắn Tab: Alt+I tới inspector, Alt+P tìm palette,
        // Alt+C về element đang chọn trên canvas.
        event.preventDefault();
        const key = event.key.toLowerCase();
        const target = key === 'i'
          ? document.querySelector<HTMLElement>(
            '.builder-properties input, .builder-properties select,'
            + ' .builder-properties button')
          : key === 'p'
            ? document.querySelector<HTMLElement>(
              '.builder-palette-search input, .builder-palette-search')
            : document.querySelector<HTMLElement>(
              '.builder-item.selected, .builder-canvas');
        target?.focus();
        target?.scrollIntoView({ block: 'nearest' });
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
  }, [undo, redo, duplicateSelected, removeSelected, selectedId, schema, busy]);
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

  const addComponentAt = (
    component: FormComponent, target?: DropTarget,
  ) => {
    const drop = target
      ?? { parentId: null, index: schema.components.length };
    const parent = drop.parentId
      ? findComponent(schema.components, drop.parentId) : null;
    if (!canInsertInto(parent?.type ?? null, component.type)) {
      setMessage(tr('formBuilder.cannotPlaceInside',
        [component.type, parent?.type ?? 'form']));
      return;
    }
    applyComponents(insertComponentAt(
      schema.components, component, drop.parentId, drop.index,
      drop.tabIndex, drop.listKey));
    setSelectedId(component.id);
  };
  const addPreset = (presetId: string, target?: DropTarget) =>
    addComponentAt(createPresetComponent(presetId, schema.components),
      target);
  const addBlock = (blockId: string, target?: DropTarget) => {
    const block = customBlocks.find((entry) => entry.id === blockId);
    if (block) {
      addComponentAt(instantiateBlock(block, schema.components), target);
    }
  };
  const addPlugin = (pluginId: string, target?: DropTarget) => {
    const plugin = findPlugin(pluginId);
    if (!plugin) return;
    const errors = validatePluginManifest(plugin);
    if (errors.length) {
      setBlockError(`Plugin ${pluginId}: ${errors.join('; ')}`);
      return;
    }
    addComponentAt(instantiatePlugin(plugin, schema.components), target);
  };
  const saveSelectedAsBlock = async () => {
    if (!selected) return;
    const name = blockName.trim()
      || resolveLabel(selected.label, locale) || selected.type;
    const exposedProps = suggestExposedProps(selected)
      .filter((entry) => exposedChecked.has(entry.prop.key))
      .map((entry) => entry.prop);
    const block = makeCustomBlock(detachBlock(selected), name, {
      description: blockDescription.trim() || undefined,
      exposedProps, owner: identity.user,
    });
    try {
      const result = await customBlockAdapter.create(block);
      setCustomBlocks(result.blocks);
      setCustomSource(result.source);
      setBlockError('');
      setBlockName('');
      setBlockDescription('');
      setMessage(tr('formBuilder.blockSaved', [name]));
    } catch (error) {
      setBlockError(describeError(error));
    }
  };
  const shareBlock = async (block: CustomBlock) => {
    const access = shareAccess[block.id] ?? 'use';
    try {
      const result = await customBlockAdapter.share(block.id, access);
      setCustomBlocks(result.blocks);
      setCustomSource(result.source);
      setBlockError('');
      setMessage(tr('formBuilder.blockShared', [access]));
    } catch (error) {
      setBlockError(describeError(error));
    }
  };
  const deleteBlock = async (block: CustomBlock) => {
    try {
      const result = await customBlockAdapter.remove(block.id);
      setCustomBlocks(result.blocks);
      setCustomSource(result.source);
      setBlockError('');
    } catch (error) {
      setBlockError(describeError(error));
    }
  };
  // R50 inspector block: detach giữ cấu hình, nâng version tường minh,
  // sửa block lưu thành version mới (instance pin cũ không đổi).
  const detachSelectedBlock = () => {
    if (selected) patchSelected({ ...detachBlock(selected),
      customBlock: undefined, customBlockRef: undefined });
  };
  const upgradeSelectedBlock = () => {
    if (!selected?.customBlockRef) return;
    const latest = customBlocks.find(
      (block) => block.id === selected.customBlockRef?.blockId);
    if (!latest) return;
    const others = schema.components.filter(
      (entry) => entry.id !== selected.id);
    let upgraded = instantiateBlock(latest, others);
    for (const prop of latest.exposedProps) {
      const value = selected.customBlockRef.values?.[prop.key];
      if (value !== undefined) {
        upgraded = applyExposedProp(upgraded, prop, value);
      }
    }
    patchSelected({ ...upgraded, id: selected.id });
  };
  const saveSelectedBlockVersion = async () => {
    if (!selected?.customBlockRef) return;
    const block = customBlocks.find(
      (entry) => entry.id === selected.customBlockRef?.blockId);
    if (!block) return;
    try {
      const result = await customBlockAdapter.update({
        ...block, root: detachBlock(selected),
      });
      setCustomBlocks(result.blocks);
      setCustomSource(result.source);
      setBlockError('');
      setMessage(tr('formBuilder.blockSaved',
        [resolveLabel(block.name, locale)]));
    } catch (error) {
      setBlockError(describeError(error));
    }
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
    if (drag.kind === 'preset') {
      addPreset(drag.presetId, target);
      return;
    }
    if (drag.kind === 'block') {
      addBlock(drag.blockId, target);
      return;
    }
    if (drag.kind === 'plugin') {
      addPlugin(drag.pluginId, target);
      return;
    }
    const parent = target.parentId
      ? findComponent(schema.components, target.parentId)
      : null;
    if (!canInsertInto(parent?.type ?? null, drag.type)) {
      setMessage(tr('formBuilder.cannotPlaceInside', [drag.type, parent?.type ?? 'form'])
        + tr('formBuilder.noContainerNestingInsideASubform'));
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

  /* R36 DnD thật bằng Pointer Events (Robert 08:01 cho phép thư viện;
     spike chọn engine tự viết sau cùng resolver vì @dnd-kit/core
     6.x đóng băng 12/2024 và mô hình sortable không khớp cây lồng
     nhau + lưới 12 cột — xem pageform-canvas-dnd-technique).
     Hành vi: kéo từ palette/element, thả mọi điểm chèn gồm khe hở,
     cột trống cạnh span<12, giấy trống; phân biệt vào trong container
     (vùng danh sách lồng) vs cạnh container (ngoài danh sách lồng);
     ghost + placeholder + chip lý do khi từ chối, auto-scroll mép,
     Esc huỷ, touch qua pointer events, schema commit một lần khi
     thả, trạng thái kéo nằm ngoài React tree (chỉ dropTarget đổi
     khi điểm chèn đổi) nên không re-render toàn canvas mỗi move. */
  const suppressClickUntil = useRef(0);
  const startPointerDrag = (
    event: React.PointerEvent, payload: DragPayload, label: string,
  ) => {
    if (event.button !== undefined && event.button !== 0) return;
    const startX = event.clientX;
    const startY = event.clientY;
    let active = false;
    let ghost: HTMLDivElement | null = null;
    let ghostRoot: Root | null = null;
    let placeholder: HTMLDivElement | null = null;
    let chip: HTMLDivElement | null = null;
    let snap: HTMLDivElement | null = null;
    let current: DropTarget | null = null;
    let currentValid = false;
    let lastKey = '';
    const sourceEl = payload.kind === 'move'
      ? document.querySelector(
        `.builder-item[data-component-id="${payload.id}"]`) as HTMLElement | null
      : null;

    const resolveAt = (x: number, y: number) => {
      const lists = [...document.querySelectorAll<HTMLElement>(
        '.builder-canvas[data-drop-list], .builder-nested[data-drop-list]')]
        .filter((el) => el.getBoundingClientRect().width > 0);
      if (!lists.length) return null;
      const containing = lists.filter((el) => {
        const r = el.getBoundingClientRect();
        return x >= r.left && x <= r.right && y >= r.top && y <= r.bottom;
      });
      // Danh sách sâu nhất chứa con trỏ thắng (vào trong container);
      // ngoài danh sách lồng thì danh sách cha quyết định (cạnh
      // container). Ngoài mọi danh sách nhưng trên giấy: danh sách
      // gốc gần nhất, chèn theo điểm gần nhất.
      const list = containing.sort((a, b) =>
        Number(b.dataset.dropDepth ?? 0) - Number(a.dataset.dropDepth ?? 0))[0]
        ?? lists.find((el) => el.dataset.dropDepth === '0') ?? lists[0];
      const items = [...list.querySelectorAll<HTMLElement>(
        ':scope > .builder-item')];
      const rects = items.map((el) => el.getBoundingClientRect());
      const index = nearestInsertionIndex(rects, x, y);
      const parentId = list.dataset.dropParent || null;
      const parentType = (list.dataset.dropParentType || null) as
        ComponentType | null;
      const insideOwn = Boolean(sourceEl && list !== sourceEl
        && sourceEl.contains(list));
      const valid = !insideOwn && canInsertInto(parentType, payload.type);
      const target: DropTarget = {
        parentId,
        tabIndex: list.dataset.dropTab
          ? Number(list.dataset.dropTab) : undefined,
        listKey: (list.dataset.dropListkey || undefined) as
          DropTarget['listKey'],
        index,
      };
      const listRect = list.getBoundingClientRect();
      const anchorRect = items[index]?.getBoundingClientRect()
        ?? items[items.length - 1]?.getBoundingClientRect() ?? listRect;
      const top = items[index]
        ? anchorRect.top - 17
        : anchorRect.bottom + 4;
      const parentLabel = parentId
        ? document.querySelector(
          `.builder-item[data-component-id="${parentId}"]`)
          ?.getAttribute('aria-label') : null;
      return { target, valid, top,
        left: Math.max(listRect.left, anchorRect.left),
        width: Math.min(listRect.width, Math.max(120, anchorRect.width)),
        parentLabel };
    };

    const cleanup = () => {
      ghostRoot?.unmount(); ghostRoot = null;
      ghost?.remove(); placeholder?.remove(); chip?.remove(); snap?.remove();
      sourceEl?.removeAttribute('data-dragging');
      document.body.classList.remove('builder-dragging');
      window.removeEventListener('pointermove', onMove);
      window.removeEventListener('pointerup', onUp);
      window.removeEventListener('keydown', onKey, true);
    };
    const cancel = () => { cleanup(); endDrag(); };
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape' && active) {
        e.preventDefault(); e.stopPropagation(); cancel();
      }
    };
    const autoScroll = (x: number, y: number) => {
      const edge = 56;
      const dy = y < edge ? -14 : y > window.innerHeight - edge ? 14 : 0;
      const dx = x < edge ? -14 : x > window.innerWidth - edge ? 14 : 0;
      if (dx || dy) window.scrollBy(dx, dy);
      const scroller = document.elementFromPoint(x, y)
        ?.closest('.builder-palette, .builder-properties') as HTMLElement | null;
      if (scroller) {
        const r = scroller.getBoundingClientRect();
        if (y < r.top + edge) scroller.scrollTop -= 14;
        else if (y > r.bottom - edge) scroller.scrollTop += 14;
      }
    };
    const onMove = (e: PointerEvent) => {
      if (!active) {
        if (Math.hypot(e.clientX - startX, e.clientY - startY) < 6) return;
        active = true;
        dragRef.current = payload;
        setDragPayload(payload);
        document.body.classList.add('builder-dragging');
        sourceEl?.setAttribute('data-dragging', 'true');
        // R44 drag preview chính xác: ghost là chính component
        // sẽ render trên canvas (clone element khi di chuyển;
        // render CanvasMock của component mới khi kéo từ palette,
        // đúng span), không còn chỉ nhãn chữ.
        ghost = document.createElement('div');
        ghost.className = 'builder-pointer-ghost builder-drag-preview';
        ghost.dataset.dragPreview = payload.type;
        // R76 FormEngine: control gốc đơn ghost co ôm control,
        // không rộng hết span như hộp bao (button Gửi hồ sơ).
        if (['checkbox','switch','radio','checkboxGroup','button',
          'actionButton','createInstanceButton','userEventListenerButton',
          'expressionButton','serviceButton','work-action','link',
          'badge','rating'].includes(payload.type)) {
          ghost.dataset.single = 'true';
        }
        if (sourceEl) {
          const rect = sourceEl.getBoundingClientRect();
          ghost.style.width = `${Math.round(rect.width)}px`;
          const clone = sourceEl.cloneNode(true) as HTMLElement;
          clone.classList.remove('selected');
          clone.removeAttribute('data-dragging');
          clone.querySelectorAll(
            '.builder-floating-toolbar, .builder-resize-handle, '
            + '.builder-resize-handle-left, .builder-span-badge')
            .forEach((el) => el.remove());
          ghost.appendChild(clone);
        } else {
          const component = payload.kind === 'preset'
            ? createPresetComponent(payload.presetId, schema.components)
            : payload.kind === 'block'
              ? instantiateBlock(
                customBlocks.find((entry) => entry.id === payload.blockId)
                  ?? STARTER_BLOCKS[0], schema.components)
              : payload.kind === 'plugin'
                ? instantiatePlugin(
                  findPlugin(payload.pluginId) ?? PLUGIN_CATALOG[0],
                  schema.components)
              : createComponent(payload.type, schema.components);
          const canvas = document.querySelector(
            '.builder-canvas[data-drop-list]') as HTMLElement | null;
          const canvasW = canvas?.getBoundingClientRect().width ?? 720;
          const span = component.span ?? 12;
          ghost.style.width = `${Math.round(Math.max(200,
            Math.min(560, canvasW * span / 12)))}px`;
          const head = document.createElement('span');
          head.className = 'builder-drag-preview-label';
          head.textContent = label;
          ghost.appendChild(head);
          const mount = document.createElement('div');
          ghost.appendChild(mount);
          ghostRoot = createRoot(mount);
          ghostRoot.render(
            <CanvasMock component={component} locale={locale}
              currentUser={identity.user} />);
        }
        document.body.appendChild(ghost);
        placeholder = document.createElement('div');
        placeholder.className = 'builder-drop-placeholder';
        document.body.appendChild(placeholder);
        chip = document.createElement('div');
        chip.className = 'builder-drop-chip';
        document.body.appendChild(chip);
        // R75 WPF chọn lọc: snapline căn mép/tâm + nhãn khoảng
        // cách margin khi kéo; grid rails 12 cột đã bật khi kéo
        // (showGrid || dragPayload). Không adorner rối.
        snap = document.createElement('div');
        snap.className = 'builder-snap-overlay';
        snap.setAttribute('aria-hidden', 'true');
        document.body.appendChild(snap);
      }
      e.preventDefault();
      autoScroll(e.clientX, e.clientY);
      if (ghost) {
        ghost.style.transform =
          `translate(${e.clientX + 14}px, ${e.clientY + 16}px)`;
      }
      const resolved = resolveAt(e.clientX, e.clientY);
      if (!resolved) return;
      current = resolved.target;
      currentValid = resolved.valid;
      const key = dropKey(current) + String(currentValid);
      if (key !== lastKey) {
        lastKey = key;
        setDropTarget(currentValid ? current : null);
      }
      if (placeholder) {
        placeholder.style.transform =
          `translate(${resolved.left}px, ${resolved.top}px)`;
        placeholder.style.width = ghost
          ? `${ghost.getBoundingClientRect().width}px`
          : `${resolved.width}px`;
        placeholder.style.height = ghost
          ? `${Math.max(30, Math.min(220,
            ghost.getBoundingClientRect().height))}px`
          : '30px';
        placeholder.classList.toggle('invalid', !resolved.valid);
      }
      if (snap && ghost) {
        const gr = ghost.getBoundingClientRect();
        const canvas = document.querySelector(
          '.builder-canvas[data-drop-list]') as HTMLElement | null;
        const cr = canvas?.getBoundingClientRect();
        if (cr) {
          const others = [...document.querySelectorAll<HTMLElement>(
            '.builder-canvas > .builder-item')]
            .filter((el) => el !== sourceEl)
            .map((el) => el.getBoundingClientRect());
          const vCands = [cr.left, cr.left + cr.width / 2, cr.right,
            ...others.flatMap((r) => [r.left, r.left + r.width / 2, r.right])];
          const hCands = [cr.top, ...others.flatMap(
            (r) => [r.top, r.top + r.height / 2, r.bottom])];
          const near = (vals: number[], cands: number[]) => {
            let best: number | null = null; let bd = 7;
            for (const v of vals) for (const c of cands) {
              const d = Math.abs(v - c);
              if (d < bd) { bd = d; best = c; }
            }
            return best;
          };
          const vx = near([gr.left, gr.left + gr.width / 2, gr.right], vCands);
          const hy = near([gr.top, gr.top + gr.height / 2, gr.bottom], hCands);
          const ml = Math.max(0, Math.round(gr.left - cr.left));
          const mt = Math.max(0, Math.round(gr.top - cr.top));
          snap.innerHTML =
            (vx !== null ? `<i class="builder-snap-v" style="left:${vx}px;top:${cr.top}px;height:${cr.height}px"></i>` : '')
            + (hy !== null ? `<i class="builder-snap-h" style="top:${hy}px;left:${cr.left}px;width:${cr.width}px"></i>` : '')
            + `<span class="builder-snap-dist" style="left:${gr.left}px;top:${gr.bottom + 6}px">↔ ${ml}px · ↕ ${mt}px</span>`;
          snap.dataset.snapV = vx !== null ? '1' : '';
          snap.dataset.snapH = hy !== null ? '1' : '';
        }
      }
      if (chip) {
        chip.textContent = resolved.valid
          ? (resolved.parentLabel
            ? `→ ${resolved.parentLabel}` : `#${current.index + 1}`)
          : tr('formBuilder.cannotDropHere');
        chip.classList.toggle('invalid', !resolved.valid);
        chip.style.transform =
          `translate(${resolved.left}px, ${resolved.top - 26}px)`;
      }
    };
    const onUp = () => {
      const wasActive = active;
      const target = current;
      const valid = currentValid;
      cleanup();
      if (!wasActive) return;
      suppressClickUntil.current = Date.now() + 250;
      if (target && valid) onDropAt(target);
      else endDrag();
    };
    window.addEventListener('pointermove', onMove, { passive: false });
    window.addEventListener('pointerup', onUp);
    window.addEventListener('keydown', onKey, true);
  };

  const openDefinition = async () => {
    if (!openKey) return;
    setBusy(true);
    setMessage(null);
    try {
      const payload = isPage
        ? await workApi.getPageDefinition(identity, openKey)
        : await workApi.getFormDefinition(identity, openKey);
      const definition = isPage
        ? normalizeUnifiedPageDefinition(payload, openKey)
        : normalizeFormDefinition(payload, openKey);
      if (!definition) {
        setMessage(tr('formBuilder.definitionBackendReturnedAPayloadWithoutComponents', [openKey]));
        return;
      }
      undoStack.current = []; redoStack.current = []; syncHistoryCounts();
      setDirty(false);
      deployedSnapshotRef.current = definition;
      setDeployedVersion((payload as { version?: unknown })?.version ?? null);
      onSchemaChange(definition, { dirty: false });
      resetPreviewData();
      setSelectedId(null);
      setProblems(null);
      const version = (payload as { version?: unknown })?.version;
      setMessage(tr('formBuilder.openedVFromTheBackendForEditing', [openKey, version ?? '?']));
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
    const blank: FormSchema = {
      key,
      name: { vi: name, en: name },
      // Định nghĩa mới mặc định ngữ nghĩa biểu thức v2 (GĐ1); mở/sửa
      // định nghĩa cũ không tự nâng cờ (thiếu cờ = v1).
      expressionSemanticsVersion: 2,
      components: [createComponent('text', [])],
      outcomes: isPage ? []
        : [{ value: 'submit', label: { vi: 'Gửi', en: 'Submit' }, primary: true }],
      ...(isPage ? { modelType: 'page' as const, schemaVersion: 2 } : {}),
    };
    setDeployedVersion(null);
    deployedSnapshotRef.current = null;
    applySchema(blank);
    resetPreviewData();
    setSelectedId(blank.components[0].id);
    setProblems(null);
    setMessage(tr('formBuilder.createdNewFormLocallyDeployToSave', [key])
      + tr('formBuilder.ifTheKeyAlreadyExistsDeployCreates'));
  };

  const validate = async () => {
    setBusy(true);
    setMessage(null);
    try {
      const body = isPage
        ? await workApi.validatePageDefinition(identity, schema as never)
        : await workApi.validateFormDefinition(identity, schema);
      const found = extractProblems(body);
      setProblems(found);
      setMessage(found.length === 0 ? tr('formBuilder.definitionIsValid') : null);
    } catch (error) {
      if (error instanceof FormApiError && error.problems.length > 0) {
        setProblems(error.problems);
        setMessage(tr('formBuilder.validationFailedHTTP', [error.status]));
      } else {
        setProblems(null);
        setMessage(tr('formBuilder.validationFailed', [describeError(error)]));
      }
    } finally {
      setBusy(false);
    }
  };

  const deploy = async () => {
    // R54: chặn deploy thiếu cấu hình nguồn/hành động, lỗi tiếng
    // Việt đúng trường, chọn ngay element lỗi đầu tiên.
    const configIssues = deployConfigIssues(schema.components);
    if (configIssues.length > 0) {
      setProblems(configIssues.map((issue) => ({ description: issue.message })));
      setSelectedId(configIssues[0].componentId);
      setMessage(`Chưa triển khai được: ${configIssues[0].message}`);
      return;
    }
    setBusy(true);
    setMessage(null);
    try {
      const body = isPage
        ? await workApi.deployPageDefinition(identity, schema as never)
        : await workApi.deployFormDefinition(identity, schema);
      const deployed = (isPage
        ? normalizeUnifiedPageDefinition(body, schema.key)
        : normalizeFormDefinition(body, schema.key)) ?? schema;
      const version = (body as { version?: unknown })?.version;
      undoStack.current = []; redoStack.current = []; syncHistoryCounts();
      setDirty(false); setDeployedVersion(version ?? null);
      deployedSnapshotRef.current = deployed;
      setDiffOpen(false);
      onSchemaChange(deployed, { dirty: false });
      setProblems([]);
      setMessage(tr('formBuilder.deployedVersion', [
        singleTextValue(deployed.name) || deployed.key,
        version ?? tr('formBuilder.new')]));
      onDeployed?.(deployed, version);
      void refreshDefinitions();
    } catch (error) {
      if (error instanceof FormApiError && error.problems.length > 0) {
        setProblems(error.problems);
      }
      setMessage(tr('formBuilder.deployFailed', [describeError(error)]));
    } finally {
      setBusy(false);
    }
  };

  // Có snapshot + đang dirty: xem Thay đổi trước, xác nhận mới deploy.
  // Chưa từng deploy/mở từ backend: deploy thẳng như cũ.
  const requestDeploy = async () => {
    // R59: thiếu cấu hình chặn ngay, trước modal diff — user sửa
    // đúng trường trước, không xác nhận diff rồi mới bị chặn.
    if (deployConfigIssues(schema.components).length > 0) {
      await deploy();
      return;
    }
    if (dirty && deployedSnapshotRef.current) {
      setDiffOpen(true);
      return;
    }
    await deploy();
  };
  deployRef.current = requestDeploy;

  // Diff thành phần so với snapshot đã deploy; chỉ tính khi modal
  // mở để tránh stringify toàn bộ cây mỗi render.
  const componentDiff = useMemo(() => {
    if (!diffOpen) return null;
    const snapshot = deployedSnapshotRef.current;
    if (!snapshot) return null;
    return diffComponents(snapshot.components, schema.components);
  }, [diffOpen, schema]);

  const switchMode = (next: 'drag' | 'json') => {
    if (next === 'json') {
      setEditorText(JSON.stringify(schema, null, 2));
      setJsonError(null);
    }
    setMode(next);
  };


  // Tree panel: cây cấu trúc component, click chọn đồng bộ canvas,
  // expand/collapse container, tìm kiếm không dấu (giữ tổ tiên của kết quả),
  // kéo node thả lên node khác = chèn trước, thả lên container = đưa vào trong.
  const fold = (v: string) => v.toLowerCase().normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '').replace(/đ/g, 'd');
  const treeMatches = (component: FormComponent): boolean => {
    const q = fold(treeQuery.trim());
    if (!q) return true;
    const self = fold(`${resolveLabel(component.label, 'vi')} `
      + `${resolveLabel(component.label, 'en')} ${component.type} `
      + `${component.variable ?? ''}`).includes(q);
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

  const renderPaletteTile = (item: (typeof PALETTE)[number]) => (
    <Tooltip key={item.type} title={resolveLabel(item.label, locale)}
      mouseEnterDelay={0.4}>
      <Btn variant="ghost" className="builder-palette-tile" data-align-item aria-label={resolveLabel(item.label, locale)} onPointerDown={(event) => startPointerDrag(event, { kind: 'palette', type: item.type }, resolveLabel(item.label, locale))} onClick={() => { if (Date.now() < suppressClickUntil.current) return; addFromPalette(item.type); }}>
        <span className="builder-palette-tile-icon" aria-hidden>
          <PaletteTypeIcon type={item.type} />
        </span>
        <span className="builder-palette-tile-label">
          {shortPaletteLabel(item, locale)}
        </span>
      </Btn>
    </Tooltip>
  );
  // R46: không còn mục Mẫu nhanh thường trực ở panel trái —
  // panel trái chỉ control gốc. Tile này chỉ hiện trong kết quả
  // tìm kiếm theo từ đồng nghĩa (gõ "cccd", "số điện thoại",
  // "email", "tiền"): control gốc kèm Loại sẽ áp, kéo/bấm tạo
  // primitive đã đặt Loại tương ứng ở properties.
  const presetBaseName = (type: ComponentType) => locale === 'en'
    ? ({ text: 'Input', number: 'Number input', date: 'Date',
        select: 'Select', button: 'Button', datatable: 'Table',
        chart: 'Chart', panel: 'Panel',
      } as Partial<Record<ComponentType, string>>)[type]
      ?? type
    : ({ text: 'Ô nhập', number: 'Ô số', date: 'Ngày',
        select: 'Chọn một', button: 'Nút', datatable: 'Bảng',
        chart: 'Biểu đồ', panel: 'Khung nhóm',
      } as Partial<Record<ComponentType, string>>)[type]
      ?? type;
  const renderPresetTile = (preset: ReturnType<typeof searchDataPresets>[number]) => {
    const tileLabel = `${presetBaseName(preset.baseType)} — ${
      resolveLabel(preset.label, locale)}`;
    return (
    <Tooltip key={preset.id}
      title={`${tileLabel} · ${preset.baseType}`}
      mouseEnterDelay={0.4}>
      <Btn variant="ghost" className="builder-palette-tile builder-preset-tile"
        data-preset-id={preset.id}
        aria-label={tileLabel}
        onPointerDown={(event) => startPointerDrag(event,
          { kind: 'preset', type: preset.baseType, presetId: preset.id },
          tileLabel)}
        onClick={() => {
          if (Date.now() < suppressClickUntil.current) return;
          addPreset(preset.id);
        }}>
        <span className="builder-palette-tile-icon" aria-hidden>
          <PaletteTypeIcon type={preset.baseType} />
        </span>
        <span className="builder-palette-tile-label">
          {tileLabel}
        </span>
      </Btn>
    </Tooltip>
    );
  };
  const renderBlockTile = (block: CustomBlock) => {
    const childCount = countBlockElements(block);
    return (
      <div key={block.id} className="builder-block-card">
        <Btn variant="ghost"
          className="builder-block-tile" data-block-id={block.id}
          data-block-category={block.category}
          aria-label={resolveLabel(block.name, locale)}
          onPointerDown={(event) => startPointerDrag(event,
            { kind: 'block', type: block.root.type, blockId: block.id },
            resolveLabel(block.name, locale))}
          onClick={() => {
            if (Date.now() < suppressClickUntil.current) return;
            addBlock(block.id);
          }}>
          {/* Thumbnail render thật từ definition (mini render),
              không phải icon/ảnh giả. */}
          <span className="builder-block-thumb" aria-hidden>
            <span className="builder-block-thumb-inner">
              {(block.root.components ?? [block.root]).slice(0, 4)
                .map((child) => (
                  <span key={child.id} className="builder-block-thumb-row">
                    <span>{resolveLabel(child.label, locale)}</span>
                    <CanvasMock component={child} locale={locale}
                      currentUser={identity.user} />
                  </span>
                ))}
            </span>
          </span>
          <span className="builder-block-tile-name">
            {resolveLabel(block.name, locale)}
          </span>
          <span className="builder-block-tile-meta">
            {tr('formBuilder.blockElements', [childCount])}
            {' · '}{tr('formBuilder.blockVersion', [block.version])}
          </span>
          {block.description && (
            <span className="builder-block-tile-meta builder-block-desc"
              title={resolveLabel(block.description, locale)}>
              {resolveLabel(block.description, locale)}
            </span>
          )}
        </Btn>
        {block.category === 'mine' && (
          <div className="builder-block-share">
            <SelectField aria-label={tr('formBuilder.blockShare')}
              value={shareAccess[block.id] ?? 'use'}
              onChange={(event) => setShareAccess((prev) => ({
                ...prev,
                [block.id]: event.target.value as CustomBlockAccess,
              }))}>
              <option value="view">{tr('formBuilder.blockAccessView')}</option>
              <option value="use">{tr('formBuilder.blockAccessUse')}</option>
              <option value="edit">{tr('formBuilder.blockAccessEdit')}</option>
            </SelectField>
            <Btn variant="secondary" size="sm"
              onClick={() => void shareBlock(block)}>
              {tr('formBuilder.blockShare')}
            </Btn>
            <Btn variant="ghost" size="sm"
              aria-label={tr('formBuilder.blockDelete')}
              onClick={() => void deleteBlock(block)}>
              {tr('formBuilder.blockDelete')}
            </Btn>
          </div>
        )}
      </div>
    );
  };
  const renderPluginTile = (plugin: PluginManifest) => {
    const errors = validatePluginManifest(plugin);
    const record = (plugin.sampleData.record ?? {}) as
      Record<string, unknown>;
    return (
      <div key={plugin.id} className="builder-block-card">
        <Btn variant="ghost"
          className="builder-block-tile" data-plugin-id={plugin.id}
          data-plugin-category={plugin.category}
          aria-label={resolveLabel(plugin.name, locale)}
          onPointerDown={(event) => startPointerDrag(event,
            { kind: 'plugin', type: 'panel', pluginId: plugin.id },
            resolveLabel(plugin.name, locale))}
          onClick={() => {
            if (Date.now() < suppressClickUntil.current) return;
            addPlugin(plugin.id);
          }}>
          <span className="builder-block-thumb" aria-hidden>
            <span className="builder-block-thumb-inner">
              <span className="builder-block-thumb-row">
                <span>{String(record.code ?? plugin.name.vi)}</span>
                <span>{String(record.borrower ?? '')}</span>
                <span>{String(record.amount ?? '')}</span>
              </span>
            </span>
          </span>
          <span className="builder-block-tile-name">
            {resolveLabel(plugin.name, locale)}
          </span>
          <span className="builder-block-tile-meta">
            <span className="builder-plugin-badge">Plugin</span>
            {' · '}{tr('formBuilder.blockVersion', [plugin.version])}
            {plugin.latestVersion && plugin.latestVersion > plugin.version
              ? ` · ${tr('formBuilder.pluginLatest',
                  [plugin.latestVersion])}` : ''}
          </span>
          {plugin.description && (
            <span className="builder-block-tile-meta builder-block-desc"
              title={resolveLabel(plugin.description, locale)}>
              {resolveLabel(plugin.description, locale)}
            </span>
          )}
          {errors.length > 0 && (
            <span className="builder-block-error" role="alert">
              {errors.join('; ')}
            </span>
          )}
        </Btn>
      </div>
    );
  };
  const popularItems = popularPaletteItems(modelType);
  const advancedItems = advancedPaletteItems(modelType);
  const popularTypes = new Set(popularItems.map((item) => item.type));

  return (
    <div className="form-builder-root">
      <style>{LOCAL_CSS}</style>
      {/* Top bar editor: trạng thái, undo/redo, thiết bị/locale,
          Validate, Deploy nổi bật, đóng editor. Tên/key/version ở
          shell header, không lặp ở đây. */}
      <div className="builder-topbar" data-region="builder.topbar" data-row>
        <div className="builder-topbar-title" data-row>
          {/* Nhãn trung thực: không có lưu nháp, chỉ có triển khai.
              Sạch + chưa từng deploy không được nói "Đã lưu". */}
          {/* Version đã triển khai: ưu tiên lần deploy trong phiên,
              không có thì version của schema đang mở (deep-link vào
              bản đã deploy không được nói "Chưa triển khai"). */}
          {(() => {
            const shownVersion = deployedVersion ?? schema.version ?? null;
            const label = dirty
              ? tr('formBuilder.undeployedChanges')
              : shownVersion != null
                ? tr('formBuilder.deployedV', [shownVersion])
                : tr('formBuilder.notDeployedYet');
            return (<>
              <span className={`status-dot ${dirty ? 'dirty' : 'clean'}`}
                role="img" aria-label={label} title={label} />
              <span className="muted" style={{ fontSize: 12 }}>{label}</span>
            </>);
          })()}
        </div>
        <div className="builder-topbar-tools" data-row>
          <BuilderModeToggle mode={mode} onMode={switchMode} />
          <span className="builder-topbar-sep" aria-hidden />
          <DsIconBtn label={tr('formBuilder.undoCtrlZ')} disabled={historyCounts.undo === 0} onClick={undo} icon={<UndoOutlined />} dataIcon="undo" />
          <DsIconBtn label={tr('formBuilder.redoCtrlY')} disabled={historyCounts.redo === 0} onClick={redo} icon={<RedoOutlined />} dataIcon="redo" />
          <span className="builder-topbar-sep" aria-hidden />
          <span className="builder-device-switch" role="group"
            aria-label="Desktop Tablet Mobile" data-device={previewDevice}>
          {([['desktop', 'Desktop', <DesktopOutlined key="d" />],
             ['tablet', 'Tablet', <TabletOutlined key="t" />],
             ['mobile', 'Mobile', <MobileOutlined key="m" />]] as const)
            .map(([id, label, icon]) => (
              <DsIconBtn key={id} label={label} active={previewDevice === id}
                onClick={() => setPreviewDevice(id)} icon={icon} dataIcon={`domain:device-${id}`} />
            ))}
          <span className="builder-device-width" aria-hidden>
            {previewDevice === 'mobile' ? '390' : previewDevice === 'tablet' ? '640' : '12 cột'}
          </span>
          </span>
          <span className="builder-topbar-sep" aria-hidden />
          <DsIconBtn label={previewMode ? tr('formBuilder.backToEditing') : tr('common.preview')}
            active={previewMode} onClick={() => setPreviewMode((v) => !v)} icon={previewMode ? <EyeInvisibleOutlined /> : <EyeOutlined />} dataIcon={previewMode ? 'eyeOff' : 'eye'} />
          <DsIconBtn label={tr('formBuilder.formSettings')} active={settingsOpen}
            onClick={() => setSettingsOpen(true)} icon={<SettingOutlined />} dataIcon="gear" />
          <span className="builder-topbar-sep" aria-hidden />
          <Btn variant="secondary" size="sm" className="builder-mini" disabled={busy} aria-label={tr('common.validate')} onClick={() => void validate()}>
            {tr('common.validate')}</Btn>
          <Btn variant="primary" className="builder-deploy" disabled={busy} title={`${tr('common.deploy')} (Ctrl+S)`} onClick={() => void requestDeploy()}><RocketOutlined aria-hidden /> {tr('common.deploy')}</Btn>
          {onClose && (
            <DsIconBtn label={tr('formBuilder.closeEditor')} onClick={onClose} icon={<CloseOutlined />} dataIcon="close" />
          )}
        </div>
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
          {jsonError && (
            <InlineError
              error={tr('formBuilder.previewKeepsTheLatestValidVersion', [jsonError])} />
          )}
        </div>
      ) : (
        <div className={`builder-layout model-${modelType}${leftCollapsed ? ' left-collapsed' : ''}`
          + `${rightCollapsed ? ' right-collapsed' : ''}`
          + `${showFrames ? ' show-frames' : ''}`}>
          {leftCollapsed ? (
            <BuilderPanelRail label={tr('formBuilder.openPaletteTree')}
              onExpand={() => setLeftCollapsed(false)} />
          ) : (
          <ScrollCue chip={false} className="builder-palette" label={tr('formBuilder.palette')}>
            <div className="builder-left-tabs" role="group" aria-label={tr('formBuilder.paletteOrStructureTree')}>
              <Btn variant="ghost" aria-pressed={leftTab === 'palette'} className={`builder-left-tab${leftTab === 'palette' ? ' active' : ''}`} onClick={() => setLeftTab('palette')}>{tr('formBuilder.palette')}</Btn>
              <Btn variant="ghost" aria-pressed={leftTab === 'tree'} className={`builder-left-tab${leftTab === 'tree' ? ' active' : ''}`} onClick={() => setLeftTab('tree')}>{tr('formBuilder.tree')}</Btn>
              <Btn variant="ghost" className="builder-left-tab builder-left-settings" aria-label={tr('formBuilder.formSettings')} title={tr('formBuilder.formSettings')} onClick={() => setSettingsOpen(true)}><SettingOutlined aria-hidden /></Btn>
            </div>
            {leftTab === 'tree' ? (
              <div className="builder-tree">
                <div className="builder-search-row">
                  <TextField type="search" aria-label={tr('formBuilder.searchInTree')} className="builder-palette-search"
                    placeholder={tr('formBuilder.searchTreePlaceholder')}
                    value={treeQuery}
                    onKeyDown={(event) => {
                      if (event.key === 'Escape' && treeQuery) {
                        event.preventDefault();
                        setTreeQuery('');
                      }
                    }}
                    onChange={(event) => setTreeQuery(event.target.value)}  />
                  <Hint text={tr('formBuilder.dragANodeOntoAnotherNodeTo')} />
                </div>
                <Btn variant="ghost" className={`builder-tree-label builder-tree-root${selectedId === null ? ' selected' : ''}`} onClick={() => { setSelectedId(null); setSettingsOpen(true); }}>
                  <CanonicalIcon action="grid" />{' '}
                  {resolveLabel(schema.name, locale) || schema.key}
                </Btn>
                {renderTreeList(schema.components, null, undefined, undefined, 0)}
                {schema.components.filter(treeMatches).length === 0 && (
                  <div className="builder-palette-nomatch" role="status">
                    <p className="muted" style={{ fontSize: 12, margin: 0 }}>
                      {tr('formBuilder.noMatchFor')}{treeQuery}”.
                    </p>
                    <Btn variant="ghost" size="sm"
                      onClick={() => setTreeQuery('')}>
                      {tr('formBuilder.clearSearch')}
                    </Btn>
                  </div>
                )}
              </div>
            ) : (<>
            <div className="builder-search-row">
              <TextField type="search" aria-label={tr('formBuilder.searchComponents')} className="builder-palette-search"
                placeholder={tr('formBuilder.searchPalettePlaceholder')}
                value={paletteQuery}
                onKeyDown={(event) => {
                  if (event.key === 'Escape' && paletteQuery) {
                    event.preventDefault();
                    setPaletteQuery('');
                  }
                }}
                onChange={(event) => setPaletteQuery(event.target.value)}  />
              <Hint text={tr('formBuilder.dragOrClickToAddCtrlZ')} />
            </div>
            <div className="builder-palette-mode" role="group"
              aria-label={tr('formBuilder.paletteMode')}>
              <Btn variant="ghost" aria-pressed={paletteMode === 'basic'}
                className={`builder-palette-mode-btn${paletteMode === 'basic' ? ' active' : ''}`}
                title={tr('formBuilder.paletteModeBasicHint')}
                onClick={() => setPaletteMode('basic')}>
                {tr('formBuilder.basic')}
              </Btn>
              <Btn variant="ghost" aria-pressed={paletteMode === 'advanced'}
                className={`builder-palette-mode-btn${paletteMode === 'advanced' ? ' active' : ''}`}
                title={tr('formBuilder.paletteModeAdvancedHint')}
                onClick={() => setPaletteMode('advanced')}>
                {tr('common.advanced')}
              </Btn>
              <Btn variant="ghost" aria-pressed={paletteMode === 'custom'}
                className={`builder-palette-mode-btn${paletteMode === 'custom' ? ' active' : ''}`}
                title={tr('formBuilder.paletteCustomHint')}
                onClick={() => setPaletteMode('custom')}>
                {tr('formBuilder.paletteCustom')}
              </Btn>
            </div>
            {!paletteQuery.trim() && paletteMode === 'basic' && (
              <div className="builder-palette-group builder-palette-popular">
                <div className="builder-palette-group-title builder-palette-section-title">
                  <span>{tr('formBuilder.popular')}</span>
                  <span className="muted">{popularItems.length}</span>
                </div>
                <div className="builder-palette-grid">
                  {popularItems.map(renderPaletteTile)}
                </div>
              </div>
            )}
            {!paletteQuery.trim() && paletteMode === 'advanced' && (
              <div className="builder-palette-group builder-palette-advanced">
                <div className="builder-palette-group-title builder-palette-section-title">
                  <span>{tr('common.advanced')}</span>
                  <span className="muted">{advancedItems.length}</span>
                </div>
                <div className="builder-palette-grid">
                  {advancedItems.map(renderPaletteTile)}
                </div>
              </div>
            )}
            {!paletteQuery.trim() && paletteMode === 'custom' && (
              <div className="builder-custom-blocks">
                <p className="builder-custom-source"
                  data-custom-source={customSource}
                  title={tr('formBuilder.paletteCustomHint2')}>
                  {customSource === 'server'
                    ? tr('formBuilder.customServerSource')
                    : tr('formBuilder.customMockSource')}
                </p>
                <TextField type="search"
                  aria-label={tr('formBuilder.customSearch')}
                  placeholder={tr('formBuilder.customSearch')}
                  value={customQuery}
                  onChange={(event) => setCustomQuery(event.target.value)} />
                {(['mine', 'workspace', 'prebuilt'] as const).map(
                  (category) => {
                    const query = customQuery.trim().toLowerCase();
                    const blocks = customBlocks.filter((block) =>
                      block.category === category
                      && (!query
                        || resolveLabel(block.name, locale)
                          .toLowerCase().includes(query)
                        || (block.description
                          && resolveLabel(block.description, locale)
                            .toLowerCase().includes(query))));
                    const collapsed = !query
                      && collapsedCustomSections.has(category);
                    const total = blocks.length + (category === 'prebuilt'
                      ? PLUGIN_CATALOG.filter((plugin) => !query
                        || resolveLabel(plugin.name, locale)
                          .toLowerCase().includes(query)).length : 0);
                    return (
                      <div key={category}
                        className="builder-custom-section"
                        data-custom-category={category}>
                        <Btn variant="ghost"
                          className="builder-palette-group-title"
                          aria-expanded={!collapsed}
                          onClick={() => setCollapsedCustomSections((prev) => {
                            const next = new Set(prev);
                            if (next.has(category)) next.delete(category);
                            else next.add(category);
                            return next;
                          })}>
                          <span>{category === 'mine'
                            ? tr('formBuilder.customMine')
                            : category === 'workspace'
                              ? tr('formBuilder.customWorkspace')
                              : tr('formBuilder.customPrebuilt')}</span>
                          <span className="muted">{total}</span>
                          {collapsed ? <RightOutlined /> : <DownOutlined />}
                        </Btn>
                        {!collapsed && (blocks.length === 0
                          && category !== 'prebuilt'
                          ? <p className="muted builder-custom-empty-line">
                              {tr('formBuilder.customEmpty')}</p>
                          : blocks.map(renderBlockTile))}
                        {!collapsed && category === 'prebuilt'
                          && PLUGIN_CATALOG
                          .filter((plugin) => !query
                            || resolveLabel(plugin.name, locale)
                              .toLowerCase().includes(query))
                          .map(renderPluginTile)}
                      </div>
                    );
                  })}
                {blockError && (
                  <p className="builder-block-error" role="alert">
                    {blockError}</p>
                )}
                <details className="builder-save-block"><summary>{tr('formBuilder.saveAsBlock')}</summary>
                  <TextField aria-label={tr('formBuilder.blockName')}
                    placeholder={tr('formBuilder.blockNamePlaceholder')}
                    value={blockName}
                    onChange={(event) => setBlockName(event.target.value)} />
                  <TextField aria-label={tr('formBuilder.blockDescription')}
                    placeholder={tr('formBuilder.blockDescription')}
                    value={blockDescription}
                    onChange={(event) =>
                      setBlockDescription(event.target.value)} />
                  {selected && suggestExposedProps(selected).length > 0 && (
                    <fieldset className="builder-exposed-picker">
                      <legend>{tr('formBuilder.blockExposedProps')}</legend>
                      {suggestExposedProps(selected).map((entry) => (
                        <label key={entry.prop.key}
                          className="builder-exposed-option">
                          <input type="checkbox"
                            checked={exposedChecked.has(entry.prop.key)}
                            onChange={(event) =>
                              setExposedChecked((prev) => {
                                const next = new Set(prev);
                                if (event.target.checked) {
                                  next.add(entry.prop.key);
                                } else next.delete(entry.prop.key);
                                return next;
                              })} />
                          {resolveLabel(entry.prop.label, locale)}
                          <code className="muted">{entry.prop.target}</code>
                        </label>
                      ))}
                    </fieldset>
                  )}
                  <Btn variant="secondary" size="sm" disabled={!selected}
                    onClick={() => void saveSelectedAsBlock()}>
                    {tr('formBuilder.saveAsBlock')}
                  </Btn>
                  {!selected && (
                    <p className="muted">
                      {tr('formBuilder.saveAsBlockHint')}
                    </p>
                  )}
                </details>
              </div>
            )}
            {(paletteQuery.trim() || paletteMode === 'basic')
              && PALETTE_GROUPS.map((group) => {
              const items = searchPalette(paletteQuery, modelType)
                .filter((item) => !isPaletteHiddenType(item.type)
                  // R52: type nghiệp vụ cũ không tạo mới từ tìm kiếm;
                  // từ khoá nghiệp vụ ra Custom Làm sẵn bên dưới.
                  && !isBusinessPaletteType(item.type))
                .filter((item) => paletteGroupOf(item.type) === group.id)
                // Không tìm kiếm: Phổ biến đã hiện ở trên, thành phần
                // nâng cao chỉ hiện trong nhóm Nâng cao khi bật chế độ.
                .filter((item) => paletteQuery.trim()
                  || (!popularTypes.has(item.type)
                    && !isAdvancedPaletteType(item.type)
                    && !isBusinessPaletteType(item.type)));
              if (items.length === 0) return null;
              // Đang tìm kiếm thì luôn mở nhóm để thấy kết quả.
              const collapsed = !paletteQuery.trim()
                && collapsedPaletteGroups.has(group.id);
              return (
                <div key={group.id} className="builder-palette-group">
                  <Btn variant="ghost" className="builder-palette-group-title" aria-expanded={!collapsed} onClick={() => setCollapsedPaletteGroups((prev) => {
                      const next = new Set(prev);
                      if (next.has(group.id)) next.delete(group.id);
                      else next.add(group.id);
                      return next;
                    })}>
                    <span>{resolveLabel(group.label, locale)}</span>
                    <span className="muted">{items.length}</span>
                    {collapsed ? <RightOutlined /> : <DownOutlined />}
                  </Btn>
                  {!collapsed && (
                    <div className="builder-palette-grid">
                      {items.map(renderPaletteTile)}
                    </div>
                  )}
                </div>
              );
            })}
            {/* R52: tìm từ khoá nghiệp vụ cũ (hồ sơ/phê duyệt/danh
                sách việc...) ra block/plugin Custom Làm sẵn. */}
            {paletteQuery.trim()
              && (searchPrebuiltBlocks(paletteQuery).length > 0
                || PLUGIN_CATALOG.some((plugin) =>
                  plugin.category === 'prebuilt'
                  && resolveLabel(plugin.name, locale).toLowerCase()
                    .includes(paletteQuery.trim().toLowerCase()))) && (
              <div className="builder-palette-group builder-palette-custom-search">
                <div className="builder-palette-group-title builder-palette-section-title">
                  <span>{tr('formBuilder.customPrebuilt')}</span>
                  <span className="muted">
                    ({searchPrebuiltBlocks(paletteQuery).length
                      + PLUGIN_CATALOG.filter((plugin) =>
                        plugin.category === 'prebuilt'
                        && resolveLabel(plugin.name, locale)
                          .toLowerCase().includes(
                            paletteQuery.trim().toLowerCase())).length})</span>
                </div>
                {searchPrebuiltBlocks(paletteQuery).map(renderBlockTile)}
                {PLUGIN_CATALOG.filter((plugin) =>
                  plugin.category === 'prebuilt'
                  && resolveLabel(plugin.name, locale).toLowerCase()
                    .includes(paletteQuery.trim().toLowerCase()))
                  .map(renderPluginTile)}
              </div>
            )}
            {paletteQuery.trim()
              && [...searchDataPresets(paletteQuery),
                ...searchVariantPresets(paletteQuery).filter((preset) =>
                  modelType === 'page'
                  || preset.baseType !== 'datatable')].length > 0 && (
              <div className="builder-palette-group builder-palette-presets">
                <div className="builder-palette-group-title builder-palette-section-title">
                  <span>{tr('formBuilder.dataPreset')}</span>
                  <span className="muted">
                    ({[...searchDataPresets(paletteQuery),
                      ...searchVariantPresets(paletteQuery).filter(
                        (preset) => modelType === 'page'
                          || preset.baseType !== 'datatable')].length})</span>
                </div>
                <div className="builder-palette-grid">
                  {[...searchDataPresets(paletteQuery),
                    ...searchVariantPresets(paletteQuery).filter(
                      (preset) => modelType === 'page'
                        || preset.baseType !== 'datatable')]
                    .map(renderPresetTile)}
                </div>
              </div>
            )}
            {searchPalette(paletteQuery, modelType)
              .filter((item) => !isPaletteHiddenType(item.type)
                && !isBusinessPaletteType(item.type))
              .length === 0
              && searchPrebuiltBlocks(paletteQuery).length === 0
              && searchDataPresets(paletteQuery).length === 0
              && searchVariantPresets(paletteQuery).length === 0 && (
              <div className="builder-palette-nomatch" role="status">
                <p className="muted" style={{ fontSize: 12, margin: 0 }}>
                  {tr('formBuilder.noMatchFor')}{paletteQuery}”.
                </p>
                <Btn variant="ghost" size="sm"
                  onClick={() => setPaletteQuery('')}>
                  {tr('formBuilder.clearSearch')}
                </Btn>
              </div>
            )}
            </>)}
          </ScrollCue>
          )}

          <div className="builder-center" data-region="builder.canvas">
            <div className="builder-canvas-head" data-row
              aria-label={tr('formBuilder.canvas')}>
              {/* R35: bỏ heading "Vùng thiết kế N" lặp với footer
                  đếm thành phần; hàng này chỉ còn điều khiển canvas. */}
              <span aria-hidden="true" />
              <span className="builder-history">
                <DsIconBtn label={tr('formBuilder.grid')} icon={<CanonicalIcon action="grid" />} dataIcon="domain:grid" active={showGrid} onClick={() => setShowGrid((value) => !value)} />
                <DsIconBtn label={tr('formBuilder.showFrames')} icon={<BorderOutlined />} dataIcon="domain:frames" active={showFrames} onClick={() => setShowFrames((value) => !value)} />
                <BuilderCanvasControls
                  leftCollapsed={leftCollapsed}
                  rightCollapsed={rightCollapsed}
                  onToggleLeft={() => setLeftCollapsed((v) => !v)}
                  onToggleRight={() => setRightCollapsed((v) => !v)}
                  zoom={canvasZoom} onZoom={setCanvasZoom} />
              </span>
            </div>
            {selected && (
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
            {selectedIds.length > 1 && (
              <div className="builder-multi-toolbar" role="toolbar"
                aria-label={tr('formBuilder.multiSelect')}
                style={{ display: 'flex', gap: 6, alignItems: 'center',
                  padding: '4px 8px' }}>
                <span>{selectedIds.length} thành phần đã chọn</span>
                <Btn variant="ghost" onClick={() => {
                  let next = schema.components;
                  for (const id of selectedIds) {
                    next = moveSibling(next, id, -1);
                  }
                  applyComponents(next);
                }}>Lên</Btn>
                <Btn variant="ghost" onClick={() => {
                  let next = schema.components;
                  for (const id of [...selectedIds].reverse()) {
                    next = moveSibling(next, id, 1);
                  }
                  applyComponents(next);
                }}>Xuống</Btn>
                <Btn variant="ghost" onClick={() => {
                  let next = schema.components;
                  const dupIds: string[] = [];
                  for (const id of selectedIds) {
                    const result = duplicateComponent(next, id);
                    next = result.components;
                    if (result.duplicateId) dupIds.push(result.duplicateId);
                  }
                  applyComponents(next);
                  setSelectedIds(dupIds);
                }}>Nhân bản</Btn>
                <Btn variant="ghost" onClick={() => {
                  let next = schema.components;
                  for (const id of selectedIds) {
                    next = removeComponent(next, id);
                  }
                  applyComponents(next);
                  setSelectedIds([]);
                  setSelectedId(null);
                }}>Xoá</Btn>
                <Btn variant="ghost" onClick={() => setSelectedIds(
                  selectedId ? [selectedId] : [])}>Bỏ chọn nhiều</Btn>
              </div>
            )}
            <span className="builder-sr-only" role="status" aria-live="polite">{announce}</span>
            <div className="builder-canvas-stage">
            <div className={`builder-paper device-${previewDevice}`}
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
              onSelect={selectComponent}
              selectedIds={selectedIds}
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
              onPointerDragItem={(event, component) => startPointerDrag(
                event, { kind: 'move', id: component.id,
                  type: component.type },
                resolveLabel(component.label, locale) || component.type)}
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
              onMoveSibling={(id, direction) => {
                applyComponents(moveSibling(schema.components, id, direction));
                setAnnounce(direction < 0 ? 'Đã chuyển thành phần lên' : 'Đã chuyển thành phần xuống');
              }}
              onAddAfter={(id) => {
                const loc = findParentList(schema.components, id);
                if (!loc) return;
                const created = createComponent('text', schema.components);
                applyComponents(insertComponentAt(schema.components, created,
                  loc.parent?.id ?? null, loc.index + 1, loc.tabIndex,
                  loc.listKey));
                setSelectedId(created.id);
                setSelectedIds([created.id]);
                setAnnounce('Đã thêm ô nhập mới bên dưới');
              }}
              onSaveCustom={() => { void saveSelectedAsBlock(); }}
              onOpenProperties={() => {
                setRightCollapsed(false);
                window.setTimeout(() => document.querySelector<HTMLElement>(
                  '.builder-properties input, .builder-properties select,'
                  + ' .builder-properties button')?.focus(), 60);
              }}
              onRename={(id, label) => {
                const target = findComponent(schema.components, id);
                if (target) {
                  applyComponents(updateComponent(schema.components, id, {
                    label: withLocalizedValue(target.label, locale, label),
                  }));
                }
              }}
            />
            {/* R44 (Robert 09:45): bỏ hộp "Kéo thành phần vào đây"
                thường trực — giấy kết thúc tự nhiên sau nội dung;
                chỉ báo thả chỉ hiện khi đang kéo (placeholder).
                Chỉ trang trống hoàn toàn mới có empty state nhỏ. */}
            {schema.components.length === 0 && (
              <div className="builder-empty-state" role="status">
                <span aria-hidden="true">＋</span>
                <p>{tr('formBuilder.dropHint')}</p>
              </div>
            )}
            </div>
            </div>
            {/* Footer trạng thái ít chữ dưới canvas (combo dock
                v7.4): số thành phần + vấn đề + phím tắt chính,
                đáy canvas không còn khoảng chết vô nghĩa. */}
            <div className="builder-canvas-footer">
              <span>
                {countComponents(schema.components)}{' '}
                {tr('formBuilder.componentCount').toLowerCase()}
                {problems && problems.length > 0
                  ? ` · ${problems.length} ${tr('formBuilder.problems')}`
                  : ''}
              </span>
              <span className="builder-canvas-shortcuts"
                aria-hidden="true">Ctrl+S · Ctrl+D · Alt+↑↓</span>
            </div>

          </div>

          {rightCollapsed ? (
            <BuilderPanelRail label={tr('formBuilder.openProperties')}
              onExpand={() => setRightCollapsed(false)} />
          ) : (
          <ScrollCue chip={false} className="builder-properties" label={tr('formBuilder.properties')}>
            <h3 style={{ marginTop: 0 }}>{tr('formBuilder.properties')}</h3>
            {selected ? (<>
              <TextField type="search" aria-label={tr('formBuilder.searchProperties')} className="builder-palette-search"
                placeholder={tr('formBuilder.searchProperties1f1e')}
                value={propQuery}
                onKeyDown={(event) => {
                  if (event.key === 'Escape' && propQuery) {
                    event.preventDefault();
                    setPropQuery('');
                  }
                }}
                onChange={(event) => setPropQuery(event.target.value)}  />
              {isBusinessPaletteType(selected.type)
                && !selected.customBlockRef && !selected.pluginRef && (
                <div className="builder-legacy-business"
                  data-legacy-business={selected.type}>
                  <p className="muted">
                    {tr('formBuilder.legacyBusinessHint', [
                      (() => {
                        const target = BUSINESS_MIGRATION[selected.type]
                          ?.target ?? 'Custom';
                        const blockId = /block:([a-z-]+)/.exec(target)?.[1];
                        const block = STARTER_BLOCKS.find(
                          (entry) => entry.id === blockId);
                        return block
                          ? resolveLabel(block.name, locale) : target;
                      })()])}
                  </p>
                  <Btn variant="secondary" size="sm"
                    onClick={() => {
                      setBlockName(resolveLabel(selected.label, locale)
                        || selected.type);
                      setPaletteMode('custom');
                    }}>
                    {tr('formBuilder.legacyBusinessConvert')}
                  </Btn>
                </div>
              )}
              {selected.pluginRef ? (() => {
                const plugin = findPlugin(selected.pluginRef.pluginId);
                if (!plugin) {
                  return (
                    <p className="builder-block-error" role="alert">
                      {tr('formBuilder.pluginMissing',
                        [selected.pluginRef.pluginId])}
                    </p>
                  );
                }
                const setProp = (key: string, value: unknown) =>
                  patchSelected({ pluginRef: {
                    ...selected.pluginRef!,
                    props: { ...(selected.pluginRef!.props ?? {}),
                      [key]: value },
                  } });
                return (
                  <div className="builder-block-inspector"
                    data-plugin-inspector={plugin.id}>
                    <p className="muted">
                      {tr('formBuilder.pluginInspectorHint')}
                    </p>
                    <p data-plugin-pin={selected.pluginRef.version}>
                      <span className="builder-plugin-badge">Plugin</span>
                      {' '}{tr('formBuilder.blockPinned',
                        [selected.pluginRef.version])}
                      {plugin.latestVersion
                        ? ` · ${tr('formBuilder.pluginLatest',
                            [plugin.latestVersion])}` : ''}
                    </p>
                    {plugin.propsSchema.map((prop) => {
                      const value = selected.pluginRef!.props?.[prop.key]
                        ?? prop.default;
                      const label = resolveLabel(prop.label, locale);
                      return (
                        <div key={prop.key} className="field"
                          data-plugin-prop={prop.key}>
                          <label>{label}</label>
                          {prop.type === 'boolean' ? (
                            <button type="button" role="switch"
                              aria-checked={Boolean(value)}
                              aria-label={label}
                              className={'builder-switch'
                                + (value ? ' is-on' : '')}
                              onClick={() => setProp(prop.key, !value)}>
                              <i />
                            </button>
                          ) : prop.type === 'select' ? (
                            <SelectField aria-label={label}
                              value={String(value ?? '')}
                              onChange={(event) => setProp(
                                prop.key, event.target.value)}>
                              {(prop.options ?? []).map((option) => (
                                <option key={option.value}
                                  value={option.value}>
                                  {resolveLabel(option.label, locale)}
                                </option>
                              ))}
                            </SelectField>
                          ) : (
                            <TextField
                              type={prop.type === 'number'
                                ? 'number' : 'text'}
                              aria-label={label}
                              value={String(value ?? '')}
                              onChange={(event) => setProp(prop.key,
                                prop.type === 'number'
                                  ? Number(event.target.value)
                                  : event.target.value)} />
                          )}
                        </div>
                      );
                    })}
                    <p className="muted">
                      {tr('formBuilder.pluginPermissions')}:{' '}
                      {plugin.dataPermissions.join(', ') || '—'}
                      {' · '}{tr('formBuilder.pluginEvents')}:{' '}
                      {plugin.events.map((e) => e.type).join(', ') || '—'}
                    </p>
                    <p data-plugin-host-state={JSON.stringify(
                      pluginHostState)}>
                      {tr('formBuilder.pluginHostState')}:{' '}
                      {Object.entries(pluginHostState)
                        .map(([k, v]) => `${k} = ${String(v)}`)
                        .join(', ') || '—'}
                      {pluginLastEvent
                        ? ` (${pluginLastEvent})` : ''}
                    </p>
                    {plugin.latestVersion
                      && plugin.latestVersion
                        > selected.pluginRef.version && (
                      <Btn variant="secondary" size="sm"
                        onClick={() => patchSelected(
                          upgradePluginInstance(selected, plugin))}>
                        {tr('formBuilder.blockUpgrade',
                          [plugin.latestVersion])}
                      </Btn>
                    )}
                  </div>
                );
              })() : selected.customBlockRef ? (
                <div className="builder-block-inspector">
                  <p className="muted">
                    {tr('formBuilder.blockInspectorHint')}
                  </p>
                  <p data-block-pin={selected.customBlockRef.version}>
                    {tr('formBuilder.blockPinned',
                      [selected.customBlockRef.version])}
                    {(() => {
                      const latest = customBlocks.find((block) =>
                        block.id === selected.customBlockRef?.blockId);
                      return latest
                        ? ` · ${tr('formBuilder.blockLatest',
                            [latest.version])}` : '';
                    })()}
                  </p>
                  {(selected.customBlockRef.exposedProps ?? [])
                    .map((prop) => {
                      const value = selected.customBlockRef
                        ?.values?.[prop.key] ?? prop.default;
                      const apply = (next: unknown) =>
                        patchSelected(applyExposedProp(
                          selected, prop, next));
                      return (
                        <div key={prop.key} className="field"
                          data-exposed-prop={prop.key}>
                          <label>{resolveLabel(prop.label, locale)}</label>
                          {prop.type === 'boolean' ? (
                            <input type="checkbox"
                              aria-label={resolveLabel(prop.label, locale)}
                              checked={Boolean(value)}
                              onChange={(event) =>
                                apply(event.target.checked)} />
                          ) : (
                            <TextField
                              type={prop.type === 'number'
                                ? 'number' : 'text'}
                              aria-label={resolveLabel(prop.label, locale)}
                              value={String(value ?? '')}
                              onChange={(event) => apply(
                                prop.type === 'number'
                                  ? Number(event.target.value)
                                  : event.target.value)} />
                          )}
                        </div>
                      );
                    })}
                  {(() => {
                    const latest = customBlocks.find((block) =>
                      block.id === selected.customBlockRef?.blockId);
                    return (<>
                      {latest && latest.version
                        > (selected.customBlockRef?.version ?? 0) && (
                        <Btn variant="secondary" size="sm"
                          onClick={upgradeSelectedBlock}>
                          {tr('formBuilder.blockUpgrade',
                            [latest.version])}
                        </Btn>
                      )}
                      {latest && latest.category !== 'prebuilt' && (
                        <Btn variant="secondary" size="sm"
                          onClick={() => void saveSelectedBlockVersion()}>
                          {tr('formBuilder.blockSaveVersion')}
                        </Btn>
                      )}
                    </>);
                  })()}
                  <Btn variant="ghost" size="sm"
                    onClick={detachSelectedBlock}>
                    {tr('formBuilder.blockDetach')}
                  </Btn>
                  {blockError && (
                    <p className="builder-block-error" role="alert">
                      {blockError}</p>
                  )}
                </div>
              ) : (
              <PropertyPanel
                propQuery={propQuery}
                paletteMode={paletteMode}
                identity={identity}
                locale={locale}
                component={selected}
                components={schema.components}
                variables={variables.filter((v) => v !== selected.variable)}
                onPatch={patchSelected}
              />
              )}
            </>) : (
              <FormOverviewPanel
                schema={schema}
                isPage={isPage}
                onPatch={(patch) => applySchema({ ...schema, ...patch })}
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
                <DsIconBtn label={tr('formBuilder.deleteOutcome')} danger onClick={() => applySchema({
                    ...schema, outcomes: removeOutcome(schema.outcomes, index),
                  })} icon={<DeleteOutlined />} dataIcon="trash" />
                <details className="builder-outcome-more">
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
                        {definition.version !== undefined ? ` v${definition.version}` : ''}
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

      <Modal open={diffOpen} onCancel={() => setDiffOpen(false)}
        title={tr('formBuilder.changesBeforeDeploy')}
        footer={[
          <Btn key="cancel" variant="secondary"
            onClick={() => setDiffOpen(false)}>
            {tr('common.cancel')}
          </Btn>,
          <Btn key="deploy" variant="primary" disabled={busy}
            onClick={() => void deploy()}>
            <RocketOutlined aria-hidden /> {tr('common.deploy')}
          </Btn>,
        ]}>
        {componentDiff && (
          <div>
            <div style={{ display: 'flex', gap: 6, marginBottom: 10 }}>
              <Tag color="green">
                +{componentDiff.added.length} {tr('formBuilder.diffAdded')}
              </Tag>
              <Tag color="blue">
                ~{componentDiff.changed.length} {tr('formBuilder.diffChanged')}
              </Tag>
              <Tag color="red">
                −{componentDiff.removed.length} {tr('formBuilder.diffRemoved')}
              </Tag>
            </div>
            <div style={{ maxHeight: 320, overflowY: 'auto', fontSize: 13 }}>
              {componentDiff.added.map((component) => (
                <div key={`a-${component.id}`} style={{ padding: '3px 0' }}>
                  <Tag color="green">+</Tag>
                  {resolveLabel(component.label, locale) || component.type}
                </div>
              ))}
              {componentDiff.changed.map(({ before, after }) => {
                const beforeLabel = resolveLabel(before.label, locale);
                const afterLabel = resolveLabel(after.label, locale);
                return (
                  <div key={`c-${after.id}`} style={{ padding: '3px 0' }}>
                    <Tag color="blue">~</Tag>
                    {beforeLabel !== afterLabel
                      ? `${beforeLabel || before.type} → ${afterLabel || after.type}`
                      : afterLabel || after.type}
                  </div>
                );
              })}
              {componentDiff.removed.map((component) => (
                <div key={`r-${component.id}`} style={{ padding: '3px 0' }}>
                  <Tag color="red">−</Tag>
                  {resolveLabel(component.label, locale) || component.type}
                </div>
              ))}
              {componentDiff.added.length + componentDiff.changed.length
                + componentDiff.removed.length === 0 && (
                <p className="muted" style={{ margin: 0 }}>
                  {tr('formBuilder.diffNoComponentChanges')}
                  {' · '}{tr('formBuilder.diffFormLevel')}
                </p>
              )}
            </div>
          </div>
        )}
      </Modal>

      {problems !== null && problems.length > 0 && (
        <div className="inline-error" role="alert">
          <span className="inline-error-text">
            <FormProblems problems={problems} />
          </span>
        </div>
      )}

      {previewMode && (<>
      <div className="row builder-preview-head">
        <span className="muted" style={{ fontSize: 12 }}>
          {tr('common.preview')}
        </span>
        <Btn variant="secondary" size="sm" className="builder-mini" onClick={resetPreviewData}>
          {tr('formBuilder.clearTestInput')}
        </Btn>
      </div>
      <div className={`builder-preview-frame device-${previewDevice}`}>
      <AntdFormView
        key={`builder-preview-${previewNonce}-${previewLocale}-${identity.tenant}-${identity.user}-${identity.groups}`}
        identity={identity}
        schema={previewSchema}
        locale={previewLocale}
        handlers={handlers}
        initialData={previewInitialData}
        onDataChange={(values) => {
          previewDataRef.current = previewDataFromValues(
            values, previewSchemaRef.current ?? previewSchema);
        }}
      />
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
function FormOverviewPanel({ schema, isPage, onPatch }: {
  schema: FormSchema;
  isPage: boolean;
  onPatch: (patch: Partial<FormSchema>) => void;
}) {
  // R60: dialog chọn nhóm thay multi-select slug thô bị cắt; chip
  // tóm tắt + nhãn tiếng Việt, nhóm lạ đã lưu vẫn giữ. Nửa dưới
  // inspector: tổng quan đếm thật từ schema + gợi ý chọn thành phần
  // (không bịa số liệu, không lặp danh sách cây bên trái).
  const [groupOpen, setGroupOpen] = useState(false);
  const [groupQuery, setGroupQuery] = useState('');
  const [customGroup, setCustomGroup] = useState('');
  const known: Record<string, string> = {
    'mua-hang': 'Mua hàng', 'ke-toan': 'Kế toán',
    'phe-duyet': 'Phê duyệt', 'van-hanh': 'Vận hành',
    'quan-tri': 'Quản trị',
  };
  const selected = schema.allowedGroups ?? [];
  const allGroups = [...new Set([...Object.keys(known), ...selected])];
  const visibleGroups = allGroups.filter((g) =>
    (known[g] ?? g).toLowerCase().includes(groupQuery.toLowerCase())
    || g.includes(groupQuery.toLowerCase()));
  const toggleGroup = (group: string, on: boolean) => onPatch({
    allowedGroups: on ? [...selected, group]
      : selected.filter((g) => g !== group),
  });
  return (
    <div className="builder-overview">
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
        <TextAreaField id="overview-description" rows={2}
          value={singleTextValue(schema.description)}
          onChange={(event) => onPatch({
            description: event.target.value
              ? withSingleText(event.target.value) : undefined,
          })} />
      </div>
      <div className="field">
        <label>
          {tr('formBuilder.allowedGroups')}
          <Hint text={tr('formBuilder.allowedGroupsHint')} />
        </label>
        <div className="builder-group-summary" data-group-summary="true">
          {selected.length === 0
            ? <span className="muted">Mọi nhóm đều xem được</span>
            : selected.map((g) => (
              <span key={g} className="builder-group-chip">
                {known[g] ?? g}
                <button type="button" aria-label={`Bỏ nhóm ${known[g] ?? g}`}
                  onClick={() => toggleGroup(g, false)}>×</button>
              </span>))}
        </div>
        <Btn variant="secondary" size="sm" className="builder-mini"
          onClick={() => setGroupOpen(true)}>
          Chọn nhóm{selected.length ? ` (${selected.length})` : ''}
        </Btn>
        <Modal open={groupOpen} title="Nhóm được xem"
          onCancel={() => setGroupOpen(false)}
          onOk={() => setGroupOpen(false)} okText="Xong"
          cancelText="Đóng" destroyOnHidden>
          <p className="muted" style={{ fontSize: 12, marginTop: 0 }}>
            Không chọn nhóm nào nghĩa là mọi nhóm đều xem được.
          </p>
          <TextField aria-label={tr('formBuilder.searchGroups')} placeholder={tr('formBuilder.searchGroups')}
            value={groupQuery}
            onChange={(e) => setGroupQuery(e.target.value)} />
          <div className="builder-group-list">
            {visibleGroups.map((g) => (
              <label key={g} className="builder-group-row">
                <input type="checkbox" checked={selected.includes(g)}
                  onChange={(e) => toggleGroup(g, e.target.checked)} />
                <span>{known[g] ?? g}</span>
                <code>{g}</code>
              </label>))}
            {visibleGroups.length === 0
              && <p className="muted">Không có nhóm khớp tìm kiếm.</p>}
          </div>
          <div className="row" style={{ gap: 6 }}>
            <TextField aria-label={tr('formBuilder.otherGroupCode')} placeholder={tr('formBuilder.otherGroupCode')}
              value={customGroup}
              onChange={(e) => setCustomGroup(e.target.value)} />
            <Btn variant="secondary" size="sm" className="builder-mini"
              onClick={() => {
                const g = customGroup.trim();
                if (g && !selected.includes(g)) toggleGroup(g, true);
                setCustomGroup('');
              }}>Thêm</Btn>
          </div>
          {selected.length > 0 && (
            <Btn variant="secondary" size="sm" className="builder-mini"
              onClick={() => onPatch({ allowedGroups: [] })}>
              Bỏ chọn tất cả
            </Btn>)}
        </Modal>
      </div>
      <div className="field">
        <label htmlFor="overview-validation-display">
          {tr('formBuilder.validationDisplay')}
        </label>
        <select id="overview-validation-display"
          data-validation-display="true"
          value={schema.validationDisplay ?? 'toast'}
          onChange={(event) => onPatch({
            validationDisplay: event.target.value as
              'toast' | 'inline' | 'both',
          })}>
          <option value="toast">{tr('formBuilder.validationToast')}</option>
          <option value="inline">{tr('formBuilder.validationInline')}</option>
          <option value="both">{tr('formBuilder.validationBoth')}</option>
        </select>
      </div>
      <ActionListEditor label={tr('formBuilder.eventOnLoad')}
        actions={schema.onLoad ?? []}
        componentIds={collectComponentIds(schema.components)}
        onChange={(next) => onPatch({
          onLoad: next.length ? next : undefined,
        })} />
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

/** Datasource page hợp nhất: type + key + parameters bind {{...}} + cột. */
function PageDatasourceEditor({ identity, component, variables = [], onPatch }: {
  identity: Identity;
  component: FormComponent;
  variables?: string[];
  onPatch: (patch: Partial<FormComponent>) => void;
}) {
  const ds = component.pageDatasource ?? { type: 'tasks' as const };
  const patchDs = (patch: Record<string, unknown>) => onPatch({
    pageDatasource: { ...ds, ...patch } as FormComponent['pageDatasource'],
  });
  const [paramsText, setParamsText] = useState(
    () => JSON.stringify(component.parameters ?? {}, null, 1));
  useEffect(() => {
    setParamsText(JSON.stringify(component.parameters ?? {}, null, 1));
  }, [component.id]);
  return (
    <div>
      <div className="field">
        <label>{tr('formBuilder.datasource')}</label>
        <SelectField aria-label={tr('formBuilder.pageDatasourceType')} value={ds.type}
          onChange={(event) => patchDs({ type: event.target.value })}>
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
      <div className="field">
        <label>{tr('common.parameters')} <Hint text={tr('formBuilder.jSONFieldValueOrExpressionEG')} /></label>
        <TextAreaField aria-label={tr('formBuilder.pageParameters')} rows={3} value={paramsText}
          onChange={(event) => {
            setParamsText(event.target.value);
            try {
              onPatch({ parameters: JSON.parse(event.target.value) });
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
        <DatatableOptionsEditor component={component} variables={variables} onPatch={onPatch} />
      )}
      {(component.type === 'datatable' || component.type === 'list') && (
        <ColumnsEditor component={component} onPatch={onPatch} />
      )}
      <div className="grid-2">
        <CheckboxField className="builder-check" label={tr('common.exportCSV')} checked={Boolean(component.exportCsv)} onChange={(e) => onPatch({ exportCsv: e.target.checked || undefined })} />
        <div className="field"><label>{tr('formBuilder.pollingS')}</label>
          <TextField type="number" min={0} value={component.pollingSeconds ?? ''}
            onChange={(e) => onPatch({
              pollingSeconds: e.target.value ? Number(e.target.value) : undefined,
            })}  /></div>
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
    label: string, field: 'background' | 'borderColor' | 'textColor'
      | 'hoverBackground' | 'hoverTextColor' | 'hoverBorderColor',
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
    <div className="builder-style-editor">
      <h4 className="builder-style-heading">Kích thước · Neo</h4>
      <div className="grid-2">
        <div className="field">
          <label htmlFor="prop-span">Rộng (cột/12)</label>
          <TextField id="prop-span" type="number" min={1} max={12}
            value={component.span ?? 12}
            onChange={(e) => onPatch({ span: Math.max(1,
              Math.min(12, Number(e.target.value) || 12)) })} />
        </div>
        <div className="field">
          <label htmlFor="prop-offset">Lệch trái (cột)</label>
          <TextField id="prop-offset" type="number" min={0} max={11}
            value={component.offset ?? 0}
            onChange={(e) => onPatch({ offset: Math.max(0,
              Math.min(11, Number(e.target.value) || 0)) || undefined })} />
        </div>
      </div>
      <div className="field">
        <label>Neo · Giãn</label>
        <span className="builder-prop-segmented" role="group" aria-label="Neo giãn">
          {([['left', 'Trái'], ['center', 'Giữa'], ['right', 'Phải']] as const)
            .map(([v, l]) => (
              <button key={v} type="button"
                className={style.align === v ? 'active' : ''}
                aria-pressed={style.align === v}
                onClick={() => patchStyle({
                  align: style.align === v ? undefined : v })}>{l}</button>
            ))}
          <button type="button" className={component.span === 12 ? 'active' : ''}
            aria-pressed={component.span === 12}
            onClick={() => onPatch({ span: 12, offset: undefined })}>Giãn hết</button>
        </span>
      </div>
      <div className="field">
        <label>Chữ B · I · U</label>
        <span className="builder-prop-segmented" role="group" aria-label="Định dạng chữ">
          <button type="button" aria-pressed={style.fontWeight === 700}
            className={style.fontWeight === 700 ? 'active' : ''}
            onClick={() => patchStyle({ fontWeight:
              style.fontWeight === 700 ? undefined : 700 })}><strong>B</strong></button>
          <button type="button" aria-pressed={style.italic === true}
            className={style.italic ? 'active' : ''}
            onClick={() => patchStyle({ italic:
              style.italic ? undefined : true })}><em>I</em></button>
          <button type="button" aria-pressed={style.underline === true}
            className={style.underline ? 'active' : ''}
            onClick={() => patchStyle({ underline:
              style.underline ? undefined : true })}><u>U</u></button>
        </span>
      </div>
      {(isButtonComponent(component.type) || component.type === 'modal') && (<>
        <div className="field">
          <label>Kiểu nút</label>
          <span className="builder-prop-segmented" role="group" aria-label="Kiểu nút">
            {([['primary', 'Chính'], ['secondary', 'Phụ'],
              ['danger', 'Cảnh báo'], ['custom', 'Tuỳ chỉnh']] as const)
              .map(([v, l]) => (
                <button key={v} type="button"
                  className={buttonPreset(component) === v ? 'active' : ''}
                  aria-pressed={buttonPreset(component) === v}
                  onClick={() => {
                    if (v === 'custom') {
                      onPatch({ variant: undefined, style: {
                        ...style,
                        background: style.background ?? '#0f766e',
                        textColor: style.textColor ?? '#ffffff',
                        borderColor: style.borderColor ?? '#0f766e',
                        hoverBackground: style.hoverBackground ?? '#115e59',
                        hoverTextColor: style.hoverTextColor ?? '#ffffff',
                        hoverBorderColor: style.hoverBorderColor ?? '#115e59',
                        borderRadius: style.borderRadius ?? 8,
                      } });
                    } else {
                      const { background, textColor, borderColor,
                        hoverBackground, hoverTextColor, hoverBorderColor,
                        ...rest } = style;
                      onPatch({
                        variant: v === 'secondary' ? undefined : v,
                        style: Object.keys(rest).length ? rest : undefined,
                      });
                    }
                  }}>{l}</button>
              ))}
          </span>
        </div>
        <div className="field">
          <label>{tr('formBuilder.size')}</label>
          <span className="builder-prop-segmented" role="group"
            aria-label={tr('formBuilder.size')}>
            {([['small', 'Nhỏ'], ['middle', 'Vừa'], ['large', 'Lớn']] as const)
              .map(([v, l]) => (
                <button key={v} type="button"
                  className={(component.size ?? 'middle') === v ? 'active' : ''}
                  aria-pressed={(component.size ?? 'middle') === v}
                  onClick={() => onPatch({
                    size: v === 'middle' ? undefined : v })}>{l}</button>
              ))}
          </span>
        </div>
      </>)}
      <h4 className="builder-style-heading">Nền · Viền · Chữ</h4>
      <div className="builder-style-colors">
        {colorField(tr('formBuilder.background'), 'background', DS_TOKENS.color.surface)}
        {colorField(tr('formBuilder.border'), 'borderColor', DS_TOKENS.color.borderSubtle)}
        {colorField(tr('formBuilder.text'), 'textColor', DS_TOKENS.color.text)}
      </div>
      {(isButtonComponent(component.type) || component.type === 'modal') && (<>
        <div className="builder-style-colors">
          {colorField('Nền khi rê chuột', 'hoverBackground', '#115e59')}
          {colorField('Viền khi rê chuột', 'hoverBorderColor', '#115e59')}
          {colorField('Chữ khi rê chuột', 'hoverTextColor', '#ffffff')}
        </div>
        {(() => {
          const bg = style.background ?? (component.variant === 'primary'
            ? '#0f766e' : component.variant === 'danger' ? '#dc2626' : '#ffffff');
          const fg = style.textColor ?? (component.variant === 'primary'
            || component.variant === 'danger' ? '#ffffff' : '#1e1e1e');
          const ratio = contrastRatio(bg, fg);
          return ratio !== null && ratio < 4.5 ? (
            <p className="builder-contrast-warn" role="alert">
              Tương phản chữ/nền {ratio.toFixed(2)}:1, dưới chuẩn AA 4.5:1
            </p>
          ) : ratio !== null ? (
            <p className="builder-contrast-ok">
              Tương phản chữ/nền {ratio.toFixed(2)}:1, đạt AA
            </p>
          ) : null;
        })()}
      </>)}
      <div className="grid-3">
        <div className="field">
          <label htmlFor="prop-align">{tr('formBuilder.align')}</label>
          <span className="builder-prop-segmented" role="group"
            aria-label={tr('formBuilder.align')}>
            {([['left', tr('formBuilder.left')],
              ['center', tr('formBuilder.middle')],
              ['right', tr('formBuilder.right')]] as const).map(([v, l]) => (
              <button key={v} type="button"
                className={style.align === v ? 'active' : ''}
                aria-pressed={style.align === v}
                onClick={() => patchStyle({
                  align: style.align === v ? undefined : v })}>{l}</button>
            ))}
          </span>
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
      {/* R57 Giao diện depth: chữ, padding từng cạnh, margin, bóng */}
      <h4 className="builder-style-heading">Chữ · Độ mờ · Khoảng cách</h4>
      <div data-style-depth="true">
      <div className="grid-3">
        <div className="field">
          <label htmlFor="prop-font-size">Cỡ chữ</label>
          <TextField id="prop-font-size" type="number" min={10} max={32}
            value={style.fontSize ?? ''}
            onChange={(e) => patchStyle({ fontSize: e.target.value
              ? Number(e.target.value) : undefined })} />
        </div>
        <div className="field">
          <label htmlFor="prop-font-weight">Độ đậm</label>
          <SelectField id="prop-font-weight" value={style.fontWeight ?? ''}
            onChange={(e) => patchStyle({ fontWeight: e.target.value
              ? Number(e.target.value) as ComponentStyle['fontWeight']
              : undefined })}>
            <option value="">—</option>
            {[400, 500, 600, 700].map((w) => (
              <option key={w} value={w}>{w}</option>))}
          </SelectField>
        </div>
        <div className="field">
          <label htmlFor="prop-shadow">Bóng đổ</label>
          <SelectField id="prop-shadow" value={style.shadow ?? ''}
            onChange={(e) => patchStyle({ shadow: (e.target.value
              || undefined) as ComponentStyle['shadow'] })}>
            <option value="">—</option>
            <option value="none">Không</option>
            <option value="sm">Nhẹ</option>
            <option value="md">Rõ</option>
          </SelectField>
        </div>
      </div>
      <div className="field" data-style-opacity="true">
        <label htmlFor="prop-opacity">Độ mờ</label>
        <div className="builder-prop-fx-row">
          <input id="prop-opacity" type="range" min={20} max={100} step={5}
            value={Math.round((style.opacity ?? 1) * 100)}
            onChange={(e) => patchStyle({ opacity: Number(e.target.value) >= 100
              ? undefined : Number(e.target.value) / 100 })} />
          <span className="builder-prop-gutter">
            <span aria-hidden="true">{Math.round((style.opacity ?? 1) * 100)}%</span>
            <PropResetBtn modified={style.opacity !== undefined}
              onReset={() => patchStyle({ opacity: undefined })} />
          </span>
        </div>
      </div>
      <div className="builder-box-model" aria-label={tr('formBuilder.boxModel')}>
        <span className="bm-margin">Lề {style.marginTop ?? 0} · {style.marginBottom ?? 0}</span>
        <span className="bm-padding">Đệm {style.paddingTop ?? 0} {style.paddingRight ?? 0} {style.paddingBottom ?? 0} {style.paddingLeft ?? 0}</span>
        <span className="bm-content">Nội dung</span>
      </div>
      <div className="grid-2">
        {([['paddingTop', 'Đệm trên'], ['paddingRight', 'Đệm phải'],
          ['paddingBottom', 'Đệm dưới'], ['paddingLeft', 'Đệm trái'],
          ['marginTop', 'Lề trên'], ['marginBottom', 'Lề dưới']] as const)
          .map(([field, label]) => (
          <div className="field" key={field}>
            <label htmlFor={`prop-${field}`}>{label}</label>
            <TextField id={`prop-${field}`} type="number" min={-24} max={64}
              value={style[field] ?? ''}
              onChange={(e) => patchStyle({ [field]: e.target.value
                ? Number(e.target.value) : undefined })} />
          </div>
        ))}
      </div>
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
    case 'date':
      return (<>
        {checkField(tr('formBuilder.elementDateDefaultToday'),
          component.defaultToday === true,
          (defaultToday) => onPatch({ defaultToday }))}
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


/** R119 Toolbar root: editor nút có cấu trúc (nhãn/icon/nút chính/
 *  chuỗi action như nút bấm/search phải) thay JSON thô. Overflow =
 *  maxVisible ở editor cha; nút thừa vào menu "Thao tác khác". */
function ToolbarItemsEditor({ config, patchConfig }: {
  config: Record<string, unknown>;
  patchConfig: (patch: Record<string, unknown>) => void;
}) {
  type Item = {
    id: string; kind?: string; icon?: string; primary?: boolean;
    label?: { vi?: string; en?: string } | string;
    actions?: FormAction[];
    [key: string]: unknown;
  };
  const items = (config.items as Item[] | undefined) ?? [];
  const buttons = items.filter(
    (item) => item.kind !== 'search' && item.kind !== 'filter');
  const hasSearch = items.some(
    (item) => item.kind === 'search' || item.kind === 'filter');
  const patchItems = (nextButtons: Item[], search: boolean) => {
    patchConfig({
      items: [
        ...nextButtons,
        ...(search ? [{
          id: 'toolbarSearch', kind: 'search', icon: 'search',
          label: { vi: 'Tìm kiếm', en: 'Search' },
        }] : []),
      ],
    });
  };
  const patchButton = (index: number, patch: Partial<Item>) => {
    patchItems(buttons.map((item, i) => (i === index
      ? { ...item, ...patch } : item)), hasSearch);
  };
  const labelVi = (item: Item) => (typeof item.label === 'string'
    ? item.label : item.label?.vi ?? '');
  return (<>
    <div className="field">
      <label>{tr('formBuilder.toolbarButtons')}</label>
      {buttons.map((item, index) => (
        <div key={item.id} style={{
          border: '1px solid var(--ds-border-subtle, #dde3e6)',
          borderRadius: 8, padding: 8, marginBottom: 8,
          display: 'flex', flexDirection: 'column', gap: 6,
        }}>
          <div style={{ display: 'flex', gap: 6 }}>
            <TextField aria-label={`${tr('formBuilder.toolbarButtons')} ${index + 1}`}
              value={labelVi(item)}
              onChange={(event) => patchButton(index, {
                label: {
                  vi: event.target.value,
                  en: typeof item.label === 'object'
                    ? item.label.en : undefined,
                },
              })} />
            <SelectField aria-label="Icon" value={item.icon ?? 'plus'}
              onChange={(event) => patchButton(index, {
                icon: event.target.value,
              })}>
              {['plus', 'edit', 'print', 'download', 'upload',
                'refresh', 'search', 'filter', 'check', 'close',
                'delete', 'settings', 'home', 'file', 'more']
                .map((icon) => (
                  <option key={icon} value={icon}>{icon}</option>
                ))}
            </SelectField>
          </div>
          <CheckboxField className="builder-check"
            label={tr('formBuilder.toolbarPrimary')}
            checked={item.primary === true}
            onChange={(event) => patchButton(index, {
              primary: event.target.checked || undefined,
            })} />
          <ActionListEditor label={tr('formBuilder.toolbarAction')}
            actions={item.actions ?? []} componentIds={[]}
            onChange={(next) => patchButton(index, {
              actions: next.length ? next : undefined,
            })} />
          <div style={{ display: 'flex', gap: 6 }}>
            <Btn variant="ghost" size="sm" disabled={index === 0}
              onClick={() => {
                const next = [...buttons];
                [next[index - 1], next[index]] =
                  [next[index], next[index - 1]];
                patchItems(next, hasSearch);
              }}>↑</Btn>
            <Btn variant="ghost" size="sm"
              disabled={index === buttons.length - 1}
              onClick={() => {
                const next = [...buttons];
                [next[index + 1], next[index]] =
                  [next[index], next[index + 1]];
                patchItems(next, hasSearch);
              }}>↓</Btn>
            <Btn variant="ghost" size="sm"
              onClick={() => patchItems(
                buttons.filter((_, i) => i !== index), hasSearch)}>
              {tr('common.delete')}
            </Btn>
          </div>
        </div>
      ))}
      <Btn variant="secondary" size="sm" onClick={() => patchItems([
        ...buttons,
        { id: `btn-${Date.now()}`, kind: 'action', icon: 'plus',
          label: { vi: 'Nút mới', en: 'New button' } },
      ], hasSearch)}>
        {tr('formBuilder.toolbarAddButton')}
      </Btn>
    </div>
    <CheckboxField className="builder-check builder-check-mb12"
      label={tr('formBuilder.toolbarSearchRight')}
      checked={hasSearch}
      onChange={(event) => patchItems(buttons, event.target.checked)} />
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
      <CheckboxField className="builder-check builder-check-mb12"
        label={tr('formBuilder.toolbarPanel')}
        checked={config.panel !== false}
        onChange={(event) => patchConfig({
          panel: event.target.checked,
        })} />
      <ToolbarItemsEditor config={config} patchConfig={patchConfig} />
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
    {field !== 'sidePanel' && field !== 'commandBar' ? (<div className="field">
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

/** R48 gutter phải nhất quán mọi hàng property: fx + reset kèm
 *  chấm đã sửa (Appsmith JS toggle / Figma reset). */
function PropResetBtn({ modified, onReset }: {
  modified: boolean; onReset: () => void;
}) {
  if (!modified) return null;
  return (
    <Btn variant="ghost" size="sm" className="builder-prop-reset"
      aria-label={tr('formBuilder.propReset')}
      title={`${tr('formBuilder.propModified')} — ${tr('formBuilder.propReset')}`}
      onClick={onReset}>
      ↺<span className="builder-prop-modified-dot" aria-hidden="true" />
    </Btn>
  );
}

function FxToggleBtn({ active, onToggle }: {
  active: boolean; onToggle: () => void;
}) {
  return (
    <Btn variant="ghost" size="sm"
      className={`builder-prop-fx-btn${active ? ' active' : ''}`}
      aria-pressed={active}
      aria-label={tr('formBuilder.propFx')}
      title={tr('formBuilder.propFxHint')}
      onClick={onToggle}>
      fx
    </Btn>
  );
}

/** Hàng text có fx: giá trị chứa {{expr}} là biểu thức, gợi ý biến. */
function FxTextRow({ id, label, hint, value, variables, modified,
  onChange, onReset }: {
  id: string; label: string; hint?: string; value: string;
  variables: string[]; modified: boolean;
  onChange: (value: string) => void; onReset: () => void;
}) {
  const [fx, setFx] = useState(() => value.includes('{{'));
  const listId = `${id}-fx-vars`;
  return (
    <div className="field">
      <label htmlFor={id}>{label}{hint && <Hint text={hint} />}</label>
      <div className="builder-prop-fx-row">
        <TextField id={id} value={value}
          list={fx ? listId : undefined}
          placeholder={fx ? '{{variable}}' : undefined}
          onChange={(event) => onChange(event.target.value)} />
        <span className="builder-prop-gutter">
          <FxToggleBtn active={fx} onToggle={() => setFx((v) => !v)} />
          <PropResetBtn modified={modified} onReset={onReset} />
        </span>
      </div>
      {fx && (
        <datalist id={listId}>
          {variables.map((variable) => (
            <option key={variable} value={`{{${variable}}}`} />
          ))}
        </datalist>
      )}
    </div>
  );
}

/** Hàng fx boolean/số: biểu thức lưu propertyExpressions, đánh giá
 *  mẫu với biến = 1/true để báo lỗi ngay dưới hàng. */
function FxExprRow({ id, label, hint, value, variables, kind,
  onChange }: {
  id: string; label: string; hint: string; value: string;
  variables: string[]; kind: 'boolean' | 'number';
  onChange: (value: string | undefined) => void;
}) {
  const [open, setOpen] = useState(() => Boolean(value));
  const sampleScope = Object.fromEntries(
    variables.map((variable) => [variable, kind === 'boolean' ? true : 1]));
  const resolved = value.trim()
    ? resolveTemplateValue(`{{${value.trim()}}}`, sampleScope)
    : undefined;
  const invalid = Boolean(value.trim())
    && (kind === 'boolean'
      ? typeof resolved !== 'boolean'
      : typeof resolved !== 'number' || !Number.isFinite(resolved));
  return (
    <div className="field builder-prop-fx-expr">
      <div className="builder-prop-fx-row">
        <span style={{ flex: 1, fontSize: 12.5 }}>
          {label}<Hint text={hint} />
        </span>
        <span className="builder-prop-gutter">
          <FxToggleBtn active={open || Boolean(value)}
            onToggle={() => setOpen((v) => !v)} />
          <PropResetBtn modified={Boolean(value)}
            onReset={() => onChange(undefined)} />
        </span>
      </div>
      {(open || value) && (
        <>
          <TextField id={id} value={value} list={`${id}-vars`}
            placeholder={kind === 'boolean'
              ? 'soTien > 1000000' : 'hanMuc * 0.8'}
            aria-label={label}
            onChange={(event) => onChange(
              event.target.value || undefined)} />
          <datalist id={`${id}-vars`}>
            {variables.map((variable) => (
              <option key={variable} value={variable} />
            ))}
          </datalist>
          {invalid && (
            <div className="builder-prop-error" role="alert">
              {tr('formBuilder.errFxInvalid')}
            </div>
          )}
        </>
      )}
    </div>
  );
}

function PropertyPanel({ propQuery, paletteMode, identity, locale, component, components, variables, onPatch: rawOnPatch }: {
  propQuery: string;
  paletteMode: PaletteMode;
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
  // R47 panel properties kiểu Appsmith Content/Style + SurveyJS
  // Property Grid: hai tab lớn Nội dung/Giao diện, section
  // accordion theo thứ tự dùng nhiều trước, tìm property theo tên
  // hiển thị + tên kỹ thuật. Chỉ section liên quan mới hiện.
  const [bigTab, setBigTab] = useState<'content' | 'style' | 'actions' | 'rules'>('content');
  // R66 gom nhóm thu gọn như Appsmith/Retool: mặc định chỉ mở
  // Chung, nhóm phụ đóng, nhớ trạng thái; search mở đúng section khớp.
  const [openSections, setOpenSections] = useState<Set<string>>(() => {
    try {
      const saved = JSON.parse(localStorage.getItem(
        'builder-prop-open-sections') ?? 'null');
      if (Array.isArray(saved) && saved.length) return new Set(saved);
    } catch { /* mặc định Chung */ }
    return new Set(['basic']);
  });
  // R48 mặc định để chấm đã sửa/reset từng property; fx boolean/số
  // lưu propertyExpressions, biểu thức thắng giá trị tĩnh.
  // R48 definition cũ type variant (lookup...): inspector hiện
  // control gốc + Nguồn dữ liệu tương ứng; mọi sửa đổi qua panel
  // chuyển type thành gốc + cấu hình, giữ nhãn/biến/cấu hình cũ.
  const legacy = legacyVariantOf(component);
  const baseType = legacy?.baseType ?? component.type;
  const onPatch = (patch: Partial<FormComponent>) => rawOnPatch(
    legacy ? { ...migrateLegacyPatch(component), ...patch,
      type: patch.type ?? legacy.baseType } : patch);
  const defaults = createComponent(baseType, components);
  const patchFx = (key: 'required' | 'visible' | 'enabled'
    | 'min' | 'max', value: string | undefined) => onPatch({
    propertyExpressions: { ...component.propertyExpressions,
      [key]: value },
  });
  const duplicateVariable = (() => {
    if (!component.variable) return false;
    let found = false;
    const walk = (list: FormComponent[]) => {
      for (const other of list) {
        if (other.id !== component.id
          && other.variable === component.variable) found = true;
        walk(other.components ?? []);
        for (const section of [...(other.tabs ?? []),
          ...(other.steps ?? []), ...(other.sections ?? [])]) {
          walk(section.components);
        }
      }
    };
    walk(components);
    return found;
  })();
  useEffect(() => {
    if (paletteMode === 'advanced') {
      setBigTab('content');
      setOpenSections((prev) => new Set([...prev, 'advanced']));
    }
  }, [paletteMode]);
  const hasDatasource = ['select', 'radio', 'checkboxGroup', 'multiSelect',
    'masterDetail', 'gridData', 'dataObjectSelect', 'serviceModelSelect',
    'serviceButton', 'serviceModelTable', 'list', 'lookup', 'tagbox',
    'treeSelect', 'cardList'].includes(component.type);  const hasPageDatasource = ['datatable', 'kpi', 'chart', 'list']
    .includes(component.type);
  // UI loop R7: ẩn tab rỗng thay vì hiện 7 tab luôn (tab Nguồn dữ
  // liệu/Kiểm tra từng là ngõ cụt "không có..." với nhiều loại).
  const showDatasourceTab = hasDatasource || hasPageDatasource
    || supportsRecordBinding(component.type)
    || ['kanban', 'calendar', 'allocationPanel', 'record',
      'calculated', 'dynamicPanel', 'rating', 'matrix']
      .includes(component.type);
  const showValidationTab = !display;
  type PropSectionId = 'basic' | 'datasource' | 'validation'
    | 'condition' | 'event' | 'layout' | 'advanced';
  const propSections: Array<{
    id: PropSectionId; label: string; keywords: string; order: number;
  }> = [
    { id: 'basic', label: tr('formBuilder.sectionGeneral'),
      keywords: 'loai type nhan label bien variable placeholder mac dinh default nguon du lieu hanh dong action kieu',
      order: 1 },
    ...(showDatasourceTab ? [{ id: 'datasource' as const,
      label: tr('formBuilder.datasource'),
      keywords: 'nguon du lieu datasource lookup tra cuu autocomplete server phu thuoc depends label value field',
      order: 2 }] : []),
    ...(showValidationTab ? [{ id: 'validation' as const,
      label: tr('formBuilder.validationTab'),
      keywords: 'kiem tra validation bat buoc required pattern min max loi error',
      order: 3 }] : []),
    { id: 'condition', label: tr('common.condition'),
      keywords: 'dieu kien condition hien khi visibleIf bat khi enableIf bat buoc khi requiredIf',
      order: 4 },
    { id: 'event', label: tr('formBuilder.event'),
      keywords: 'su kien event trigger onChange onOpen onSearch onClick hanh dong action service gan assign',
      order: 5 },
    { id: 'layout', label: tr('formBuilder.sectionLayout'),
      keywords: 'bo cuc layout do rong span offset vi tri nhan',
      order: 6 },
    { id: 'advanced', label: tr('common.advanced'),
      keywords: 'nang cao advanced tooltip mo ta description tab order disabled',
      order: 7 },
  ];
  const foldQuery = propQuery.trim().toLowerCase()
    .normalize('NFD').replace(/[\u0300-\u036f]/g, '');
  const sectionMatches = (id: PropSectionId) => {
    if (!foldQuery) return true;
    const section = propSections.find((entry) => entry.id === id);
    return Boolean(section
      && (section.label.toLowerCase().includes(propQuery.trim().toLowerCase())
        || section.keywords.includes(foldQuery)));
  };
  // R79 4 tab kiểu FormEngine Main/Style/Actions/Rules:
  // Nội dung=Chung/Dữ liệu/Bố cục/Nâng cao, Sự kiện=event,
  // Quy tắc=Kiểm tra/Điều kiện. Search tìm xuyên tab.
  const sectionTab = (id: PropSectionId) => id === 'event'
    ? 'actions' : (id === 'validation' || id === 'condition')
      ? 'rules' : 'content';
  const sectionVisible = (id: PropSectionId) => bigTab !== 'style'
    && (Boolean(foldQuery) || sectionTab(id) === bigTab)
    && sectionMatches(id)
    && (Boolean(foldQuery) || bigTab !== 'content'
      || openSections.has(id));
  const toggleSection = (id: PropSectionId) => setOpenSections((prev) => {
    const next = new Set(prev);
    if (next.has(id)) next.delete(id); else next.add(id);
    try {
      localStorage.setItem('builder-prop-open-sections',
        JSON.stringify([...next]));
    } catch { /* bỏ qua */ }
    return next;
  });
  const sectionHeader = (id: PropSectionId) => {
    const section = propSections.find((entry) => entry.id === id);
    if (!section || bigTab === 'style'
      || (!foldQuery && sectionTab(id) !== bigTab)
      || !sectionMatches(id)) {
      return null;
    }
    const configured = id !== 'layout'
      && inspectorTabConfigured(component, id as 'basic');
    const open = Boolean(foldQuery) || bigTab !== 'content'
      || openSections.has(id);
    return (
      <Btn variant="ghost" key={id}
        className="builder-prop-section"
        style={{ order: section.order * 2 }}
        aria-expanded={open}
        aria-label={configured
          ? `${section.label} (${tr('formBuilder.configured')})`
          : section.label}
        onClick={() => toggleSection(id)}>
        <span>{section.label}</span>
        {configured && (
          <span className="builder-prop-tab-dot" aria-hidden="true" />)}
        <span className="builder-prop-chevron" aria-hidden="true">{open ? '▾' : '▸'}</span>
      </Btn>
    );
  };
  return (
    <div className="builder-prop-panel">
      <div className="builder-prop-head">
        <span className="builder-prop-head-name">
          {canvasDisplayText(resolveLabel(component.label, locale), identity.user)
            || shortPaletteLabel(
              PALETTE.find((item) => item.type === component.type)
                ?? { type: component.type, label: { vi: component.type, en: component.type } },
              locale)}
        </span>
        <span className="builder-prop-head-meta">
          {shortPaletteLabel(
            PALETTE.find((item) => item.type === component.type)
              ?? { type: component.type, label: { vi: component.type, en: component.type } },
            locale)} · {component.type}
          {component.variable ? ` · ${component.variable}` : ''}
        </span>
        {display && <Hint text={tr('formBuilder.displayDoesNotBindAVariableInto')} />}
      </div>
      <div className="builder-prop-tabs" role="tablist" aria-label={tr('formBuilder.propertyGroup')}>
        {([['content', tr('formBuilder.propContent')],
          ['style', tr('formBuilder.propStyle')],
          ['actions', tr('formBuilder.propActions')],
          ['rules', tr('formBuilder.propRules')]] as const).map(
          ([id, label]) => (
          <Btn variant="ghost" key={id} role="tab"
            aria-selected={bigTab === id}
            className={`builder-prop-tab${bigTab === id ? ' active' : ''}`}
            onClick={() => setBigTab(id)}>
            {label}
          </Btn>
          ))}
      </div>
      <div className="builder-prop-sections">
      {sectionHeader('basic')}
      {sectionVisible('basic') && (
      <div className="builder-prop-section-body" style={{ order: 3 }}>
      {dataPresetsFor(baseType).length > 0 && (
        <div className="field builder-data-preset">
          <label htmlFor="prop-data-preset">
            {tr('formBuilder.dataPreset')}
            <Hint text={tr('formBuilder.dataPresetHint')} />
          </label>
          <SelectField id="prop-data-preset"
            value={component.dataPreset
              ?? legacy?.dataPresetId
              ?? defaultDataPresetId(baseType)}
            onChange={(event) => {
              if (event.target.value) {
                onPatch(applyDataPreset(component, event.target.value));
              }
            }}>
            {dataPresetsFor(baseType).map((preset) => (
              <option key={preset.id} value={preset.id}>
                {resolveLabel(preset.label, locale)}
              </option>
            ))}
          </SelectField>
        </div>
      )}
      {legacy && variantPresetsFor(baseType).length === 0 && (
        <div className="muted" style={{ fontSize: 12, marginBottom: 8 }}
          data-legacy-type={component.type}>
          {component.type} → {legacy.baseType}.{' '}
          {tr('formBuilder.legacyTypeHint')}
        </div>
      )}
      {/* R47: variant nguồn dữ liệu/hành động/kiểu của control gốc
          (select/button/table/chart/panel) — không còn tile type
          riêng ở palette, cấu hình ở đây như SurveyJS/Appsmith. */}
      {variantPresetsFor(baseType).length > 0 && (
        <div className="field builder-variant-preset">
          <label htmlFor="prop-variant-preset">
            {baseType === 'button'
              ? tr('formBuilder.variantAction')
              : baseType === 'text'
                || baseType === 'chart'
                || baseType === 'panel'
                || baseType === 'textDisplay'
                || component.type === 'dynamicPanel'
                || component.type === 'calculated'
                ? tr('formBuilder.variantKind')
                : tr('formBuilder.variantSource')}
            <Hint text={tr('formBuilder.variantHint')} />
          </label>
          {variantPresetsFor(baseType).length <= 2 ? (
            <div className="builder-prop-segmented" role="group"
              aria-label={tr('formBuilder.variantKind')}>
              {variantPresetsFor(baseType).map((preset) => (
                <Btn key={preset.id} variant="ghost" size="sm"
                  aria-pressed={currentVariantId(component) === preset.id}
                  className={currentVariantId(component) === preset.id
                    ? 'active' : ''}
                  onClick={() => onPatch(applyVariantPreset(
                    component, preset.id))}>
                  {resolveLabel(preset.label, locale)}
                </Btn>
              ))}
            </div>
          ) : (
          <SelectField id="prop-variant-preset"
            value={currentVariantId(component)}
            onChange={(event) => {
              if (event.target.value) {
                onPatch(applyVariantPreset(
                  component, event.target.value));
              }
            }}>
            {variantPresetsFor(baseType).map((preset) => (
              <option key={preset.id} value={preset.id}>
                {resolveLabel(preset.label, locale)}
              </option>
            ))}
          </SelectField>
          )}
          {legacy && (
            <div className="muted" style={{ fontSize: 12, marginTop: 4 }}
              data-legacy-type={component.type}>
              {component.type} → {legacy.baseType}.{' '}
              {tr('formBuilder.legacyTypeHint')}
            </div>
          )}
          {/* R59: thiếu cấu hình nguồn hiện ngay dưới hàng Nguồn dữ
              liệu ở Chung, không chờ tới deploy mới biết. */}
          {deployConfigIssues([component])
            .filter((issue) => issue.message.includes('Nguồn dữ liệu'))
            .map((issue) => (
              <div key={issue.message} className="builder-prop-error"
                role="alert" data-ds-config-error>
                {issue.message}
              </div>
            ))}
        </div>
      )}
      {baseType === 'text' && component.textConfig?.multiline && (
        <div className="field" data-text-multiline-config>
          <label>{tr('formBuilder.multilineDisplay')}</label>
          <div className="grid-2">
            <div className="field">
              <label htmlFor="prop-text-rows">{tr('formBuilder.textRows')}</label>
              <TextField id="prop-text-rows" type="number" min={1} max={20}
                value={component.textConfig.rows ?? 4}
                onChange={(event) => onPatch({ textConfig: {
                  ...component.textConfig,
                  rows: Number(event.target.value) || 4 } })} />
            </div>
            <div className="field">
              <label htmlFor="prop-text-max">{tr('formBuilder.charLimit')}</label>
              <TextField id="prop-text-max" type="number" min={0}
                value={component.textConfig.maxLength ?? ''}
                onChange={(event) => onPatch({ textConfig: {
                  ...component.textConfig,
                  maxLength: event.target.value
                    ? Number(event.target.value) : undefined } })} />
            </div>
          </div>
          <CheckboxField className="builder-check" label="Tự giãn chiều cao"
            checked={Boolean(component.textConfig.autoGrow)}
            onChange={(event) => onPatch({ textConfig: {
              ...component.textConfig,
              autoGrow: event.target.checked || undefined } })} />
          <CheckboxField className="builder-check" label="Đếm ký tự"
            checked={Boolean(component.textConfig.showCount)}
            onChange={(event) => onPatch({ textConfig: {
              ...component.textConfig,
              showCount: event.target.checked || undefined } })} />
          <CheckboxField className="builder-check"
            label="Enter gửi (Shift+Enter xuống dòng)"
            checked={Boolean(component.textConfig.enterSubmits)}
            onChange={(event) => onPatch({ textConfig: {
              ...component.textConfig,
              enterSubmits: event.target.checked || undefined } })} />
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
            aria-invalid={duplicateVariable || undefined}
            onChange={(event) => onPatch({
              variable: event.target.value || undefined,
            })}  />
          {duplicateVariable && (
            <div className="builder-prop-error" role="alert">
              {tr('formBuilder.errVariableDuplicate')}
            </div>
          )}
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
          {(component.type !== 'textDisplay'
            || component.displayKind === 'alert'
            || component.displayKind === 'badge') && (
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
      {(component.type === 'progress'
        || component.displayKind === 'progress') && (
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
      {component.type === 'rating' && (
        <div className="grid-2" data-testid="rating-props">
          <div className="field">
            <label htmlFor="prop-rating-max">Thang điểm</label>
            <TextField id="prop-rating-max" type="number" min={1} max={10}
              value={component.rating?.max ?? 5}
              onChange={(event) => onPatch({ rating: {
                ...component.rating,
                max: Math.max(1, Math.min(10,
                  Number(event.target.value) || 5)) } })} />
          </div>
          <CheckboxField className="builder-check" label="Nửa sao"
            checked={Boolean(component.rating?.allowHalf)}
            onChange={(event) => onPatch({ rating: {
              ...component.rating,
              allowHalf: event.target.checked || undefined } })} />
          <CheckboxField className="builder-check" label="Hiện số"
            checked={Boolean(component.rating?.showValue)}
            onChange={(event) => onPatch({ rating: {
              ...component.rating,
              showValue: event.target.checked || undefined } })} />
        </div>
      )}
      {(component.type === 'matrix' || component.matrixConfig) && component.matrixConfig && (() => {
        const cfg = component.matrixConfig;
        const patchCfg = (next: typeof cfg) => onPatch({ type: 'matrix',
          repeat: true, components: undefined, matrixConfig: next });
        const slug = (v: string, fb: string) => v.toLowerCase()
          .normalize('NFD').replace(/[\u0300-\u036f]/g, '')
          .replace(/đ/g, 'd').replace(/[^a-z0-9]+/g, '_')
          .replace(/^_+|_+$/g, '') || fb;
        return (
        <div className="matrix-props" data-testid="matrix-props">
          <CheckboxField className="builder-check"
            label="Mỗi hàng phải điền ít nhất một ô"
            checked={Boolean(cfg.requireEachRow)}
            onChange={(event) => patchCfg({ ...cfg,
              requireEachRow: event.target.checked || undefined })} />
          <strong>Hàng</strong>
          {cfg.rows.map((row, i) => (
            <div key={row.key} className="matrix-props-row">
              <TextField aria-label={`Nhãn hàng ${i + 1}`}
                value={resolveLabel(row.label, 'vi')}
                onChange={(event) => patchCfg({ ...cfg, rows: cfg.rows.map(
                  (r, j) => j === i ? { ...r,
                    label: { vi: event.target.value, en: event.target.value } } : r) })} />
              <button type="button" aria-label={`Xoá hàng ${i + 1}`}
                disabled={cfg.rows.length <= 1}
                onClick={() => patchCfg({ ...cfg,
                  rows: cfg.rows.filter((_, j) => j !== i) })}>×</button>
            </div>
          ))}
          <button type="button" onClick={() => patchCfg({ ...cfg, rows: [
            ...cfg.rows, { key: slug(`hang ${cfg.rows.length + 1}`, 'row')
              + cfg.rows.length,
              label: { vi: `Hàng ${cfg.rows.length + 1}`,
                en: `Row ${cfg.rows.length + 1}` } }] })}>
            + Thêm hàng</button>
          <strong>Cột</strong>
          {cfg.columns.map((col, i) => (
            <div key={col.key} className="matrix-props-row">
              <TextField aria-label={`Nhãn cột ${i + 1}`}
                value={resolveLabel(col.label, 'vi')}
                onChange={(event) => patchCfg({ ...cfg, columns: cfg.columns.map(
                  (c, j) => j === i ? { ...c,
                    label: { vi: event.target.value, en: event.target.value } } : c) })} />
              <select aria-label={`Kiểu ô cột ${i + 1}`} value={col.cellType}
                onChange={(event) => patchCfg({ ...cfg, columns: cfg.columns.map(
                  (c, j) => j === i ? { ...c,
                    cellType: event.target.value as typeof c.cellType,
                    options: (event.target.value === 'radio'
                      || event.target.value === 'select')
                      ? (c.options?.length ? c.options : [
                        { label: { vi: 'Kém', en: 'Poor' }, value: 'poor' },
                        { label: { vi: 'Tốt', en: 'Good' }, value: 'good' }])
                      : c.options } : c) })}>
                <option value="radio">Chọn mức</option>
                <option value="checkbox">Hộp kiểm</option>
                <option value="text">Văn bản</option>
                <option value="number">Số</option>
                <option value="select">Danh sách</option>
              </select>
              <CheckboxField className="builder-check" label="Bắt buộc"
                checked={Boolean(col.required)}
                onChange={(event) => patchCfg({ ...cfg, columns: cfg.columns.map(
                  (c, j) => j === i ? { ...c,
                    required: event.target.checked || undefined } : c) })} />
              <button type="button" aria-label={`Xoá cột ${i + 1}`}
                disabled={cfg.columns.length <= 1}
                onClick={() => patchCfg({ ...cfg,
                  columns: cfg.columns.filter((_, j) => j !== i) })}>×</button>
            </div>
          ))}
          <button type="button" onClick={() => patchCfg({ ...cfg, columns: [
            ...cfg.columns, { key: `col${cfg.columns.length + 1}`,
              label: { vi: `Cột ${cfg.columns.length + 1}`,
                en: `Column ${cfg.columns.length + 1}` },
              cellType: 'text' as const }] })}>
            + Thêm cột</button>
          <button type="button" onClick={() => onPatch({ type: 'matrix',
            repeat: true, components: undefined,
            matrixConfig: createComponent('matrix', []).matrixConfig })}>
            Đặt lại hàng/cột mặc định</button>
        </div>
        );
      })()}
      {(component.type === 'dynamicPanel'
        || (component.type === 'subform' && !component.matrixConfig)) && (
        <div className="grid-2" data-testid="dynamic-props">
          <div className="field">
            <label htmlFor="prop-min-rows">Dòng tối thiểu</label>
            <TextField id="prop-min-rows" type="number" min={0}
              value={component.repeatConfig?.minRows
                ?? component.grid?.minRows ?? ''}
              onChange={(event) => onPatch({ repeatConfig: {
                ...component.repeatConfig,
                minRows: event.target.value
                  ? Number(event.target.value) : undefined } })} />
          </div>
          <div className="field">
            <label htmlFor="prop-max-rows">Dòng tối đa</label>
            <TextField id="prop-max-rows" type="number" min={0}
              value={component.repeatConfig?.maxRows
                ?? component.grid?.maxRows ?? ''}
              onChange={(event) => onPatch({ repeatConfig: {
                ...component.repeatConfig,
                maxRows: event.target.value
                  ? Number(event.target.value) : undefined } })} />
          </div>
          <CheckboxField className="builder-check" label="Zebra chẵn/lẻ"
            checked={Boolean(component.grid?.style?.zebra)}
            onChange={(event) => onPatch({ grid: { ...component.grid,
              style: { ...component.grid?.style,
                zebra: event.target.checked || undefined } } })} />
          {([
            ['oddRowColor', 'Màu dòng lẻ', '#ffffff'],
            ['evenRowColor', 'Màu dòng chẵn', '#f6f9fb'],
            ['headerBackgroundColor', 'Màu nền header', '#f5f5f5'],
            ['headerColor', 'Màu chữ header', '#434343'],
            ['selectedRowColor', 'Màu dòng được chọn', '#f3e2b3'],
            ['selectedRowTextColor', 'Màu chữ dòng được chọn', '#ffffff'],
            ['selectedCellColor', 'Màu ô đang chọn/sửa', '#f3e2b3'],
            ['selectedBorderColor', 'Màu viền ô chọn', '#8a6d3b'],
            ['hoverRowColor', 'Màu dòng hover', '#fafafa'],
            ['editingRowColor', 'Màu dòng đang sửa', '#f0fdfa'],
            ['toolbarBackgroundColor', 'Màu nền toolbar grid', '#fafafa'],
            ['filterIndicatorColor', 'Màu chỉ báo lọc header', '#0f766e'],
            ['accentColor', 'Màu nhấn (accent/sort/fill)', '#0f766e'],
            ['gridLineColor', 'Màu đường kẻ grid', '#e8e8e8'],
            ['groupHeaderBackgroundColor', 'Màu nền header nhóm/pivot', '#eef6f5'],
            ['groupHeaderColor', 'Màu chữ header nhóm/pivot', '#134e4a'],
          ] as const).map(([key, label, fallback]) => (
            <div className="field" key={key}>
              <label htmlFor={`prop-grid-${key}`}>{label}</label>
              <input id={`prop-grid-${key}`} type="color"
                value={component.grid?.style?.[key] ?? fallback}
                onChange={(event) => onPatch({ grid: { ...component.grid,
                  style: { ...component.grid?.style,
                    [key]: event.target.value } } })} />
            </div>
          ))}
          <div className="field">
            <label htmlFor="prop-grid-selected-border-width">Độ dày viền ô chọn (px, 0 = không viền)</label>
            <TextField id="prop-grid-selected-border-width" type="number" min={0} max={4}
              value={component.grid?.style?.selectedBorderWidth ?? 0}
              onChange={(event) => onPatch({ grid: { ...component.grid,
                style: { ...component.grid?.style,
                  selectedBorderWidth: Number(event.target.value) || 0 } } })} />
          </div>
          <div className="field">
            <label htmlFor="prop-grid-theme">Theme grid (preset style)</label>
            <SelectField id="prop-grid-theme"
              value={component.grid?.style?.theme ?? 'default'}
              onChange={(event) => onPatch({ grid: { ...component.grid,
                style: { ...component.grid?.style,
                  theme: event.target.value as NonNullable<
                    typeof component.grid>['style'] extends infer S
                    ? S extends { theme?: infer T } ? T : never : never } } })}>
              <option value="default">Mặc định (teal)</option>
              <option value="syncfusionMaterial">Syncfusion Material</option>
              <option value="syncfusionFluent">Syncfusion Fluent</option>
              <option value="devexpress">DevExpress GridView</option>
            </SelectField>
          </div>
          <div className="field">
            <label htmlFor="prop-grid-lines">Đường kẻ grid (gridLines)</label>
            <SelectField id="prop-grid-lines"
              value={component.grid?.style?.gridLines ?? 'both'}
              onChange={(event) => onPatch({ grid: { ...component.grid,
                style: { ...component.grid?.style,
                  gridLines: event.target.value as
                    'both' | 'horizontal' | 'vertical' | 'none' } } })}>
              <option value="both">Cả hai — kẻ ngang + dọc cột (mặc định)</option>
              <option value="horizontal">Chỉ kẻ ngang (dòng)</option>
              <option value="vertical">Chỉ kẻ dọc (cột)</option>
              <option value="none">Không đường kẻ trong</option>
            </SelectField>
          </div>
          <div className="field">
            <label htmlFor="prop-grid-header-icon-mode">Icon header cột (headerIconMode)</label>
            <SelectField id="prop-grid-header-icon-mode"
              value={component.grid?.style?.headerIconMode ?? 'menu'}
              onChange={(event) => onPatch({ grid: { ...component.grid,
                style: { ...component.grid?.style,
                  headerIconMode: event.target.value as
                    'filterOnly' | 'sortOnly' | 'menu' | 'both' | 'none' } } })}>
              <option value="menu">Chỉ ⋮ — sort/filter/columns (mặc định)</option>
              <option value="filterOnly">Chỉ phễu — mở thẳng lọc</option>
              <option value="sortOnly">Chỉ mũi tên lên/xuống — sắp xếp</option>
              <option value="both">Phễu + ⋮</option>
              <option value="none">Không icon header</option>
            </SelectField>
          </div>
          <div className="field">
            <label htmlFor="prop-grid-density">Mật độ dòng</label>
            <SelectField id="prop-grid-density"
              value={component.grid?.style?.density ?? 'compact'}
              onChange={(event) => onPatch({ grid: { ...component.grid,
                style: { ...component.grid?.style,
                  density: event.target.value as 'compact' | 'comfortable' } } })}>
              <option value="compact">Gọn</option>
              <option value="comfortable">Thoáng</option>
            </SelectField>
          </div>
          <GridContainerPropertyEditor value={component.grid?.container}
            onChange={(container) => onPatch({ grid: {
              ...component.grid, container } })} />
          {([
            ['multiSort', 'Multi-sort Shift+bấm header'],
            ['operatorFilters', 'Lọc theo toán tử (between/gt/…)'],
            ['pivot', 'Panel Pivot tổng hợp theo nhóm'],
          ] as const).map(([key, label]) => (
            <CheckboxField key={key} className="builder-check" label={label}
              checked={component.grid?.enterprise?.[key] !== false}
              onChange={(event) => onPatch({ grid: { ...component.grid,
                enterprise: { ...component.grid?.enterprise,
                  [key]: event.target.checked } } })} />
          ))}
          <div className="field">
            <label htmlFor="prop-grid-frozen-rows">Đóng băng N dòng đầu (frozen rows)</label>
            <TextField id="prop-grid-frozen-rows" type="number" min={0} max={10}
              value={component.grid?.enterprise?.frozenRows ?? 0}
              onChange={(event) => onPatch({ grid: { ...component.grid,
                enterprise: { ...component.grid?.enterprise,
                  frozenRows: Math.max(0, Math.min(10,
                    Number(event.target.value) || 0)) } } })} />
          </div>
          {([
            ['bulkEdit', 'Sửa hàng loạt (bulk edit)'],
            ['fillHandle', 'Fill handle ô vuông kéo điền như Excel'],
            ['columnResize', 'Kéo đổi rộng cột'],
          ] as const).map(([key, label]) => (
            <CheckboxField key={key} className="builder-check" label={label}
              checked={component.grid?.editing?.[key] !== false}
              onChange={(event) => onPatch({ grid: { ...component.grid,
                editing: { ...component.grid?.editing,
                  [key]: event.target.checked } } })} />
          ))}
          <div className="field">
            <label htmlFor="prop-grid-dirty-indicator-style">Chỉ báo đã sửa (dirty) — một loại cho ô và dòng</label>
            <SelectField id="prop-grid-dirty-indicator-style"
              value={component.grid?.editing?.dirtyIndicatorStyle
                ?? (component.grid?.editing?.dirtyIndicator === false ? 'none' : 'triangle')}
              onChange={(event) => onPatch({ grid: { ...component.grid,
                editing: { ...component.grid?.editing,
                  dirtyIndicator: undefined,
                  dirtyIndicatorStyle: event.target.value as 'triangle' | 'dot' | 'none' } } })}>
              <option value="triangle">Tam giác góc ô</option>
              <option value="dot">Chấm tròn</option>
              <option value="none">Tắt</option>
            </SelectField>
          </div>
          {(component.components ?? []).filter((c) => c.variable).map((child) => {
            const variable = child.variable as string;
            const cfg = component.grid?.columns?.find((c) => c.variable === variable) ?? { variable };
            const patchCol = (next: Partial<typeof cfg>) => onPatch({ grid: {
              ...component.grid,
              columns: [...(component.grid?.columns ?? []).filter((c) => c.variable !== variable),
                { ...cfg, ...next, variable }] } });
            return (
              <div key={variable} className="field" data-grid-column-props={variable}>
                <label>{`Cột ${variable}: rộng / ghim`}</label>
                <SelectField aria-label={`Kiểu rộng cột ${variable}`}
                  value={cfg.widthMode ?? 'fixed'}
                  onChange={(e) => patchCol({ widthMode: e.target.value as typeof cfg.widthMode })}>
                  <option value="fixed">Fixed (px)</option>
                  <option value="auto">Auto — vừa nội dung</option>
                  <option value="star">Star — chia phần còn lại</option>
                </SelectField>
                <TextField aria-label={`Rộng cột ${variable}`} type="number"
                  value={cfg.width ?? ''} placeholder={cfg.widthMode === 'star' ? 'Tỉ lệ star' : 'Rộng px'}
                  onChange={(e) => patchCol({ width: e.target.value ? Number(e.target.value) : undefined })} />
                <TextField aria-label={`Rộng tối thiểu cột ${variable}`} type="number"
                  value={cfg.minWidth ?? ''} placeholder="Min px"
                  onChange={(e) => patchCol({ minWidth: e.target.value ? Number(e.target.value) : undefined })} />
                <TextField aria-label={`Rộng tối đa cột ${variable}`} type="number"
                  value={cfg.maxWidth ?? ''} placeholder="Max px"
                  onChange={(e) => patchCol({ maxWidth: e.target.value ? Number(e.target.value) : undefined })} />
                <SelectField aria-label={`Ghim cột ${variable}`}
                  value={cfg.pinned ?? 'none'}
                  onChange={(e) => patchCol({ pinned: e.target.value as typeof cfg.pinned })}>
                  <option value="none">Không ghim</option>
                  <option value="left">Ghim trái (fixed left)</option>
                  <option value="right">Ghim phải (fixed right)</option>
                </SelectField>
                <CheckboxField className="builder-check" label="Cho kéo resize"
                  checked={cfg.resizable !== false}
                  onChange={(e) => patchCol({ resizable: e.target.checked })} />
                {child.type === 'date' ? (
                  <ColumnFormatFields kind="date" idPrefix={variable}
                    date={cfg.date ?? child.dateConfig}
                    onDate={(date) => patchCol({ date })}
                    onNumeric={() => undefined} />
                ) : null}
                {child.type === 'number' ? (
                  <ColumnFormatFields kind="numeric" idPrefix={variable}
                    numeric={cfg.numeric ?? child.numberConfig}
                    onDate={() => undefined}
                    onNumeric={(numeric) => patchCol({ numeric })} />
                ) : null}
              </div>
            );
          })}
          {component.repeatConfig?.minRows !== undefined
            && component.repeatConfig?.maxRows !== undefined
            && component.repeatConfig.minRows
              > component.repeatConfig.maxRows && (
            <div className="builder-prop-error" role="alert">
              Dòng tối thiểu lớn hơn dòng tối đa
            </div>)}
        </div>
      )}
      {(component.type === 'calculated' || component.type === 'number'
          || component.computed) && (
        <Hint text="Biểu thức ở section Dữ liệu; giá trị chỉ đọc, tự tính lại khi biến nguồn đổi." />
      )}
      {(component.type === 'actionButton' || component.type === 'button') && (
        <ActionEditor component={component} onPatch={onPatch} />
      )}
      {component.type === 'chart' && (
        <ChartEditor component={component} variables={variables} onPatch={onPatch} />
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
      {component.type === 'date' && (
        <div className="field" data-date-format-props="true">
          <label>Định dạng ngày (date format)</label>
          <ColumnFormatFields kind="date" idPrefix={component.id}
            date={component.dateConfig}
            onDate={(dateConfig) => onPatch({ dateConfig })}
            onNumeric={() => undefined} />
        </div>
      )}
      {component.type === 'number' && (
        <div className="field" data-numeric-format-props="true">
          <label>Định dạng số (numeric)</label>
          <ColumnFormatFields kind="numeric" idPrefix={component.id}
            numeric={component.numberConfig
              ?? (component.percent ? { kind: 'percent' } : undefined)}
            onDate={() => undefined}
            onNumeric={(numberConfig) => onPatch({ numberConfig,
              percent: numberConfig.kind === 'percent'
                ? true : undefined })} />
        </div>
      )}
      {component.masked && (
        <div className="field">
          <label htmlFor="prop-mask">{tr('formBuilder.mask')}</label>
          <TextField id="prop-mask" value={component.masked.mask}
            onChange={(event) => onPatch({
              masked: { ...component.masked, mask: event.target.value },
            })} />
        </div>
      )}
      {component.currency && (
        <div className="grid-2">
          <div className="field">
            <label htmlFor="prop-currency-code">
              {tr('formBuilder.currencyCode')}</label>
            <TextField id="prop-currency-code"
              value={component.currency.code ?? 'VND'}
              onChange={(event) => onPatch({
                currency: { ...component.currency,
                  code: event.target.value },
              })} />
          </div>
          <div className="field">
            <label htmlFor="prop-currency-min">
              {tr('formBuilder.currencyMin')}</label>
            <TextField id="prop-currency-min" type="number"
              value={component.currency.min ?? ''}
              onChange={(event) => onPatch({
                currency: { ...component.currency,
                  min: event.target.value || undefined },
              })} />
          </div>
        </div>
      )}
      <FxTextRow id="prop-label" label={tr('common.label')}
        hint={tr('formBuilder.labelShownToUsersOneTextFor')}
        value={singleTextValue(component.label)} variables={variables}
        modified={singleTextValue(component.label)
          !== singleTextValue(defaults.label)}
        onChange={(value) => onPatch({ label: withSingleText(value) })}
        onReset={() => onPatch({ label: defaults.label })} />
      <div className="field">
        <label>{tr('field.labelPosition')}</label>
        <span className="builder-prop-segmented" role="group"
          aria-label={tr('field.labelPosition')}>
          {([['', 'Mặc định'], ['top', 'Trên'], ['left', 'Trái'],
            ['hidden', 'Ẩn']] as const).map(([v, l]) => (
            <button key={v || 'default'} type="button"
              className={(component.labelPosition ?? '') === v ? 'active' : ''}
              aria-pressed={(component.labelPosition ?? '') === v}
              onClick={() => onPatch({
                labelPosition: (v || undefined) as
                  FormComponent['labelPosition'],
              })}>{l}</button>
          ))}
        </span>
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
        <FxTextRow id="prop-placeholder"
          label={tr('formBuilder.placeholder')}
          hint={tr('formBuilder.hintTextWhenTheFieldIsEmpty')}
          value={singleTextValue(component.placeholder)}
          variables={variables}
          modified={Boolean(singleTextValue(component.placeholder))}
          onChange={(value) => onPatch({
            placeholder: value ? withSingleText(value) : undefined,
          })}
          onReset={() => onPatch({ placeholder: undefined })} />
      )}
      {!display && component.type !== 'hidden'
        && component.type !== 'calculated' && (<>
        <FxTextRow id="prop-default-value"
          label={tr('formBuilder.propDefaultValue')}
          hint={tr('formBuilder.propDefaultValueHint')}
          value={component.defaultValue === undefined
            ? '' : String(component.defaultValue)}
          variables={variables}
          modified={component.defaultValue !== undefined}
          onChange={(value) => onPatch({
            defaultValue: value === '' ? undefined
              : component.type === 'number' && !value.includes('{{')
                && !Number.isNaN(Number(value)) ? Number(value) : value,
          })}
          onReset={() => onPatch({ defaultValue: undefined })} />
        <div className="builder-prop-fx-row">
          <CheckboxField className="builder-check builder-check-mb12" label={tr('common.required')} checked={Boolean(component.required)} onChange={(event) => onPatch({ required: event.target.checked || undefined })} />
          <span className="builder-prop-gutter">
            <PropResetBtn modified={Boolean(component.required)
              || Boolean(component.propertyExpressions?.required)}
              onReset={() => onPatch({ required: undefined,
                propertyExpressions: {
                  ...component.propertyExpressions,
                  required: undefined } })} />
          </span>
        </div>
        <FxExprRow id="prop-fx-required"
          label={`${tr('common.required')} (fx)`}
          hint={tr('formBuilder.propFxBoolHint')}
          value={component.propertyExpressions?.required ?? ''}
          variables={variables} kind="boolean"
          onChange={(value) => patchFx('required', value)} />
      </>)}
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
      </div>)}
      {sectionHeader('datasource')}
      {sectionVisible('datasource') && (
      <div className="builder-prop-section-body" style={{ order: 5 }}>
        {component.type === 'calculated' && (
          <div className="field">
            <label htmlFor="prop-computed">Biểu thức tính toán
              <Hint text="Ví dụ amount * qty; chỉ đọc, tự tính lại." />
            </label>
            <TextField id="prop-computed" value={component.computed ?? ''}
              placeholder="price * quantity"
              onChange={(event) => onPatch({
                computed: event.target.value || undefined,
                readonly: true })} />
            {component.computed
              && !/^[\w\s+\-*/().%<>=!&|?:,]+$/.test(component.computed) && (
              <div className="builder-prop-error" role="alert">
                Biểu thức chưa hợp lệ
              </div>)}
          </div>
        )}
        {(component.type === 'rating'
          || component.type === 'dynamicPanel') && (
          <p className="muted" style={{ fontSize: 12 }}>
            {component.type === 'rating'
              ? 'Giá trị điểm lưu vào biến; thang điểm ở Chung.'
              : 'Mỗi dòng là một object trong biến mảng; trường con sửa trên canvas.'}
          </p>
        )}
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
        {component.type !== 'record' && (hasPageDatasource ? (
          <PageDatasourceEditor identity={identity} component={component} variables={variables}
            onPatch={onPatch} />
        ) : hasDatasource ? (
          <DatasourceEditor identity={identity} component={component}
            variables={variables} onPatch={onPatch} />
        ) : !supportsRecordBinding(component.type)
          && component.type !== 'kanban'
          && component.type !== 'calendar'
          && component.type !== 'allocationPanel'
          && component.type !== 'calculated'
          && component.type !== 'rating'
          && component.type !== 'dynamicPanel' ? (
          <p className="muted" style={{ fontSize: 12 }}>
            {tr('formBuilder.noDatasource')}
            <Hint text={tr('formBuilder.availableOnSelectRadioCheckboxGroupMultiSelectData')} />
          </p>
        ) : null)}
      </div>)}
      {sectionHeader('layout')}
      {sectionVisible('layout') && (
      <div className="builder-prop-section-body" style={{ order: 13 }}>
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
        <label>{tr('formBuilder.layout')} <Hint text={tr('formBuilder.msg12ColumnGridSpanOffset')} /></label>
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
          <div className="layout-sliders">
            <label>Độ rộng
              <input type="range" min={1} max={12} step={1}
                aria-label={tr('formBuilder.widthColumns')}
                value={layoutSpan(component)}
                onChange={(event) => onPatch({
                  span: Number(event.target.value) >= 12
                    ? undefined : Number(event.target.value) })} />
              <input type="number" min={1} max={12}
                aria-label={tr('formBuilder.widthColumnCount')}
                value={layoutSpan(component)}
                onChange={(event) => onPatch({
                  span: Math.min(12, Math.max(1,
                    Number(event.target.value) || 1)) >= 12
                    ? undefined
                    : Math.min(12, Math.max(1,
                      Number(event.target.value) || 1)) })} />
            </label>
            <label>Lệch trái
              <input type="range" min={0} max={11} step={1}
                aria-label={tr('formBuilder.offsetColumns')}
                value={layoutOffset(component)}
                onChange={(event) => onPatch({
                  offset: Number(event.target.value) === 0
                    ? undefined : Number(event.target.value) })} />
              <input type="number" min={0} max={11}
                aria-label={tr('formBuilder.offsetColumnCount')}
                value={layoutOffset(component)}
                onChange={(event) => onPatch({
                  offset: Math.min(11, Math.max(0,
                    Number(event.target.value) || 0)) === 0
                    ? undefined
                    : Math.min(11, Math.max(0,
                      Number(event.target.value) || 0)) })} />
            </label>
          </div>
        </div>
      </div>
      </div>)}
      {bigTab === 'style' && (
        <StyleEditor component={component} onPatch={onPatch} />
      )}
      {sectionHeader('advanced')}
      {sectionVisible('advanced') && (
      <div className="builder-prop-section-body" style={{ order: 15 }}>
      <div className="grid-2">
        <div className="field">
          <label htmlFor="prop-tooltip">Chú thích (tooltip)<Hint text={tr('formBuilder.showAIconNextToTheLabel')} /></label>
          <TextField id="prop-tooltip" value={singleTextValue(component.tooltip)}
            placeholder="Giải thích khi rê chuột vào icon ?"
            onChange={(event) => onPatch({
              tooltip: event.target.value
                ? withSingleText(event.target.value) : undefined,
            })}  />
        </div>
        <div className="field">
          <label>Vị trí chú thích</label>
          <span className="builder-prop-segmented" role="group"
            aria-label="Vị trí chú thích">
            {([['top', 'Trên'], ['bottom', 'Dưới'], ['left', 'Trái'],
              ['right', 'Phải']] as const).map(([v, l]) => (
              <button key={v} type="button"
                className={(component.tooltipPosition ?? 'top') === v ? 'active' : ''}
                aria-pressed={(component.tooltipPosition ?? 'top') === v}
                onClick={() => onPatch({
                  tooltipPosition: v === 'top' ? undefined : v })}>{l}</button>
            ))}
          </span>
        </div>
        <div className="field">
          <label htmlFor="prop-desc">{tr('common.description')}<Hint text={tr('formBuilder.helperTextUnderTheFieldEG')} /></label>
          <TextField id="prop-desc" value={singleTextValue(component.description)}
            onChange={(event) => onPatch({
              description: event.target.value
                ? withSingleText(event.target.value) : undefined,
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
        <div className="field">
          <label htmlFor="prop-tabindex">{tr('formBuilder.tabOrder')}</label>
          <TextField id="prop-tabindex" type="number" value={component.tabIndex ?? ''}
            onChange={(event) => onPatch({
              tabIndex: event.target.value
                ? Number(event.target.value) : undefined,
            })}  />
        </div>
      </div>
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
      </div>)}
      {sectionHeader('validation')}
      {sectionVisible('validation') && (
      <div className="builder-prop-section-body" style={{ order: 7 }}>
        <ValidationEditor component={component} variables={variables}
          onPatch={onPatch} />
      </div>
      )}
      {sectionHeader('event')}
      {sectionVisible('event') && (
      <div className="builder-prop-section-body" style={{ order: 11 }}>
        <EventEditor identity={identity} locale={locale}
          component={component} components={components}
          variables={variables} onPatch={onPatch} />
      </div>
      )}
      {sectionHeader('condition')}
      {sectionVisible('condition') && (
      <div className="builder-prop-section-body" style={{ order: 9 }}>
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
      <FxExprRow id="prop-fx-visible"
        label={`${tr('formBuilder.showWhen')} (fx)`}
        hint={tr('formBuilder.propFxBoolHint')}
        value={component.propertyExpressions?.visible ?? ''}
        variables={variables} kind="boolean"
        onChange={(value) => patchFx('visible', value)} />
      <FxExprRow id="prop-fx-enabled"
        label={`${tr('formBuilder.enableWhen')} (fx)`}
        hint={tr('formBuilder.propFxBoolHint')}
        value={component.propertyExpressions?.enabled ?? ''}
        variables={variables} kind="boolean"
        onChange={(value) => patchFx('enabled', value)} />
      </div>)}
      </div>
    </div>
  );
}


/** Editor cột bảng dùng chung cho list/queryTable/masterDetail. */
/** Datatable depth settings: group/select/expandable/rules/pagination. */
function DatatableOptionsEditor({ component, variables = [], onPatch }: {
  component: FormComponent;
  variables?: string[];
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
      {/* R57 sort/filter/pagination mặc định + row action */}
      <div data-table-config="true">
      <div className="grid-2">
        <div className="field">
          <label htmlFor="prop-table-sort">{tr('formBuilder.tableSort')}</label>
          <SelectField id="prop-table-sort"
            value={component.tableConfig?.defaultSortField ?? ''}
            onChange={(e) => onPatch({ tableConfig: {
              ...component.tableConfig,
              defaultSortField: e.target.value || undefined } })}>
            <option value="">—</option>
            {(component.columns ?? []).map((column) => (
              <option key={column.name} value={column.name}>
                {column.name}</option>))}
          </SelectField>
        </div>
        <div className="field">
          <label htmlFor="prop-table-sort-dir">{tr('formBuilder.tableSortDir')}</label>
          <SelectField id="prop-table-sort-dir"
            value={component.tableConfig?.defaultSortDir ?? 'asc'}
            onChange={(e) => onPatch({ tableConfig: {
              ...component.tableConfig,
              defaultSortDir: e.target.value as 'asc' | 'desc' } })}>
            <option value="asc">{tr('formBuilder.tableAsc')}</option>
            <option value="desc">{tr('formBuilder.tableDesc')}</option>
          </SelectField>
        </div>
        <div className="field">
          <label htmlFor="prop-table-filter">{tr('formBuilder.tableFilter')}</label>
          <SelectField id="prop-table-filter"
            value={component.tableConfig?.filterMode ?? 'column'}
            onChange={(e) => onPatch({ tableConfig: {
              ...component.tableConfig,
              filterMode: e.target.value as
                NonNullable<FormComponent['tableConfig']>['filterMode'] } })}>
            <option value="column">{tr('formBuilder.tableFilterColumn')}</option>
            <option value="toolbar">{tr('formBuilder.tableFilterToolbar')}</option>
            <option value="none">{tr('formBuilder.tableOff')}</option>
          </SelectField>
        </div>
        <div className="field">
          <label htmlFor="prop-table-pagination">{tr('formBuilder.tablePagination')}</label>
          <SelectField id="prop-table-pagination"
            value={component.tableConfig?.paginationMode ?? 'pager'}
            onChange={(e) => onPatch({ tableConfig: {
              ...component.tableConfig,
              paginationMode: e.target.value as
                NonNullable<FormComponent['tableConfig']>['paginationMode'] },
              infiniteScroll: e.target.value === 'infinite'
                ? true : undefined })}>
            <option value="pager">{tr('formBuilder.tablePage')}</option>
            <option value="infinite">{tr('formBuilder.tableInfinite')}</option>
            <option value="none">{tr('formBuilder.tableAll')}</option>
          </SelectField>
        </div>
      </div>
      <div className="grid-2">
        <CheckboxField className="builder-check"
          label={tr('formBuilder.tableSearch')}
          checked={component.tableConfig?.searchEnabled !== false}
          onChange={(e) => onPatch({ tableConfig: {
            ...component.tableConfig,
            searchEnabled: e.target.checked ? undefined : false } })} />
        <div className="field">
          <label htmlFor="prop-table-density">
            {tr('formBuilder.tableDensity')}</label>
          <SelectField id="prop-table-density"
            value={component.tableConfig?.density ?? 'default'}
            onChange={(e) => onPatch({ tableConfig: {
              ...component.tableConfig,
              density: e.target.value as 'compact' | 'default' } })}>
            <option value="default">{tr('formBuilder.tableDefault')}</option>
            <option value="compact">{tr('formBuilder.tableCompact')}</option>
          </SelectField>
        </div>
      </div>
      <div className="field">
        <label htmlFor="prop-table-grid-lines">Đường kẻ grid (gridLines)</label>
        <SelectField id="prop-table-grid-lines"
          value={component.tableConfig?.gridLines ?? 'both'}
          onChange={(e) => onPatch({ tableConfig: {
            ...component.tableConfig,
            gridLines: e.target.value as
              'both' | 'horizontal' | 'vertical' | 'none' } })}>
          <option value="both">Cả hai — kẻ ngang + dọc cột (mặc định)</option>
          <option value="horizontal">Chỉ kẻ ngang (dòng)</option>
          <option value="vertical">Chỉ kẻ dọc (cột)</option>
          <option value="none">Không đường kẻ trong</option>
        </SelectField>
      </div>
      <div className="field">
        <label htmlFor="prop-table-header-icon-mode">Icon header cột (headerIconMode)</label>
        <SelectField id="prop-table-header-icon-mode"
          value={component.tableConfig?.headerIconMode ?? 'menu'}
          onChange={(e) => onPatch({ tableConfig: {
            ...component.tableConfig,
            headerIconMode: e.target.value as
              'filterOnly' | 'sortOnly' | 'menu' | 'both' | 'none' } })}>
          <option value="menu">Chỉ ⋮ — sort/filter/columns (mặc định)</option>
          <option value="filterOnly">Chỉ phễu — mở thẳng lọc</option>
          <option value="sortOnly">Chỉ mũi tên lên/xuống — sắp xếp</option>
          <option value="both">Phễu + ⋮</option>
          <option value="none">Không icon header</option>
        </SelectField>
      </div>
      <GridContainerPropertyEditor value={component.tableConfig?.container}
        onChange={(container) => onPatch({ tableConfig: {
          ...component.tableConfig, container } })} />
      <FxExprRow id="prop-table-pagesize-fx" label="Số dòng mỗi trang (fx)"
        hint="Biểu thức số, ví dụ soDong; thắng cỡ trang tĩnh"
        value={component.propertyExpressions?.pageSize ?? ''}
        variables={variables} kind="number"
        onChange={(value) => onPatch({ propertyExpressions: {
          ...component.propertyExpressions, pageSize: value } })} />
      <div className="field">
        <label>{tr('formBuilder.tableRowActions')}</label>
        {(component.tableConfig?.rowActions ?? []).map((action, index) => (
          <div key={index} className="builder-option" style={{ marginTop: 6 }}
            data-row-action={index}>
            <TextField aria-label={tr('formBuilder.tableRowActionLabel')} value={action.label}
              onChange={(e) => onPatch({ tableConfig: {
                ...component.tableConfig,
                rowActions: (component.tableConfig?.rowActions ?? [])
                  .map((a, i) => i === index
                    ? { ...a, label: e.target.value } : a) } })} />
            <SelectField aria-label={tr('formBuilder.tableRowActionKind')} value={action.kind}
              onChange={(e) => onPatch({ tableConfig: {
                ...component.tableConfig,
                rowActions: (component.tableConfig?.rowActions ?? [])
                  .map((a, i) => i === index
                    ? { ...a, kind: e.target.value as typeof a.kind } : a) } })}>
              <option value="navigation">{tr('formBuilder.tableOpenLink')}</option>
              <option value="event">{tr('formBuilder.tableEmitEvent')}</option>
              <option value="assign">{tr('formBuilder.tableAssign')}</option>
            </SelectField>
            <TextField aria-label={tr('formBuilder.tableRowActionTarget')}
              placeholder="/ho-so/{id}" value={action.target ?? ''}
              onChange={(e) => onPatch({ tableConfig: {
                ...component.tableConfig,
                rowActions: (component.tableConfig?.rowActions ?? [])
                  .map((a, i) => i === index
                    ? { ...a, target: e.target.value || undefined } : a) } })} />
            <DsIconBtn label={tr('formBuilder.tableDeleteAction')} danger
              onClick={() => onPatch({ tableConfig: {
                ...component.tableConfig,
                rowActions: (component.tableConfig?.rowActions ?? [])
                  .filter((_, i) => i !== index) } })}
              icon={<DeleteOutlined />} dataIcon="trash" />
          </div>
        ))}
        <DsIconBtn label={tr('formBuilder.tableAddAction')}
          onClick={() => onPatch({ tableConfig: {
            ...component.tableConfig,
            rowActions: [...(component.tableConfig?.rowActions ?? []),
              { label: tr('formBuilder.tableOpen'), kind: 'navigation' as const,
                target: '/ho-so/{id}' }] } })}
          icon={<PlusOutlined />} dataIcon="plus" />
      </div>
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
            <DsIconBtn label={tr('formBuilder.deleteRule')} danger
              onClick={() => setRules(rules.filter((_, i) => i !== index))} icon={<DeleteOutlined />} dataIcon="trash" />
          </div>
        ))}
        <DsIconBtn label={tr('common.addRule')} onClick={() => setRules([...rules,
          { field: 'status', operator: 'eq', value: '', background: DS_TOKENS.color.successBg }])} icon={<PlusOutlined />} dataIcon="plus" />
      </div>
    </div>
  );
}

/** R138 properties cột date/numeric (Syncfusion format+edit params,
 *  DevExpress dataType+format): date format dd/MM/yyyy + giờ;
 *  numeric kind integer/float/currency/percent + decimals +
 *  rounding + mã tiền. Dùng chung cột lưới Form và cột Page. */
function ColumnFormatFields(props: {
  kind: 'date' | 'numeric';
  date?: DateColumnConfig;
  numeric?: NumericColumnConfig;
  onDate: (next: DateColumnConfig) => void;
  onNumeric: (next: NumericColumnConfig) => void;
  idPrefix: string;
}) {
  if (props.kind === 'date') {
    const format = props.date?.format ?? 'dd/MM/yyyy';
    const preset = (DATE_FORMAT_PRESETS as readonly string[])
      .includes(format) ? format : 'custom';
    return (
      <>
        <SelectField aria-label="Định dạng ngày (date format)"
          data-column-date-format={props.idPrefix}
          value={preset}
          onChange={(e) => props.onDate({ ...props.date,
            format: e.target.value === 'custom'
              ? format : e.target.value })}>
          {DATE_FORMAT_PRESETS.map((f) => (
            <option key={f} value={f}>{f}</option>))}
          <option value="custom">Tuỳ chỉnh…</option>
        </SelectField>
        {preset === 'custom' ? (
          <TextField aria-label="Định dạng ngày tuỳ chỉnh"
            placeholder="dd/MM/yyyy" value={format}
            onChange={(e) => props.onDate({ ...props.date,
              format: e.target.value || undefined })} />
        ) : null}
        <CheckboxField className="builder-check"
          label="Kèm giờ (showTime)"
          checked={Boolean(props.date?.showTime)}
          onChange={(e) => props.onDate({ ...props.date,
            showTime: e.target.checked || undefined })} />
      </>
    );
  }
  const numeric = props.numeric ?? {};
  return (
    <>
      <SelectField aria-label="Loại số (numeric kind)"
        data-column-numeric-kind={props.idPrefix}
        value={numeric.kind ?? 'float'}
        onChange={(e) => props.onNumeric({ ...numeric,
          kind: e.target.value as NumericColumnConfig['kind'] })}>
        <option value="integer">Số nguyên (integer)</option>
        <option value="float">Số thập phân (float)</option>
        <option value="currency">Tiền tệ (currency)</option>
        <option value="percent">Phần trăm (percent)</option>
      </SelectField>
      <TextField aria-label="Số thập phân (decimals)" type="number"
        placeholder="Decimals 0–6" value={numeric.decimals ?? ''}
        onChange={(e) => props.onNumeric({ ...numeric,
          decimals: e.target.value === '' ? undefined
            : Math.min(6, Math.max(0, Number(e.target.value))) })} />
      <SelectField aria-label="Làm tròn (rounding)"
        value={numeric.rounding ?? 'half-up'}
        onChange={(e) => props.onNumeric({ ...numeric,
          rounding: e.target.value as NumericColumnConfig['rounding'] })}>
        <option value="half-up">Half-up (0,5 lên)</option>
        <option value="half-even">Half-even (ngân hàng)</option>
        <option value="floor">Floor (xuống)</option>
        <option value="ceil">Ceil (lên)</option>
        <option value="truncate">Truncate (cắt)</option>
      </SelectField>
      {numeric.kind === 'currency' ? (
        <TextField aria-label="Mã tiền (currencyCode)"
          placeholder="VND" value={numeric.currencyCode ?? ''}
          onChange={(e) => props.onNumeric({ ...numeric,
            currencyCode: e.target.value.toUpperCase() || undefined })} />
      ) : null}
    </>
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
      <datalist id="builder-column-fields">
        {['id', 'code', 'name', 'status', 'amount', 'branch',
          'createdAt', 'assignee', 'dueDate'].map((field) => (
          <option key={field} value={field} />))}
      </datalist>
      {columns.map((column, index) => (
        <div key={index} className="builder-option" style={{ marginTop: 6 }}
          data-column-row={index}>
          <SelectField aria-label={tr('formBuilder.columnFormatPreset')}
            value={columnFormatPreset(column)}
            onChange={(event) => setColumns(columns.map((c, i) =>
              i === index ? applyColumnFormatPreset(c,
                event.target.value as ColumnFormatPreset) : c))}>
            {COLUMN_FORMAT_PRESETS.map((preset) => (
              <option key={preset.id} value={preset.id}>{preset.label}</option>
            ))}
          </SelectField>
          <TextField aria-label={tr('formBuilder.columnNameField')} placeholder="field"
            list="builder-column-fields"
            value={column.name}
            onChange={(event) => setColumns(columns.map((c, i) => i === index
              ? { ...c, name: event.target.value } : c))}  />
          <span className="builder-prop-fx-row" data-column-computed-fx="true">
            <TextField aria-label={tr('formBuilder.columnComputed')}
              placeholder="fx [@qty] * [@price]"
              value={typeof column.computed === 'string'
                ? column.computed : column.computed?.source ?? ''}
              onChange={(event) => setColumns(columns.map((c, i) => i === index
                ? { ...c, computed: event.target.value || undefined }
                : c))}  />
            <PropResetBtn modified={Boolean(column.computed)}
              onReset={() => setColumns(columns.map((c, i) => i === index
                ? { ...c, computed: undefined } : c))} />
          </span>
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
            <option value="percent">percent</option>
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
          <SelectField aria-label={tr('formBuilder.columnHeaderIcon')}
            value={column.headerIcon ?? ''}
            onChange={(event) => setColumns(columns.map((c, i) => i === index
              ? { ...c, headerIcon: event.target.value || undefined }
              : c))}>
            <option value="">—</option>
            {['calendar', 'user', 'team', 'grid', 'database',
              'filter', 'search', 'star', 'pin', 'info', 'check',
              'warning'].map((icon) => (
              <option key={icon} value={icon}>{icon}</option>
            ))}
          </SelectField>
          {(column.cellType === 'badge' || column.cellType === 'custom') && (
            <TextField aria-label={tr('formBuilder.columnBadgeStyles')}
              placeholder="PAID=#e6f4ea/#137333/check,PENDING=#fef3c7/#92400e/sync"
              value={Object.entries(column.badgeStyles ?? {})
                .map(([k, v]) => `${k}=${v.background ?? ''}/${v.color ?? ''}/${v.icon ?? ''}`)
                .join(',')}
              onChange={(event) => setColumns(columns.map((c, i) => i === index
                ? { ...c, badgeStyles: Object.fromEntries(
                    event.target.value.split(',')
                      .map((pair) => pair.split('='))
                      .filter((pair) => pair.length === 2
                        && pair[0].trim())
                      .map(([k, v]) => {
                        const [background, color, icon] = v.split('/');
                        return [k.trim(), {
                          ...(background?.trim()
                            ? { background: background.trim() } : {}),
                          ...(color?.trim()
                            ? { color: color.trim() } : {}),
                          ...(icon?.trim()
                            ? { icon: icon.trim() } : {}),
                        }];
                      })) }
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
          {column.cellType === 'localDate' ? (
            <ColumnFormatFields kind="date" idPrefix={column.name}
              date={column.date ?? (column.format
                ? { format: column.format } : undefined)}
              onDate={(date) => setColumns(columns.map((c, i) => i === index
                ? { ...c, date, format: undefined } : c))}
              onNumeric={() => undefined} />
          ) : null}
          {(column.cellType === 'number' || column.cellType === 'currency'
            || column.cellType === 'percent') ? (
            <ColumnFormatFields kind="numeric" idPrefix={column.name}
              numeric={column.numeric ?? {
                kind: column.cellType === 'currency' ? 'currency'
                  : column.cellType === 'percent' ? 'percent' : 'float',
              }}
              onDate={() => undefined}
              onNumeric={(numeric) => setColumns(columns.map(
                (c, i) => i === index
                  ? { ...c, numeric, format: undefined } : c))} />
          ) : null}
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
            onChange={(event) => setColumns(columns.map((c, i) => i === index
              ? { ...c, width: event.target.value ? Number(event.target.value) : undefined }
              : c))}  />
          <CheckboxField className="builder-check" label={tr('formBuilder.hide')} checked={Boolean(column.hidden)} onChange={(event) => setColumns(columns.map((c, i) => i === index
                ? { ...c, hidden: event.target.checked || undefined } : c))} />
          <CheckboxField className="builder-check" label={tr('common.filter')} checked={Boolean(column.filterable)} onChange={(event) => setColumns(columns.map((c, i) => i === index
                ? { ...c, filterable: event.target.checked || undefined } : c))} />
          <CheckboxField className="builder-check" label={tr('common.sort')} checked={Boolean(column.sortable)} onChange={(event) => setColumns(columns.map((c, i) => i === index
                ? { ...c, sortable: event.target.checked || undefined } : c))} />
          <DsIconBtn label={tr('common.up')} onClick={() => {
            if (index === 0) return;
            const next = [...columns];
            [next[index - 1], next[index]] = [next[index], next[index - 1]];
            setColumns(next);
          }} icon={<ArrowUpOutlined />} dataIcon="chevronUp" />
          <DsIconBtn label={tr('common.down')} onClick={() => {
            if (index >= columns.length - 1) return;
            const next = [...columns];
            [next[index + 1], next[index]] = [next[index], next[index + 1]];
            setColumns(next);
          }} icon={<ArrowDownOutlined />} dataIcon="chevronDown" />
          <Btn variant="ghost" aria-label={tr('formBuilder.columnReset')}
            onClick={() => setColumns(columns.map(
              (c, i) => i === index ? resetColumn(c) : c))}>Reset</Btn>
          <DsIconBtn label={tr('formBuilder.deleteColumn')} danger
            onClick={() => setColumns(columns.filter((_, i) => i !== index))} icon={<DeleteOutlined />} dataIcon="trash" />
        </div>
      ))}
      <DsIconBtn label={tr('formBuilder.addColumn')} onClick={() => setColumns([...columns, {
          name: `column${columns.length + 1}`,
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
                <option value="record">{tr('formBuilder.recordType')}</option>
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

function DatasourceEditor({ identity, component, variables, onPatch }: {
  identity: Identity;
  component: FormComponent;
  variables?: string[];
  onPatch: (patch: Partial<FormComponent>) => void;
}) {
  const datasource = normalizeDatasource(component.datasource);
  const kind = datasource?.type ?? '';
  const setDatasource = (next: Datasource | undefined) => onPatch({ datasource: next });
  const [dragChoice, setDragChoice] = useState<number | null>(null);
  const [overChoice, setOverChoice] = useState<number | null>(null);
  // R59: lỗi thiếu cấu hình ngay dưới hàng nguồn, đúng trường còn
  // trống, thay vì chỉ chặn lúc deploy.
  const dsBlank = (v: string | undefined) => !v || v.trim() === '';
  const dsError = datasource?.type === 'dataObject'
      && dsBlank(datasource.definitionKey)
      && dsBlank(component.definitionKey)
    ? 'Chưa chọn đối tượng dữ liệu — nhập mã định nghĩa để triển khai được.'
    : datasource?.type === 'serviceRegistry'
        && (dsBlank(datasource.serviceKey)
          || dsBlank(datasource.operationKey))
      ? 'Chưa chọn đủ dịch vụ/thao tác — nhập cả hai mã để triển khai được.'
      : datasource?.type === 'masterData'
          && dsBlank(datasource.collectionKey)
        ? 'Chưa chọn bộ dữ liệu gốc — nhập mã bộ dữ liệu để triển khai được.'
        : datasource?.type === 'dictionary'
            && (dsBlank(datasource.dictionaryKey)
              || dsBlank(datasource.typeName))
          ? 'Chưa chọn đủ từ điển/loại mục để triển khai được.'
          : datasource?.type === 'registry' && dsBlank(datasource.sourceId)
            ? 'Chưa chọn nguồn đăng ký để triển khai được.'
            : null;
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
      {dsError && (
        <div className="builder-prop-error" role="alert"
          data-ds-config-error>{dsError}</div>
      )}
      {datasource?.type === 'static' && (
        <div style={{ marginTop: 8 }}>
          {datasource.options.map((option, index) => (
            <div key={index} data-choice-row={index}
              className={`builder-option builder-choice-row${overChoice === index
                && dragChoice !== null && dragChoice !== index
                ? ' drag-over' : ''}`}
              onDragOver={(event) => {
                if (!event.dataTransfer.types.includes('text/plain')) return;
                event.preventDefault();
                event.dataTransfer.dropEffect = 'move';
                setOverChoice(index);
              }}
              onDrop={(event) => {
                event.preventDefault();
                const from = Number(
                  event.dataTransfer.getData('text/plain'));
                if (!Number.isInteger(from) || from === index
                  || from < 0 || from >= datasource.options.length) return;
                const next = [...datasource.options];
                const [moved] = next.splice(from, 1);
                next.splice(index, 0, moved);
                setDatasource({ type: 'static', options: next });
                setDragChoice(null);
                setOverChoice(null);
              }}>
              <span className="builder-choice-drag"
                role="button" tabIndex={0}
                aria-label={tr('formBuilder.choiceDrag')}
                title={tr('formBuilder.choiceDrag')}
                data-choice-drag={index}
                onDragStart={(event) => {
                  setDragChoice(index);
                  event.dataTransfer.effectAllowed = 'move';
                  event.dataTransfer.setData('text/plain', String(index));
                }}
                onDragEnd={() => {
                  setDragChoice(null);
                  setOverChoice(null);
                }}
                onPointerDown={(event) => {
                  // Pointer drag (HTML5 drag không ổn định mọi
                  // trình duyệt): thả trên hàng đích thì đổi chỗ.
                  const startY = event.clientY;
                  setDragChoice(index);
                  const move = (ev: PointerEvent) => {
                    const row = document.elementFromPoint(
                      ev.clientX, ev.clientY)
                      ?.closest('[data-choice-row]');
                    setOverChoice(row
                      ? Number(row.getAttribute('data-choice-row'))
                      : null);
                  };
                  const up = (ev: PointerEvent) => {
                    window.removeEventListener('pointermove', move);
                    window.removeEventListener('pointerup', up);
                    setDragChoice(null);
                    setOverChoice(null);
                    if (Math.abs(ev.clientY - startY) < 4) return;
                    const row = document.elementFromPoint(
                      ev.clientX, ev.clientY)
                      ?.closest('[data-choice-row]');
                    const target = row
                      ? Number(row.getAttribute('data-choice-row'))
                      : null;
                    if (target === null || target === index
                      || target < 0
                      || target >= datasource.options.length) return;
                    const next = [...datasource.options];
                    const [moved] = next.splice(index, 1);
                    next.splice(target, 0, moved);
                    setDatasource({ type: 'static', options: next });
                  };
                  window.addEventListener('pointermove', move);
                  window.addEventListener('pointerup', up);
                }}
                onKeyDown={(event) => {
                  const dir = event.key === 'ArrowUp' ? -1
                    : event.key === 'ArrowDown' ? 1 : 0;
                  const target = index + dir;
                  if (!dir || target < 0
                    || target >= datasource.options.length) return;
                  event.preventDefault();
                  const next = [...datasource.options];
                  [next[index], next[target]]
                    = [next[target], next[index]];
                  setDatasource({ type: 'static', options: next });
                }}>⠿</span>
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
          {(datasource.options.some((option) => !option.value.trim())
            || new Set(datasource.options.map((option) => option.value))
              .size !== datasource.options.length) && (
            <div className="builder-prop-error" role="alert">
              {tr('formBuilder.errChoiceValue')}
            </div>
          )}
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
          <DatasourceFieldMapping datasource={datasource} variables={variables ?? []} setDatasource={setDatasource} />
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
          <DatasourceFieldMapping datasource={datasource} variables={variables ?? []} setDatasource={setDatasource} />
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
          <DatasourceFieldMapping datasource={datasource} variables={variables ?? []} setDatasource={setDatasource} />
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
          <DatasourceFieldMapping datasource={datasource} variables={variables ?? []} setDatasource={setDatasource} />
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
            variables={variables ?? []} setDatasource={setDatasource} />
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
          <DatasourceFieldMapping datasource={datasource} variables={variables ?? []} setDatasource={setDatasource} />
          <Hint text={tr('formBuilder.fixedParametersIfAnyAreEditedVia')} />
        </div>
      )}
      {/* R47 tra cứu/autocomplete kiểu SurveyJS choicesByUrl +
          Appsmith server-side filtering: tìm phía server, ký tự
          tối thiểu, phụ thuộc trường cha (tỉnh -> huyện). */}
      {component.type === 'select' && (
        <div style={{ marginTop: 8 }}>
          <CheckboxField className="builder-check builder-check-mb8"
            label={tr('formBuilder.lookupServerSearch')}
            checked={Boolean(component.lookup?.serverSearch)}
            onChange={(event) => onPatch({
              lookup: { ...component.lookup,
                serverSearch: event.target.checked || undefined },
            })} />
          {component.lookup?.serverSearch && (<>
          <div className="grid-2">
            <div className="field">
              <label htmlFor="prop-lookup-min-chars">
                {tr('formBuilder.lookupMinChars')}</label>
              <TextField id="prop-lookup-min-chars" type="number"
                min={0} max={10}
                value={component.lookup?.minChars ?? ''}
                onChange={(event) => onPatch({
                  lookup: { ...component.lookup,
                    minChars: event.target.value
                      ? Number(event.target.value) : undefined },
                })} />
            </div>
            <div className="field">
              <label htmlFor="prop-lookup-depends">
                {tr('formBuilder.lookupDependsOn')}</label>
              <SelectField id="prop-lookup-depends"
                value={component.lookup?.dependsOn ?? ''}
                onChange={(event) => onPatch({
                  lookup: { ...component.lookup,
                    dependsOn: event.target.value || undefined },
                })}>
                <option value="">{tr('common.no')}</option>
                {(variables ?? [])
                  .filter((variable) => variable !== component.variable)
                  .map((variable) => (
                    <option key={variable} value={variable}>
                      {variable}
                    </option>
                  ))}
              </SelectField>
            </div>
          </div>
          <Hint text={tr('formBuilder.lookupDependsHint')} />
          </>)}
        </div>
      )}
    </div>
  );
}

function DatasourceFieldMapping({ datasource, variables, setDatasource }: {
  datasource: Extract<Datasource,
    { type: 'masterData' | 'serviceRegistry' | 'dataObject'
      | 'dictionary' | 'record' | 'registry' }>;
  variables: string[];
  setDatasource: (next: Datasource) => void;
}) {
  // R56 binding/query picker kiểu Appsmith/Retool: chọn trường từ
  // gợi ý (trường thường + biến form) thay gõ tay; datalist vẫn cho
  // nhập trường tự do. Fill mapping sửa theo hàng biến đích/trường nguồn.
  const fieldListId = 'builder-binding-fields';
  const fillEntries = Object.entries(datasource.fill ?? {});
  const setFill = (entries: [string, string][]) => {
    const fill: Record<string, string> = {};
    for (const [target, source] of entries) {
      if (target.trim() && source.trim()) fill[target.trim()] = source.trim();
    }
    setDatasource({ ...datasource,
      fill: Object.keys(fill).length ? fill : undefined });
  };
  const searchFields = datasource.searchFields ?? [];
  return (
    <div data-binding-picker="true">
      <datalist id={fieldListId}>
        {bindingFieldOptions(undefined, variables).map((field) => (
          <option key={field} value={field} />
        ))}
      </datalist>
      <div className="grid-2">
        <div className="field">
          <label>{tr('formBuilder.labelField')}</label>
          <TextField aria-label={tr('formBuilder.labelField')}
            list={fieldListId} value={datasource.labelField ?? ''}
            placeholder="name"
            onChange={(event) => setDatasource({
              ...datasource, labelField: event.target.value || undefined,
            })} />
        </div>
        <div className="field">
          <label>{tr('formBuilder.valueField')}</label>
          <TextField aria-label={tr('formBuilder.valueField')}
            list={fieldListId} value={datasource.valueField ?? ''}
            placeholder="code"
            onChange={(event) => setDatasource({
              ...datasource, valueField: event.target.value || undefined,
            })} />
        </div>
      </div>
      <div className="field">
        <label>{tr('formBuilder.searchFields')}</label>
        <div className="row" role="group" aria-label={tr('formBuilder.searchFields')}>
          {['code', 'name', 'label', 'title'].map((field) => (
            <Chip key={field} active={searchFields.includes(field)}
              onClick={() => setDatasource({ ...datasource,
                searchFields: searchFields.includes(field)
                  ? searchFields.filter((f) => f !== field)
                  : [...searchFields, field] })}>
              {field}
            </Chip>
          ))}
        </div>
        <TextField aria-label={tr('formBuilder.searchFields')}
          list={fieldListId} value={searchFields.join(', ')}
          placeholder="code, name"
          onChange={(event) => {
            const fields = event.target.value.split(',')
              .map((f) => f.trim()).filter(Boolean);
            setDatasource({ ...datasource,
              searchFields: fields.length ? fields : undefined });
          }} />
      </div>
      <div className="field">
        <label>{tr('formBuilder.matchMode')}
          <Hint text={tr('formBuilder.matchModeHint')} />
        </label>
        <select aria-label={tr('formBuilder.matchMode')}
          value={datasource.matchMode ?? 'contains'}
          onChange={(event) => setDatasource({ ...datasource,
            matchMode: event.target.value === 'contains'
              ? undefined
              : event.target.value as typeof datasource.matchMode })}>
          <option value="contains">contains — LIKE %x%</option>
          <option value="prefix">prefix — LIKE x%</option>
          <option value="startsWith">startsWith — LIKE x%</option>
          <option value="endsWith">endsWith — LIKE %x</option>
          <option value="exact">exact — =</option>
        </select>
      </div>
      <div className="field">
        <CheckboxField className="builder-check"
          label={tr('formBuilder.showBadge')}
          checked={Boolean(datasource.showBadge)}
          onChange={(event) => setDatasource({ ...datasource,
            showBadge: event.target.checked || undefined })} />
        <TextField aria-label={tr('formBuilder.columnBadgeStyles')}
          placeholder="PAID=#e6f4ea/#137333/check,PENDING=#fef3c7/#92400e/sync"
          value={Object.entries(datasource.badgeStyles ?? {})
            .map(([k, v]) => `${k}=${v.background ?? ''}/${v.color ?? ''}/${v.icon ?? ''}`)
            .join(',')}
          onChange={(event) => setDatasource({ ...datasource,
            badgeStyles: Object.fromEntries(
              event.target.value.split(',')
                .map((pair) => pair.split('='))
                .filter((pair) => pair.length === 2 && pair[0].trim())
                .map(([k, v]) => {
                  const [background, color, icon] = v.split('/');
                  return [k.trim(), {
                    ...(background?.trim()
                      ? { background: background.trim() } : {}),
                    ...(color?.trim() ? { color: color.trim() } : {}),
                    ...(icon?.trim() ? { icon: icon.trim() } : {}),
                  }];
                })) })} />
      </div>
      <div className="grid-2">
        <div className="field">
          <label>{tr('formBuilder.popupPlacement')}
            <Hint text={tr('formBuilder.popupPlacementHint')} />
          </label>
          <select aria-label={tr('formBuilder.popupPlacement')}
            value={datasource.popupPlacement ?? 'auto'}
            onChange={(event) => setDatasource({ ...datasource,
              popupPlacement: event.target.value === 'auto'
                ? undefined
                : event.target.value as typeof datasource.popupPlacement })}>
            <option value="auto">auto — tự lật khi tràn mép</option>
            <option value="bottomLeft">bottomLeft — dưới, neo trái</option>
            <option value="bottomRight">bottomRight — dưới, neo phải</option>
            <option value="topLeft">topLeft — trên, neo trái</option>
            <option value="topRight">topRight — trên, neo phải</option>
          </select>
        </div>
        <div className="field">
          <label>{tr('formBuilder.popupWidth')}</label>
          <TextField aria-label={tr('formBuilder.popupWidth')}
            type="number" min={280} max={1200}
            value={datasource.popupWidth ?? ''}
            placeholder="590"
            onChange={(event) => setDatasource({ ...datasource,
              popupWidth: event.target.value
                ? Number(event.target.value) : undefined })} />
        </div>
      </div>
      <div className="field">
        <label>{tr('formBuilder.fillMapping')}
          <Hint text="Khi chọn một mục, tự điền biến đích từ trường nguồn." />
        </label>
        {fillEntries.map(([target, source], index) => (
          <div key={index} className="builder-option">
            <TextField aria-label={tr('formBuilder.targetVariable')} list={fieldListId}
              value={target} placeholder="biến đích"
              onChange={(event) => setFill(fillEntries.map((entry, i) =>
                i === index ? [event.target.value, entry[1]] : entry))} />
            <span aria-hidden>←</span>
            <TextField aria-label={tr('formBuilder.sourceField')} list={fieldListId}
              value={source} placeholder="trường nguồn"
              onChange={(event) => setFill(fillEntries.map((entry, i) =>
                i === index ? [entry[0], event.target.value] : entry))} />
            <DsIconBtn label="Xoá ánh xạ" danger
              onClick={() => setFill(
                fillEntries.filter((_, i) => i !== index))}
              icon={<DeleteOutlined />} dataIcon="trash" />
          </div>
        ))}
        <DsIconBtn label="Thêm ánh xạ"
          onClick={() => setFill([...fillEntries, ['', '']])}
          icon={<PlusOutlined />} dataIcon="plus" />
      </div>
      <div className="field" data-autocomplete-display-columns="true">
        <label>Cột hiển thị dropdown autocomplete
          <Hint text="Grid nhiều cột khi gõ; áp cho cột bất kỳ (mã, tên...)." />
        </label>
        {(datasource.displayColumns ?? []).map((col, index) => (
          <div key={index} className="builder-option">
            <TextField aria-label="Trường hiển thị" list={fieldListId}
              value={col.field} placeholder="productName"
              onChange={(event) => setDatasource({ ...datasource,
                displayColumns: (datasource.displayColumns ?? []).map(
                  (c, i) => i === index
                    ? { ...c, field: event.target.value } : c) })} />
            <TextField aria-label="Nhãn cột hiển thị"
              value={typeof col.label === 'string'
                ? col.label : col.label.vi ?? ''}
              placeholder="Tên sản phẩm"
              onChange={(event) => setDatasource({ ...datasource,
                displayColumns: (datasource.displayColumns ?? []).map(
                  (c, i) => i === index ? { ...c, label: {
                    vi: event.target.value, en: event.target.value } } : c) })} />
            <TextField aria-label="Rộng cột hiển thị" type="number" min={40}
              value={col.width ?? 140}
              onChange={(event) => setDatasource({ ...datasource,
                displayColumns: (datasource.displayColumns ?? []).map(
                  (c, i) => i === index ? { ...c,
                    width: event.target.value
                      ? Number(event.target.value) : undefined } : c) })} />
            <SelectField aria-label="Căn cột hiển thị"
              value={col.align ?? 'left'}
              onChange={(event) => setDatasource({ ...datasource,
                displayColumns: (datasource.displayColumns ?? []).map(
                  (c, i) => i === index ? { ...c,
                    align: event.target.value as typeof c.align } : c) })}>
              <option value="left">Trái</option>
              <option value="center">Giữa</option>
              <option value="right">Phải</option>
            </SelectField>
            <DsIconBtn label="Xoá cột hiển thị" danger
              onClick={() => setDatasource({ ...datasource,
                displayColumns: (datasource.displayColumns ?? [])
                  .filter((_, i) => i !== index) })}
              icon={<DeleteOutlined />} dataIcon="trash" />
          </div>
        ))}
        <DsIconBtn label="Thêm cột hiển thị"
          onClick={() => setDatasource({ ...datasource,
            displayColumns: [...(datasource.displayColumns ?? []),
              { field: '', label: { vi: '', en: '' }, width: 140 }] })}
          icon={<PlusOutlined />} dataIcon="plus" />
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
function ValidationEditor({ component, variables, onPatch }: {
  component: FormComponent;
  variables: string[];
  onPatch: (patch: Partial<FormComponent>) => void;
}) {
  const rules = component.validations ?? [];
  const setRules = (next: ComponentValidation[]) => onPatch({
    validations: next.length ? next : undefined,
  });
  const patchRule = (index: number, patch: Partial<ComponentValidation>) =>
    setRules(rules.map((rule, i) => (i === index ? { ...rule, ...patch } : rule)));
  const [patternTests, setPatternTests] = useState<Record<number, string>>({});
  const [dragRule, setDragRule] = useState<number | null>(null);
  if (isDisplayComponent(component.type)) {
    return <p className="muted" style={{ fontSize: 12 }}>{tr('formBuilder.noValidation')}</p>;
  }
  return (
    <div>
      {rules.map((rule, index) => (
        <div key={index} style={{ marginBottom: 10 }} data-validation-rule={index}
          onDragOver={(event) => {
            if (dragRule === null || dragRule === index) return;
            event.preventDefault();
          }}
          onDrop={(event) => {
            event.preventDefault();
            if (dragRule === null) return;
            setRules(moveLogicRow(rules, dragRule, index));
            setDragRule(null);
          }}>
          <div className="builder-option">
            <span className="builder-choice-drag" draggable
              role="button" tabIndex={0} aria-label={tr('formBuilder.dragRule')}
              title="Kéo sắp xếp rule" data-rule-drag={index}
              onDragStart={(event) => {
                setDragRule(index);
                event.dataTransfer.effectAllowed = 'move';
                event.dataTransfer.setData('text/plain', String(index));
              }}
              onDragEnd={() => setDragRule(null)}
              onKeyDown={(event) => {
                if (event.key !== 'ArrowUp' && event.key !== 'ArrowDown') return;
                event.preventDefault();
                setRules(moveLogicRow(rules, index,
                  index + (event.key === 'ArrowUp' ? -1 : 1)));
              }}>⠿</span>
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
              <SelectField aria-label={tr('formBuilder.validatorPreset')} value=""
                onChange={(event) => {
                  const preset = VALIDATOR_PRESETS.find(
                    (entry) => entry.id === event.target.value);
                  if (preset) patchRule(index, {
                    condition: preset.condition, message: preset.message });
                }}>
                <option value="">Mẫu nhanh…</option>
                {VALIDATOR_PRESETS.map((preset) => (
                  <option key={preset.id} value={preset.id}>
                    {preset.label}
                  </option>
                ))}
              </SelectField>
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
          <div className="grid-2" style={{ marginTop: 4 }}>
            <TextField aria-label="Thông điệp lỗi (VI)"
              placeholder="Thông điệp lỗi (VI)"
              value={localizedMessage(rule.message, 'vi')}
              onChange={(event) => patchRule(index, {
                message: withLocalizedMessage(
                  rule.message, 'vi', event.target.value),
              })} />
            <TextField aria-label="Error message (EN)"
              placeholder="Error message (EN)"
              value={localizedMessage(rule.message, 'en')}
              onChange={(event) => patchRule(index, {
                message: withLocalizedMessage(
                  rule.message, 'en', event.target.value),
              })} />
          </div>
          <div className="row" style={{ marginTop: 2 }}>
            <button type="button" className="builder-link-btn"
              aria-label={tr('formBuilder.resetRule')}
              onClick={() => patchRule(index, {
                pattern: undefined, value: undefined,
                condition: undefined, message: undefined })}>
              Đặt lại rule
            </button>
          </div>
        </div>
      ))}
      <DsIconBtn label={tr('common.addRule')} onClick={() => setRules([...rules,
        { type: 'pattern', pattern: '' }])} icon={<PlusOutlined />} dataIcon="plus" />
      {(() => {
        const minRule = rules.find((rule) => rule.type === 'min');
        const maxRule = rules.find((rule) => rule.type === 'max');
        const minLen = rules.find((rule) => rule.type === 'minLength');
        const maxLen = rules.find((rule) => rule.type === 'maxLength');
        const bad = (minRule?.value !== undefined
            && maxRule?.value !== undefined
            && minRule.value > maxRule.value)
          || (minLen?.value !== undefined && maxLen?.value !== undefined
            && minLen.value > maxLen.value);
        return bad ? (
          <div className="builder-prop-error" role="alert">
            {tr('formBuilder.errMinMax')}
          </div>
        ) : null;
      })()}
      {rules.some((rule) => rule.type === 'min') && (
        <FxExprRow id="prop-fx-min" label="min (fx)"
          hint={tr('formBuilder.propFxNumberHint')}
          value={component.propertyExpressions?.min ?? ''}
          variables={variables} kind="number"
          onChange={(value) => onPatch({
            propertyExpressions: {
              ...component.propertyExpressions, min: value } })} />
      )}
      {rules.some((rule) => rule.type === 'max') && (
        <FxExprRow id="prop-fx-max" label="max (fx)"
          hint={tr('formBuilder.propFxNumberHint')}
          value={component.propertyExpressions?.max ?? ''}
          variables={variables} kind="number"
          onChange={(value) => onPatch({
            propertyExpressions: {
              ...component.propertyExpressions, max: value } })} />
      )}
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
  script: 'Biểu thức / script', assign: 'Gán giá trị',
  service: 'Gọi service', event: 'Phát sự kiện',
  createInstance: 'Tạo hồ sơ / quy trình',
  navigation: 'Điều hướng', reload: 'Tải lại dữ liệu',
  openForm: 'Mở biểu mẫu (modal/drawer)',
  exportReport: 'Xuất báo cáo (PDF/XLSX)',
  submit: 'Lưu / gửi biểu mẫu (outcome)',
};

/** Danh sách action dùng chung cho actions[] (nút) và onChange (input). */
function ActionListEditor({ label, actions, componentIds, onChange,
  depth = 0 }: {
  label: string;
  actions: FormAction[];
  componentIds: string[];
  onChange: (next: FormAction[]) => void;
  depth?: number;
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
        <div key={index} className="builder-action-step" data-action-step={index + 1}>
          <div className="builder-option">
            <span className="builder-action-step-no" aria-hidden="true">{index + 1}</span>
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
            {action.kind === 'openForm' && (<>
              {textField(index, 'formKey', 'formKey')}
              <SelectField aria-label={`${label} presentation`}
                value={action.presentation ?? 'modal'}
                onChange={(event) => patchAction(index, {
                  presentation: event.target.value as 'modal' | 'drawer',
                })}>
                <option value="modal">Modal</option>
                <option value="drawer">Drawer</option>
              </SelectField>
              <TextField aria-label={`${label} context`}
                placeholder="recordId={{recordId}}, branch={{branch}}"
                defaultValue={formatContextParams(action.parameters)}
                key={formatContextParams(action.parameters)}
                onBlur={(event) => patchAction(index, {
                  parameters: parseContextParams(event.target.value),
                })} />
            </>)}
            {action.kind === 'exportReport' && (<>
              {textField(index, 'reportKey', 'reportKey')}
              <SelectField aria-label={`${label} exportFormat`}
                value={action.exportFormat ?? 'PDF'}
                onChange={(event) => patchAction(index, {
                  exportFormat: event.target.value as
                    FormAction['exportFormat'],
                })}>
                {['PDF', 'XLSX', 'DOCX', 'HTML', 'CSV'].map((f) => (
                  <option key={f} value={f}>{f}</option>
                ))}
              </SelectField>
              <TextField aria-label={`${label} context`}
                placeholder="branch={{branch}}, status={{status}}"
                defaultValue={formatContextParams(action.parameters)}
                key={formatContextParams(action.parameters)}
                onBlur={(event) => patchAction(index, {
                  parameters: parseContextParams(event.target.value),
                })} />
            </>)}
          </div>
          {depth < 2 && (
            <div className="builder-action-branches" data-action-branches="true">
              <ActionListEditor depth={depth + 1}
                label={tr('formBuilder.onSuccess')}
                actions={action.onSuccess ?? []}
                componentIds={componentIds}
                onChange={(next) => patchAction(index, {
                  onSuccess: next.length ? next : undefined })} />
              <ActionListEditor depth={depth + 1}
                label={tr('formBuilder.onFailure')}
                actions={action.onFailure ?? []}
                componentIds={componentIds}
                onChange={(next) => patchAction(index, {
                  onFailure: next.length ? next : undefined })} />
            </div>
          )}
          <div className="grid-2" style={{ marginTop: 4 }}>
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
        <ActionListEditor label={tr('formBuilder.eventOnChange')}
          actions={component.onChange ?? []} componentIds={componentIds}
          onChange={(next) => onPatch({
            onChange: next.length ? next : undefined,
          })} />
      )}
      {component.type === 'select' && (
        <ActionListEditor label={tr('formBuilder.eventOnOpen')}
          actions={component.onOpen ?? []} componentIds={componentIds}
          onChange={(next) => onPatch({
            onOpen: next.length ? next : undefined,
          })} />
      )}
      {component.type === 'select'
        && (component.lookup?.serverSearch || component.onSearch?.length) && (
        <ActionListEditor label={tr('formBuilder.eventOnSearch')}
          actions={component.onSearch ?? []} componentIds={componentIds}
          onChange={(next) => onPatch({
            onSearch: next.length ? next : undefined,
          })} />
      )}
      {isInput && (
        <ActionListEditor label={tr('formBuilder.eventOnBlur')}
          actions={component.onBlur ?? []} componentIds={componentIds}
          onChange={(next) => onPatch({
            onBlur: next.length ? next : undefined,
          })} />
      )}
      {isInput && (
        <ActionListEditor label={tr('formBuilder.eventOnFocus')}
          actions={component.onFocus ?? []} componentIds={componentIds}
          onChange={(next) => onPatch({
            onFocus: next.length ? next : undefined,
          })} />
      )}
      {!isButton && (isInput || supportsRecordBinding(component.type)) && (
        <ActionListEditor label={tr('formBuilder.eventOnClick')}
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

function ChartEditor({ component, variables = [], onPatch }: {
  component: FormComponent;
  variables?: string[];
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
        <option value="pie">Tròn</option>
      </SelectField>
      {/* R57 chart series/axis/legend/format kiểu Retool/Appsmith */}
      <div data-chart-editor="true">
      <div className="grid-2">
        <FxTextRow id="prop-chart-series" label="Tên chuỗi"
          hint="Bật fx để chèn {{biến}} vào tên chuỗi"
          value={component.chartConfig?.seriesName ?? ''}
          variables={variables}
          modified={Boolean(component.chartConfig?.seriesName)}
          onChange={(value) => onPatch({ chartConfig: {
            ...component.chartConfig,
            seriesName: value || undefined } })}
          onReset={() => onPatch({ chartConfig: {
            ...component.chartConfig, seriesName: undefined } })} />
        <div className="field">
          <label htmlFor="prop-chart-format">Định dạng giá trị</label>
          <SelectField id="prop-chart-format"
            value={component.chartConfig?.valueFormat ?? 'number'}
            onChange={(e) => onPatch({ chartConfig: {
              ...component.chartConfig, valueFormat: e.target.value as
                NonNullable<FormComponent['chartConfig']>['valueFormat'] } })}>
            <option value="number">Số</option>
            <option value="currency">Tiền (VND)</option>
            <option value="percent">Phần trăm</option>
            <option value="compact">Gọn (1,5 Tr)</option>
          </SelectField>
          {component.chartConfig?.valueFormat
            && component.chartConfig.valueFormat !== 'number' && (
            <Btn variant="secondary" size="sm" className="builder-mini"
              onClick={() => onPatch({ chartConfig: {
                ...component.chartConfig, valueFormat: undefined } })}>
              Đặt lại định dạng</Btn>)}
        </div>
        <FxTextRow id="prop-chart-xlabel" label="Nhãn trục X"
          value={component.chartConfig?.xLabel ?? ''}
          variables={variables}
          modified={Boolean(component.chartConfig?.xLabel)}
          onChange={(value) => onPatch({ chartConfig: {
            ...component.chartConfig, xLabel: value || undefined } })}
          onReset={() => onPatch({ chartConfig: {
            ...component.chartConfig, xLabel: undefined } })} />
        <FxTextRow id="prop-chart-ylabel" label="Nhãn trục Y"
          value={component.chartConfig?.yLabel ?? ''}
          variables={variables}
          modified={Boolean(component.chartConfig?.yLabel)}
          onChange={(value) => onPatch({ chartConfig: {
            ...component.chartConfig, yLabel: value || undefined } })}
          onReset={() => onPatch({ chartConfig: {
            ...component.chartConfig, yLabel: undefined } })} />
        <div className="field">
          <label htmlFor="prop-chart-legend-pos">Vị trí chú giải</label>
          <SelectField id="prop-chart-legend-pos"
            value={component.chartConfig?.legendPosition ?? 'bottom'}
            onChange={(e) => onPatch({ chartConfig: {
              ...component.chartConfig, legend: true,
              legendPosition: e.target.value as
                NonNullable<FormComponent['chartConfig']>['legendPosition'] } })}>
            <option value="top">Trên</option>
            <option value="bottom">Dưới</option>
            <option value="right">Phải</option>
          </SelectField>
          {component.chartConfig?.legendPosition
            && component.chartConfig.legendPosition !== 'bottom' && (
            <Btn variant="secondary" size="sm" className="builder-mini"
              onClick={() => onPatch({ chartConfig: {
                ...component.chartConfig,
                legendPosition: undefined } })}>
              Đặt lại vị trí</Btn>)}
        </div>
        <div className="field">
          <label htmlFor="prop-chart-color">Màu chuỗi</label>
          <TextField id="prop-chart-color" type="color"
            value={component.chartConfig?.color ?? '#0f766e'}
            onChange={(e) => onPatch({ chartConfig: {
              ...component.chartConfig, color: e.target.value } })} />
          {component.chartConfig?.color && (
            <Btn variant="secondary" size="sm" className="builder-mini"
              onClick={() => onPatch({ chartConfig: {
                ...component.chartConfig, color: undefined } })}>
              Đặt lại màu</Btn>)}
        </div>
      </div>
      <div className="row" style={{ marginBottom: 8 }}>
        <CheckboxField className="builder-check" label="Hiện chú giải"
          checked={Boolean(component.chartConfig?.legend)}
          onChange={(e) => onPatch({ chartConfig: {
            ...component.chartConfig,
            legend: e.target.checked || undefined } })} />
        <CheckboxField className="builder-check" label="Hiện giá trị"
          checked={component.chartConfig?.showValues !== false}
          onChange={(e) => onPatch({ chartConfig: {
            ...component.chartConfig,
            showValues: e.target.checked ? undefined : false } })} />
      </div>
      </div>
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
          <span className="builder-prop-fx-row" data-chart-point-reset="true">
            <TextField aria-label={tr('formBuilder.dataPointValue')} type="number" value={point.value}
              onChange={(event) => setData(data.map((d, i) => i === index
                ? { ...d, value: Number(event.target.value) || 0 } : d))}  />
            <PropResetBtn modified={point.value !== 0}
              onReset={() => setData(data.map((d, i) => i === index
                ? { ...d, value: 0 } : d))} />
          </span>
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
  // R56 logic builder kiểu SurveyJS: nhiều hàng biến/toán tử/giá trị,
  // nối VÀ/HOẶC, kéo tay cầm sắp xếp + phím lên/xuống. Điều kiện phức
  // tạp (not/lồng sâu/chuỗi) giữ nguyên, không phá definition cũ.
  const group = parseLogicGroup(condition);
  const complex = condition !== undefined && condition !== '' && !group;
  const listId = `builder-vars-${title.replace(/[^A-Za-z]/g, '')}`;
  const [dragRow, setDragRow] = useState<number | null>(null);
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
            onClick={() => onChange(buildLogicGroup({ joiner: 'and', rows: [
              { variable: variables[0] ?? '', op: 'eq', value: '' }] }))}
            icon={<SwapOutlined />} dataIcon="domain:swap" />
        </div>
      </div>
    );
  }
  const setGroup = (next: LogicGroup) => onChange(buildLogicGroup(next));
  const patchRow = (index: number, patch: Partial<LogicGroup['rows'][number]>) => {
    if (!group) return;
    setGroup({ ...group, rows: group.rows.map((row, i) =>
      i === index ? { ...row, ...patch } : row) });
  };
  return (
    <div className="field builder-logic" data-logic-editor={title}>
      <span className="builder-check-row builder-condition-head"><CheckboxField className="builder-check" label={title} checked={Boolean(group)} onChange={(event) => onChange(event.target.checked
            ? buildLogicGroup({ joiner: 'and', rows: [
              { variable: variables[0] ?? '', op: 'eq', value: '' }] })
            : undefined)} /> {hint && <Hint text={hint} />}</span>
      {group && (<>
        {group.rows.length > 1 && (
          <div className="row" role="group" aria-label={tr('formBuilder.joinConditions')}
            style={{ margin: '6px 0' }}>
            {(['and', 'or'] as const).map((joiner) => (
              <Chip key={joiner} active={group.joiner === joiner}
                onClick={() => setGroup({ ...group, joiner })}>
                {joiner === 'and' ? 'Tất cả (VÀ)' : 'Một trong (HOẶC)'}
              </Chip>
            ))}
          </div>
        )}
        <datalist id={listId}>
          {variables.map((variable) => <option key={variable} value={variable} />)}
        </datalist>
        {group.rows.map((row, index) => (
          <div key={index} className="builder-option builder-logic-row"
            data-logic-row={index}
            onDragOver={(event) => {
              if (dragRow === null || dragRow === index) return;
              event.preventDefault();
            }}
            onDrop={(event) => {
              event.preventDefault();
              if (dragRow === null) return;
              setGroup({ ...group,
                rows: moveLogicRow(group.rows, dragRow, index) });
              setDragRow(null);
            }}>
            <span className="builder-choice-drag" draggable
              role="button" tabIndex={0}
              aria-label={tr('formBuilder.dragCondition')}
              title="Kéo sắp xếp · ↑↓ đổi thứ tự"
              data-logic-drag={index}
              onDragStart={(event) => {
                setDragRow(index);
                event.dataTransfer.effectAllowed = 'move';
                event.dataTransfer.setData('text/plain', String(index));
              }}
              onDragEnd={() => setDragRow(null)}
              onKeyDown={(event) => {
                if (event.key !== 'ArrowUp' && event.key !== 'ArrowDown') return;
                event.preventDefault();
                setGroup({ ...group, rows: moveLogicRow(group.rows, index,
                  index + (event.key === 'ArrowUp' ? -1 : 1)) });
              }}>⠿</span>
            <TextField aria-label={tr('formBuilder.conditionVariable')}
              list={listId} value={row.variable} placeholder="biến" title={row.variable}
              onChange={(event) => patchRow(index,
                { variable: event.target.value })} />
            <SelectField aria-label={tr('formBuilder.conditionOperator')}
              value={row.op}
              onChange={(event) => patchRow(index,
                { op: event.target.value as LogicOp })}>
              {LOGIC_OPS.map(({ op, label }) => (
                <option key={op} value={op}>{label}</option>
              ))}
            </SelectField>
            {row.op !== 'empty' && row.op !== 'notEmpty' && (
              <TextField aria-label={tr('formBuilder.conditionValue')}
                value={row.value}
                placeholder={row.op === 'in' ? 'a, b, c' : tr('formBuilder.value')}
                title={tr('formBuilder.trueFalseNumberString')}
                onChange={(event) => patchRow(index,
                  { value: event.target.value })} />
            )}
            <DsIconBtn label="Xoá điều kiện" danger
              onClick={() => setGroup({ ...group,
                rows: group.rows.filter((_, i) => i !== index) })}
              icon={<DeleteOutlined />} dataIcon="trash" />
          </div>
        ))}
        <DsIconBtn label="Thêm điều kiện"
          onClick={() => setGroup({ ...group, rows: [...group.rows,
            { variable: variables[0] ?? '', op: 'eq', value: '' }] })}
          icon={<PlusOutlined />} dataIcon="plus" />
      </>)}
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
  selectedIds?: string[];
  dropTarget: DropTarget | null;
  dragType: ComponentType | null;
  onSelect: (id: string, additive?: boolean) => void;
  onDuplicate: (id: string) => void;
  onRemove: (id: string) => void;
  onDragStartItem: (event: DragEvent, component: FormComponent) => void;
  onPointerDragItem?: (event: React.PointerEvent,
    component: FormComponent) => void;
  onDragEnd: () => void;
  onDragOverTarget: (target: DropTarget | null) => void;
  onDropTarget: (target: DropTarget) => void;
  showGrid?: boolean;
  gridHighlight?: GridHighlight | null;
  onGridHighlight?: (highlight: GridHighlight | null) => void;
  onResize: (id: string, span: number) => void;
  onResizeLeft?: (id: string, span: number, offset: number) => void;
  onMoveSibling: (id: string, direction: -1 | 1) => void;
  onAddAfter?: (id: string) => void;
  onSaveCustom?: () => void;
  onOpenProperties?: () => void;
  onRename: (id: string, label: string) => void;
}

function BuilderList(props: BuilderListProps) {
  const {
    components, parentId, parentType, tabIndex, listKey, depth,
    dropTarget, dragType,
  } = props;
  const blocked = dragType !== null && !canInsertInto(parentType ?? null, dragType);
  const endTarget: DropTarget = {
    parentId, tabIndex, listKey, index: components.length,
  };
  return (
    <div
      data-drop-list="true"
      data-drop-parent={parentId ?? ''}
      data-drop-parent-type={props.parentType ?? ''}
      data-drop-tab={tabIndex ?? ''}
      data-drop-listkey={listKey ?? ''}
      data-drop-depth={depth}
      className={(depth === 0 ? 'builder-canvas' : 'builder-nested')
        + (props.showGrid ? ' grid-on' : '')}
      style={blocked ? { outline: '2px dashed var(--ds-danger-fill)' } : undefined}
      onDragOver={(event) => {
        event.stopPropagation();
        if (blocked) {
          // Từ chối trước khi thả: không preventDefault để con trỏ
          // hiện no-drop, xoá chỉ báo chèn, viền đỏ + chữ lý do đã hiện.
          event.dataTransfer.dropEffect = 'none';
          props.onDragOverTarget(null);
          return;
        }
        event.preventDefault();
        if (event.target === event.currentTarget) {
          // P1-5b: nền danh sách (khe/cột trống/giấy trống) chèn
          // theo điểm gần nhất của con trỏ, không append cuối âm thầm.
          const rects = Array.from(
            event.currentTarget.querySelectorAll(':scope > .builder-item'),
          ).map((el) => el.getBoundingClientRect());
          props.onDragOverTarget({
            parentId, tabIndex, listKey,
            index: nearestInsertionIndex(rects, event.clientX, event.clientY),
          });
        }
      }}
      onDrop={(event) => {
        event.preventDefault();
        event.stopPropagation();
        props.onDropTarget(dropTarget
          && dropTarget.parentId === parentId
          && dropTarget.tabIndex === tabIndex
          && dropTarget.listKey === listKey
          ? dropTarget
          : endTarget);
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
  const [toolbarMenuOpen, setToolbarMenuOpen] = useState(false);
  useEffect(() => {
    if (!toolbarMenuOpen) return undefined;
    const close = (event: Event) => {
      if (event instanceof KeyboardEvent && event.key !== 'Escape') return;
      if (event.type === 'pointerdown'
        && (event.target as HTMLElement)
          .closest('.builder-toolbar-menu-wrap')) return;
      setToolbarMenuOpen(false);
    };
    document.addEventListener('pointerdown', close);
    document.addEventListener('keydown', close);
    return () => {
      document.removeEventListener('pointerdown', close);
      document.removeEventListener('keydown', close);
    };
  }, [toolbarMenuOpen]);
  const isSelected = component.id === selectedId
    || (props.selectedIds?.includes(component.id) ?? false);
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
    <div data-align-item data-component-type={component.type}
      data-component-id={component.id}
      data-custom-block={component.customBlock ? 'true' : undefined}
      className={`builder-item${isSelected ? ' selected' : ''}${component.labelPosition ? ` label-${component.labelPosition}` : ''}`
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
      tabIndex={0}
      // group, không phải button: bên trong còn control tương tác
      // thật, lồng interactive trong role=button là sai a11y.
      role="group"
      aria-label={resolveLabel(component.label, locale) || component.type}
      aria-current={isSelected || undefined}
      onKeyDown={(event) => {
        // Chỉ xử lý khi focus đúng khung element; phím gõ trong
        // input/button con (Space, Enter, Backspace...) phải giữ
        // nguyên hành vi của control đó, không chọn/xoá element.
        if (editingLabel !== null || event.target !== event.currentTarget) return;
        if (event.key === 'Enter' || event.key === ' ') {
          event.preventDefault();
          event.stopPropagation();
          props.onSelect(component.id);
        } else if (event.altKey && event.key === 'ArrowUp') {
          // stopPropagation: window handler toàn cục cũng nghe
          // Alt+mũi tên/Delete, không chặn sẽ di chuyển/xoá hai lần.
          event.preventDefault();
          event.stopPropagation();
          props.onMoveSibling(component.id, -1);
        } else if (event.altKey && event.key === 'ArrowDown') {
          event.preventDefault();
          event.stopPropagation();
          props.onMoveSibling(component.id, 1);
        } else if ((event.key === 'Delete' || event.key === 'Backspace')
          && isSelected) {
          event.preventDefault();
          event.stopPropagation();
          props.onRemove(component.id);
        }
      }}
      onPointerDown={(event) => {
        // Kéo element bằng Pointer Events; control tương tác con và
        // tay nắm resize giữ hành vi riêng, không khởi động kéo.
        if (resizingSpan !== null) return;
        const t = event.target as HTMLElement;
        if (t.closest('input, textarea, select, button, a, '
          + '[contenteditable], .builder-resize-handle, '
          + '.builder-floating-toolbar')) return;
        props.onPointerDragItem?.(event, component);
      }}
      onDragOver={(event) => {
        event.stopPropagation();
        if (props.dragType !== null
          && !canInsertInto(props.parentType ?? null, props.dragType)) {
          event.dataTransfer.dropEffect = 'none';
          props.onDragOverTarget(null);
          return;
        }
        event.preventDefault();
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
        props.onSelect(component.id,
          event.shiftKey || event.metaKey || event.ctrlKey);
      }}
    >
      {resizingSpan !== null ? (
        <span className="builder-span-badge">
          {offset > 0 ? `${tr('formBuilder.offset')} ${offset} · ` : ''}{resizingSpan}/12
        </span>
      ) : isSelected ? (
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
      ) : ['heading','label','textDisplay','divider','blankSpace',
        'button','actionButton','createInstanceButton','userEventListenerButton',
        'expressionButton','serviceButton','link','badge','alert'].includes(component.type)
        || ((component.type === 'checkbox' || component.type === 'switch')
          && !component.labelPosition) ? null : (
        <span className="builder-item-label"
          title={tr('formBuilder.doubleClickToEditLabel')}
          onDoubleClick={(event) => {
            event.stopPropagation();
            setEditingLabel(resolveLabel(component.label, locale));
          }}>
          {canvasDisplayText(resolveLabel(component.label, locale),
            props.currentUser) || '—'}
          {component.required ? ' *' : ''}
          {component.tooltip && (
            <Tooltip title={resolveLabel(component.tooltip, locale)}
              placement={component.tooltipPosition ?? 'top'}>
              <span className="builder-tooltip-icon" role="img"
                aria-label={resolveLabel(component.tooltip, locale)}
                onClick={(event) => event.stopPropagation()}>
                <QuestionCircleOutlined />
              </span>
            </Tooltip>
          )}
        </span>
      )}
      {component.tooltip && (['heading','label','textDisplay','divider',
        'blankSpace','button','actionButton','createInstanceButton',
        'userEventListenerButton','expressionButton','serviceButton','link',
        'badge','alert'].includes(component.type)
        || ((component.type === 'checkbox' || component.type === 'switch')
          && !component.labelPosition)) ? (
        <span className="builder-mock-row">
          <CanvasMock component={component} locale={locale}
            currentUser={props.currentUser} />
          <Tooltip title={resolveLabel(component.tooltip, locale)}
            placement={component.tooltipPosition ?? 'top'}>
            <span className="builder-tooltip-icon" role="img"
              aria-label={resolveLabel(component.tooltip, locale)}
              onClick={(event) => event.stopPropagation()}>
              <QuestionCircleOutlined />
            </span>
          </Tooltip>
        </span>
      ) : (
        <CanvasMock component={component} locale={locale}
          currentUser={props.currentUser} />
      )}
      {isSelected && (
        <span className="builder-floating-toolbar" role="toolbar"
          aria-label={tr('formBuilder.componentActions')}>
          <span className="builder-toolbar-grip" title="Kéo để di chuyển"
            aria-hidden="true"
            onPointerDown={(event) => {
              event.stopPropagation();
              props.onPointerDragItem?.(event, component);
            }}><HolderOutlined /></span>
          <span className="builder-toolbar-name"
            title={`${resolveLabel(component.label, locale)} · ${component.type}`}>
            {resolveLabel(component.label, locale) || component.type}
            <small>{component.type}</small>
          </span>
          <span className="builder-toolbar-menu-wrap">
            <DsIconBtn label="Thêm thao tác" icon={<EllipsisOutlined />} dataIcon="more" size="sm"
              aria-haspopup="menu" aria-expanded={toolbarMenuOpen}
              onClick={(event) => { event.stopPropagation(); setToolbarMenuOpen((v) => !v); }} />
            {toolbarMenuOpen && (
              <span className="builder-toolbar-menu" role="menu"
                onClick={(event) => event.stopPropagation()}>
                <button type="button" role="menuitem" onClick={() => { setToolbarMenuOpen(false); props.onMoveSibling(component.id, -1); }}>Chuyển lên <kbd>Alt+↑</kbd></button>
                <button type="button" role="menuitem" onClick={() => { setToolbarMenuOpen(false); props.onMoveSibling(component.id, 1); }}>Chuyển xuống <kbd>Alt+↓</kbd></button>
                {/* R66 bỏ span 6/12 khỏi menu: kéo resize trực tiếp,
                    ô số độ rộng cột giữ trong Bố cục cho chính xác. */}
                {props.onAddAfter && (
                  <button type="button" role="menuitem" onClick={() => { setToolbarMenuOpen(false); props.onAddAfter?.(component.id); }}>Thêm ô nhập bên dưới</button>
                )}
                {props.onSaveCustom && (
                  <button type="button" role="menuitem" onClick={() => { setToolbarMenuOpen(false); props.onSaveCustom?.(); }}>Lưu thành Custom</button>
                )}
                {props.onOpenProperties && (
                  <button type="button" role="menuitem" onClick={() => { setToolbarMenuOpen(false); props.onOpenProperties?.(); }}>Mở thuộc tính <kbd>Alt+I</kbd></button>
                )}
              </span>
            )}
          </span>
          <DsIconBtn label={`${tr('common.duplicate')} (Ctrl+D)`} icon={<CopyOutlined />} dataIcon="copy" size="sm" onClick={(event) => { event.stopPropagation(); props.onDuplicate(component.id); }} />
          <DsIconBtn label={`${tr('form.clear')} (Delete)`} icon={<DeleteIcon />} dataIcon="trash" size="sm" danger onClick={(event) => { event.stopPropagation(); props.onRemove(component.id); }} />
        </span>
      )}
      {((component.type === 'subform' && !component.matrixConfig)
        || component.type === 'dynamicPanel'
        || component.type === 'panel'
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
  // R47: control gốc + cấu hình variant mock như variant cũ
  // (select tra cứu/cây/thẻ, table truy vấn, chart gọn...).
  if (component.pluginRef) {
    const plugin = findPlugin(component.pluginRef.pluginId);
    if (!plugin) {
      return (
        <span data-mock className="builder-plugin-error" role="alert">
          Plugin không tồn tại: {component.pluginRef.pluginId}
        </span>
      );
    }
    return (
      <span data-mock className="builder-mock builder-plugin-mock">
        <PluginFrame plugin={plugin}
          props={component.pluginRef.props ?? {}}
          onEvent={(detail) => window.dispatchEvent(new CustomEvent(
            'flowable:plugin-host-action', { detail }))} />
      </span>
    );
  }
  switch (effectiveComponentType(component)) {
    case 'heading':
      return (
        <span data-mock className={componentClassName(component, 'builder-mock mock-heading')}
          style={componentCssStyle(component.style)}>{label}</span>
      );
    case 'rating': {
      const max = component.rating?.max ?? 5;
      const value = Number(component.defaultValue ?? 0) || 0;
      return (
        <span data-mock className="builder-mock mock-rating"
          aria-label={`${value}/${max}`}>
          {'★'.repeat(Math.round(value))}
          {'☆'.repeat(Math.max(0, max - Math.round(value)))}
          {component.rating?.showValue ? ` ${value}/${max}` : ''}
        </span>
      );
    }
    case 'calculated':
      return (
        <span data-mock className="builder-mock mock-input mock-calculated">
          {component.computed ?? '—'}
        </span>
      );
    case 'dynamicPanel':
      return (
        <span data-mock className="builder-mock muted">
          {component.repeatConfig?.minRows ?? 0}–{
            component.repeatConfig?.maxRows ?? '∞'} dòng · + Thêm dòng
        </span>
      );
    case 'matrix': {
      const cfg = component.matrixConfig;
      if (!cfg) return <span data-mock className="builder-mock muted">Ma trận</span>;
      return (
        <span data-mock className="builder-mock mock-matrix">
          <table className="matrix-table"><thead><tr><th />
            {cfg.columns.map((col) => <th key={col.key}>
              {resolveLabel(col.label, locale)}{col.required ? ' *' : ''}</th>)}
          </tr></thead><tbody>
            {cfg.rows.map((row) => <tr key={row.key}>
              <th scope="row">{resolveLabel(row.label, locale)}</th>
              {cfg.columns.map((col) => <td key={col.key}>
                {col.cellType === 'radio'
                  ? (col.options ?? []).map((o) =>
                    `○ ${resolveLabel(o.label, locale)}`).join('  ')
                  : col.cellType === 'checkbox' ? '☐'
                  : col.cellType === 'number' ? '0'
                  : col.cellType === 'select' ? 'Chọn ▾' : 'Nhập…'}
              </td>)}
            </tr>)}
          </tbody></table>
        </span>
      );
    }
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
          {!component.labelPosition && (
            <MockPart part="value" slot={1}>{label}</MockPart>)}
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
          {!component.labelPosition && (
            <MockPart part="value" slot={1}>{label}</MockPart>)}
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
      ) : component.currency ? (
        <span data-mock className="builder-mock mock-input mock-select">
          <span className="mock-input-text">{placeholder}</span>
          <span className="mock-input-suffix">
            {component.currency.code ?? 'VND'}</span>
        </span>
      ) : (
        <MockControl kind="number"
          className="builder-mock mock-input mock-select">
          <MockPart part="value" slot={0} className="mock-input-text">
            {component.percent && placeholder.trim()
              ? `${placeholder} %` : placeholder}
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
          {label && component.text
            && resolveLabel(component.text, locale) !== label
            && <span className="mock-badge-label">{label}</span>}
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
      // R43: nguồn động ở trạng thái thiết kế hiện preview mẫu có
      // nhãn rõ (Stitch KPI focal) thay "— Chưa có dữ liệu" trơ;
      // số mẫu không phải số thật, chip nói rõ chỉ xem trước.
      const sampleSeed = [...component.id]
        .reduce((sum, ch) => sum + ch.charCodeAt(0), 0);
      const sampleValue = component.aggregate === 'sum' ? '1.250'
        : component.aggregate === 'avg' ? '86'
          : ['128', '86', '42', '256'][sampleSeed % 4];
      return (
        <span data-mock className="builder-mock mock-kpi-sample"
          aria-label={`${tr('formBuilder.sampleData')} — ${tr('formBuilder.samplePreview')}`}>
          <span className="mock-kpi-row">
            <span className="mock-kpi">{sampleValue}</span>
            <span className="mock-sample-chip">
              {tr('formBuilder.sampleData')}
            </span>
          </span>
          <span className="mock-kpi-bars" aria-hidden="true">
            {[38, 55, 44, 68, 58, 82].map((height, index) => (
              <i key={index} style={{ height: `${Math.round(height * 0.3)}px` }} />
            ))}
          </span>
          {/* R44: ghi chú "chỉ xem trước" chỉ còn ở chân bảng
              mẫu, KPI giữ chip "Dữ liệu mẫu" là đủ nhãn. */}
        </span>
      );
    }
    case 'chart': {
      // Dữ liệu tĩnh khai trong definition: vẽ cột thật có nhãn;
      // không có data thì empty state như runtime.
      const points = component.data ?? [];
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
    case 'record': case 'recordSummary': case 'scopeDetail':
      // R44: composite Hồ sơ hiện đúng thẻ trường sẽ render,
      // giá trị mẫu có nhãn rõ, không còn icon + nhãn trơ.
      return (
        <span data-mock className="builder-mock mock-record-card">
          <span className="mock-record-head">
            <strong>{label}</strong>
            <span className="mock-sample-chip">
              {tr('formBuilder.sampleData')}
            </span>
          </span>
          <span className="mock-record-grid">
            <span><small>{tr('formBuilder.sampleRecordCode')}</small>
              HS-001</span>
            <span><small>{tr('formBuilder.sampleRecordStatus')}</small>
              <span className="badge info">
                {tr('formBuilder.sampleRecordProcessing')}
              </span></span>
            <span><small>{tr('formBuilder.sampleRecordBranch')}</small>
              {tr('formBuilder.sampleRecordBranchValue')}</span>
            <span><small>{tr('formBuilder.sampleRecordAmount')}</small>
              250.000.000</span>
          </span>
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
          )) : (<>
            {/* R43: nguồn động hiện hàng mẫu có badge trạng thái +
                chân bảng nhãn mẫu rõ ràng, thay 3 dòng skeleton
                trống; giá trị suy từ tên cột, không phải dữ liệu thật. */}
            {[0, 1, 2, 3].map((rowIndex) => (
              <span key={rowIndex} className="mock-table-row mock-table-sample">
                {columns.map((column) => {
                  const key = `${column.name} ${resolveLabel(column.label, locale)}`
                    .toLowerCase();
                  if (/status|trạng thái|trang thai/.test(key)) {
                    const states = [
                      ['info', 'Đang xử lý'], ['warning', 'Chờ bổ sung'],
                      ['success', 'Hoàn thành'], ['info', 'Đang xử lý'],
                    ] as const;
                    const [level, text] = states[rowIndex];
                    return (
                      <span key={column.name}>
                        <span className={`badge ${level}`}>{text}</span>
                      </span>
                    );
                  }
                  const sample = /code|mã|ma |id/.test(key)
                    ? `HS-00${rowIndex + 1}`
                    : /branch|chi nhánh|chi nhanh/.test(key)
                      ? `Chi nhánh mẫu ${rowIndex + 1}`
                      : /amount|tiền|tien|giá|gia/.test(key)
                        ? `${(rowIndex + 2) * 125}.000.000`
                        : /date|ngày|ngay/.test(key)
                          ? `0${rowIndex + 2}/01/2027`
                          : /name|tên|ten/.test(key)
                            ? `Hồ sơ mẫu ${rowIndex + 1}`
                            : `${tr('formBuilder.sampleData')} ${rowIndex + 1}`;
                  return <span key={column.name}>{sample}</span>;
                })}
              </span>
            ))}
            <span className="mock-table-foot">
              <span className="mock-sample-chip">
                {tr('formBuilder.sampleData')}
              </span>
              <span>{tr('formBuilder.samplePreview')}</span>
            </span>
          </>)}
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
      // R45 preset: mask/secret hiện ngay trên canvas.
      return component.masked ? (
        <span data-mock className="builder-mock mock-input">
          {component.masked.mask}</span>
      ) : component.secret ? (
        <MockControl kind="password"
          className="builder-mock mock-input mock-select">
          <MockPart part="value" slot={0} className="mock-input-text">
            ••••••••
          </MockPart>
          <MockPart part="suffix" slot={1} className="mock-input-suffix">
            <CanonicalIcon action="eye" />
          </MockPart>
        </MockControl>
      ) : (
        <MockControl kind="text"
          className="builder-mock mock-input">
          <MockPart part="value" slot={1} className="mock-input-text">
            {placeholder}
          </MockPart>
        </MockControl>
      );
    case 'iframe': case 'pdfViewer':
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
