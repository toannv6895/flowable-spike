import { t as tr } from '../i18n';
import {
  antdDateFormat, numericStep,
  resolveNumericConfig, roundNumeric,
  type DateColumnConfig,
} from '../formspike/columnFormat';
import {
  fillWithoutSelf, matchAutocompleteText, resolvePopupPlacement,
  resolvePopupWidth, withSelectedOptions,
} from '../formspike/autocompleteOptions';
import { PluginFrame } from './PluginFrame';
import { findPlugin } from '../formspike/plugins';
import {
  lazy, memo, Suspense, useCallback, useEffect, useMemo, useRef, useState,
} from 'react';
import {
  Alert, Badge, Button, Card, Checkbox, Col, Collapse, ConfigProvider, DatePicker, Spin,
  Divider, Drawer, Dropdown, Empty, Form, Image, Input, InputNumber, Modal, Progress, Radio,
  Rate, Row, Select, Slider, Space, Steps, Switch, Tabs, Tag, Tooltip,
  Typography, theme,
} from 'antd';
import type { FormInstance } from 'antd';
import viVN from 'antd/locale/vi_VN';
import enUS from 'antd/locale/en_US';
import dayjs from 'dayjs';
import { Identity } from '../api/types';
import { CanonicalIcon, type CanonicalAction } from '../icons';
import { defaultBadgeStyle } from './recordreports/shared';
import { DS_ANTD_THEME, DS_TOKENS } from '../designSystem';
import { identityHeaders, requestJson, workApi } from '../formspike/api';
import {
  clampHeight, collectPayload, effectiveDatasource, fieldNames,
  formatDisplayValue, isDatasourceComplete, isDisabled, isRequired,
  isSectionDisabled, isSectionVisible, isVisible, neutralLoadError,
  resolveDisplayText, safeHref, safeIframeSrc, safeImageSrc, staticOptions,
  userEventPayload, Values,
} from '../formspike/antdAdapter';
import {
  applyDefaultValues, componentActions, computeComputedValues,
  flatFormComponents, hasButtonPermission, newSubformRow, OnChangeGuard,
  detailActionScope, isDetailActionComponent, isDuplicateOutcomeButton,
  runActionChain,
  safeNavigationUrl,
} from '../formspike/actions';
import {
  ExpressionOptions, applyResponseMapping, evaluateExpression,
  expressionValueToFormValue, isValidExpression, parseAssignments,
  resolveTemplateValue,
} from '../formspike/expression';
import {
  errorsTouchFields, FieldValidationError, modalReopenKey, numericBounds,
  validateComponents, validateValue, validationDependencies,
} from '../formspike/validation';
import {
  AUTOCOMPLETE_DATASOURCE_URL, CREATE_INSTANCE_ACTION_URL, EVENT_PUBLISH_URL,
  SERVICE_REGISTRY_DATASOURCE_URL, USER_EVENT_ACTION_URL, formSubmitUrl,
} from '../formspike/constants';
import { classifySubmitUrl, FormHandlers } from '../formspike/env';
import {
  extractProblems, identityItemsToOptions, isRecord,
  normalizeFormDefinition, normalizeInitialVariables,
  normalizeUnifiedPageDefinition,
} from '../formspike/normalize';
import {
  effectiveComponentType,
  FormAction, FormComponent, FormOutcome, FormSchema, RefreshTrigger,
  expressionSemanticsOf, layoutOffset, layoutSpan, Locale, resolveLabel,
} from '../formspike/schema';
import { evaluateCondition, validateWizardStep } from '../formspike/wizard';
import {
  headingLevelOf, resolveFieldWrapper, statusToneOf,
  type ResolvedFieldWrapper,
} from '../formspike/fieldWrapper';
import { Heading, StatusText } from '../ui';
import { resolveWizardConfig, wizardCanJump } from '../formspike/p0eElements';

// Adapter nặng (Tiptap/React Query Builder) chỉ tải khi form thật sự có
// element tương ứng — không vào bundle chính.
const RichTextEditor = lazy(() => import('./elements/RichTextEditor'));
const QueryBuilderField = lazy(() => import('./elements/QueryBuilderField'));
import {
  gridRowCountError, gridTotals, parseGridImport,
  parseGridXlsx, resolveGridColumns, resolveGridToolbar,
} from '../formspike/grid';
import {
  CalendarOutlined, CheckOutlined, CloseOutlined, CreditCardOutlined,
  DeleteOutlined, DownloadOutlined, EditOutlined, ExportOutlined,
  FileOutlined, FilterOutlined, HomeOutlined, MenuOutlined, MoreOutlined,
  PaperClipOutlined, PlusOutlined, PrinterOutlined,
  QuestionCircleOutlined, ReloadOutlined, SaveOutlined, SearchOutlined,
  SettingOutlined, TableOutlined, UploadOutlined, UserAddOutlined,
  UserOutlined,
} from '@ant-design/icons';
import {
  AttachmentListView, ChartView, DisplayDescription,
  ImageGalleryView, ListView, MasterDetailView, PdfViewerView,
  QueryTableView, ServiceModelTableView, UnifiedPageDataView, WorkListView,
} from './AntdDisplay';
import { WorkActionView } from './modeltypes/WorkActionView';
import {
  EMPTY_PAGE_CONTEXT, PageContext, resolveExpression, resolveParameters,
} from '../formspike/pageUnify';
import {
  antdButtonProps, componentClassName, componentCssStyle, styleClassName,
} from '../formspike/styling';
import { assignmentApi } from './assignment/api';
import {
  AttachmentField, type PendingUploader,
} from './AttachmentField';
import {
  runtimeScopeFrom, type AttachmentRef, type RuntimeScope,
} from '../formspike/attachment';
import {
  KEY_TARGET_TYPES, parseAssignmentTarget,
} from './assignment/assignmentTarget';
import {
  resolveActiveTabKey, tabBadge, tabErrorCount, tabKey, tabPermitted,
} from '../formspike/tabs';
import {
  effectiveRecordListConfig, isValueSourceReadOnly, refreshOnMatches,
  resolveRecordId, resolveSystemValueSource, selectionValue,
  supportsRecordBinding,
} from '../formspike/recordBinding';
import { recordBuilderApi } from '../api/recordBuilder';
import {
  RecordBindingTrigger, RecordBindingView,
  type RecordBindingCallbacks,
} from './RecordBindingView';
import {
  hasElementPermission, isUpgradedMasterDetail, rowKeyOf,
} from '../formspike/p0Grid';
import {
  collectValidationSummary, createDraftSnapshot, diffValues, maskValue,
  matchShortcut, resolveFieldAccess, serializeDraft,
} from '../formspike/enterpriseCore';

// Lát B P0 desktop: adapter grid/splitter/property lazy-load theo element.
const GridDataField = lazy(() => import('./elements/P0GridField')
  .then((module) => ({ default: module.GridDataField })));
const PropertyGridField = lazy(() => import('./elements/P0GridField')
  .then((module) => ({ default: module.PropertyGridField })));
const SplitterField = lazy(() => import('./elements/P0GridField')
  .then((module) => ({ default: module.SplitterField })));
const SubformGridEditor = lazy(() => import('./elements/SubformGridEditor')
  .then((module) => ({ default: module.SubformGridEditor })));
const PdfViewerAdapter = lazy(() => import('./pdf/PdfViewerAdapter'));
const MasterDetailGridField = lazy(() => import('./elements/P0GridField')
  .then((module) => ({ default: module.MasterDetailGridField })));

export { AntdPageView } from './AntdDisplay';

// Element P0 lát A: adapter riêng lazy-load, chỉ tải chunk khi form
// có lookup/tagbox/treeSelect/masked/currency/dateRange.
const P0ElementField = lazy(() => import('./elements/P0ElementField'));
// P1 cụm C viz/collab/a11y: adapter riêng lazy-load theo element.
const MiniChartField = lazy(() => import('./elements/P1VizField')
  .then((module) => ({ default: module.MiniChartField })));
const OrgChartField = lazy(() => import('./elements/P1VizField')
  .then((module) => ({ default: module.OrgChartField })));
const ChatThreadField = lazy(() => import('./elements/P1VizField')
  .then((module) => ({ default: module.ChatThreadField })));
const A11yToolbarField = lazy(() => import('./elements/P1VizField')
  .then((module) => ({ default: module.A11yToolbarField })));
const DocumentGalleryField = lazy(() => import('./elements/P1VizField')
  .then((module) => ({ default: module.DocumentGalleryField })));
const LedgerPanel = lazy(() => import('./ledger/LedgerPanel')
  .then((module) => ({ default: module.LedgerPanel })));
const P1C_TYPE_SET = new Set([
  'miniChart', 'orgChart', 'chatThread', 'a11yToolbar', 'documentGallery',
]);
const P0_ELEMENT_TYPE_SET = new Set([
  'lookup', 'tagbox', 'treeSelect', 'masked', 'currency', 'dateRange',
]);
// Kanban/calendar element lazy: board + FullCalendar không vào
// main bundle, chỉ tải khi form/page có element này.
const AllocationPanel = lazy(
  () => import('./elements/AllocationPanel'));
const KanbanCalendarElement = lazy(
  () => import('./elements/KanbanCalendarElement'));

// Element P1 cụm A workflow/data: adapter riêng lazy-load.
const P1WorkflowField = lazy(
  () => import('./elements/P1WorkflowField'));
const P1_WORKFLOW_TYPE_SET = new Set([
  'savedView', 'activityTimeline', 'approvalChecklist', 'importWizard',
  'auditDiff', 'notificationCenter',
]);

// Element P1 cụm B layout/input: adapter riêng lazy-load, chỉ tải
// chunk khi form có cardList/smartInput/barcode/mapPicker/
// unitDuration/codeEditor.
const P1bElementField = lazy(() => import('./elements/P1bElementField'));
const P1B_ELEMENT_TYPE_SET = new Set([
  'cardList', 'smartInput', 'barcode', 'mapPicker', 'unitDuration',
  'codeEditor',
]);
// P1 bổ sung hợp nhất: adapter riêng lazy-load.
const P1SupplementField = lazy(
  () => import('./elements/P1SupplementField'));
const P1_SUPPLEMENT_TYPE_SET = new Set([
  'navigationBar', 'recordSummary', 'mediaViewer', 'operationsPanel',
  'commandBar',
]);
const SidePanelShell = lazy(() => import('./elements/P1SupplementField')
  .then((module) => ({ default: module.SidePanelShell })));

// Renderer antd + ProComponents cho schema riêng (thay antd hoàn toàn).
// Schema/backend/builder giữ nguyên; file này + AntdDisplay là lớp renderer.

interface Ctx {
  identity: Identity;
  locale: Locale;
  schema: FormSchema;
  /** Cờ ngữ nghĩa biểu thức của định nghĩa (thiếu cờ = v1 cũ). */
  exprOptions: ExpressionOptions;
  values: Values;
  form: FormInstance;
  handlers?: FormHandlers;
  errors: { name: string; errors: string[] }[];
  /** Tăng mỗi lần nộp/action bị chặn validation: modal chứa trường lỗi
   *  mở lại cả khi lỗi giống hệt lần nộp trước (ui-4). */
  submitAttempt: number;
  setValues: (updater: (prev: Values) => Values) => void;
  pageContext: PageContext;
  userGroups: string[];
  reloadKeys: Record<string, number>;
  /** Chạy chuỗi action của nút/input; trả lỗi nếu dừng giữa chừng. */
  runActions: (
    component: FormComponent, actions: FormAction[],
    // adv-4: scope phụ phủ lên biến form khi chạy action (dòng
    // masterDetail đang chọn); payload gửi đi vẫn chỉ biến form.
    extraScope?: Values,
  ) => Promise<{ ok: boolean; error?: string; results: unknown[] }>;
  /** Validate toàn bộ field trước action gọi API trên page. */
  validateBeforeAction: () => Promise<FieldValidationError[]>;
  /** DOC-06: task/case/process scope for upload + gallery. */
  runtimeScope: RuntimeScope;
  registerPendingUploader: (
    componentId: string, uploader: PendingUploader | null,
  ) => void;
  /** Nối element bản ghi: chọn dòng/hành động xong/lưu xong. */
  recordCallbacks: RecordBindingCallbacks;
  /** Nút Lưu template grid: nộp outcome chính của biểu mẫu. */
  submitForm?: (outcomeValue?: string) => void;
}

export interface DatasourceOption {
  label: string; value: string; raw?: Record<string, unknown>;
  /** Enum hybrid badge mặc định dictionary/master/static,
   *  properties badgeStyles override theo value. */
  badge?: { background?: string; color?: string; icon?: string };
}

const SAFE_BADGE_COLOR = /^(#[0-9a-fA-F]{3,8}|rgba?\([0-9., %]+\))$/;
const BADGE_ICONS = ['check', 'x', 'sync', 'warning', 'info',
  'calendar', 'user', 'star', 'pin', 'lock'];
function badgeFromRaw(item: Record<string, unknown>, value: string,
  override?: { background?: string; color?: string; icon?: string }) {
  const attrs = isRecord(item.attributes) ? item.attributes : {};
  const pick = (key: string) => {
    const raw = item[key] ?? attrs[key];
    return typeof raw === 'string' ? raw : undefined;
  };
  const safe = (c?: string) => c && SAFE_BADGE_COLOR.test(c)
    ? c : undefined;
  const icon = pick('icon');
  const base = {
    ...defaultBadgeStyle(value),
    ...(safe(pick('background'))
      ? { background: safe(pick('background')) } : {}),
    ...(safe(pick('color')) ? { color: safe(pick('color')) } : {}),
    ...(icon && BADGE_ICONS.includes(icon) ? { icon } : {}),
  };
  const merged = { ...base, ...override };
  return merged.background || merged.color || merged.icon
    ? merged : undefined;
}
export function EnumBadge({ label, badge }: {
  label: string;
  badge?: { background?: string; color?: string; icon?: string };
}) {
  if (!badge) return <>{label}</>;
  return (
    <span data-enum-badge={label} style={{
      display: 'inline-flex', gap: 4, alignItems: 'center',
      padding: '1px 8px', borderRadius: 999, fontSize: 12,
      fontWeight: 600, whiteSpace: 'nowrap',
      background: badge.background, color: badge.color,
      border: '1px solid var(--ds-frame, #8496a1)',
    }}>
      {badge.icon && (
        <CanonicalIcon action={badge.icon as CanonicalAction}
          context="status" spin={badge.icon === 'sync'} />
      )}
      {label}
    </span>
  );
}

/**
 * Autocomplete datasource: gõ tới đâu tìm phía server tới đó (debounce
 * 300ms) cho masterData/dataObject/serviceRegistry/dictionary/record;
 * static lọc tại chỗ. parameters bind biến form = lọc phụ thuộc (đổi
 * trường cha nạp lại). Option giữ raw row để fill biến anh em khi chọn.
 * Giá trị đã chọn ngoài trang gợi ý vẫn giữ nhãn đã biết.
 */
function datasourceOptions(ctx: Ctx, c: FormComponent, currentValue?: unknown,
  siblingValues?: Values) {
  const rawDs = effectiveDatasource(c);
  const parameters = rawDs && rawDs.type !== 'static'
    ? resolveParameters(
      { ...(rawDs.parameters ?? {}), ...(c.parameters ?? {}),
        // R47 phụ thuộc trường cha (tỉnh -> huyện): giá trị cha
        // gửi kèm tham số lọc, cha đổi nạp lại danh sách.
        ...(c.lookup?.dependsOn
          ? { parent: ctx.values[c.lookup.dependsOn] } : {}) },
      { ...ctx.pageContext, temp: ctx.values })
    : {};
  const ds = rawDs && rawDs.type !== 'static'
    ? { ...rawDs, parameters } : rawDs;
  const [options, setOptions] = useState<DatasourceOption[]>([]);
  const [loaded, setLoaded] = useState(false);
  const timer = useRef<number | undefined>(undefined);
  const seq = useRef(0);
  const selectedRef = useRef<DatasourceOption[]>([]);
  const fetchOptions = useCallback(async (query: string) => {
    const mine = ++seq.current;
    if (!ds || !isDatasourceComplete(ds)) {
      setOptions([]); setLoaded(true); return;
    }
    try {
      let found: DatasourceOption[];
      if (ds.type === 'static') {
        const needle = query.trim().toLowerCase();
        const matchMode = 'matchMode' in ds ? ds.matchMode : undefined;
        found = staticOptions(ds, ctx.locale)
          .map((o) => ({
            ...o,
            badge: { ...defaultBadgeStyle(o.value), ...o.badge,
              ...('badgeStyles' in ds
                ? ds.badgeStyles?.[o.value] : undefined) },
          }))
          .filter((o) => !needle
            || matchAutocompleteText(o.label, needle, matchMode)
            || matchAutocompleteText(o.value, needle, matchMode));
      } else {
        const body = await requestJson<{
          items: Record<string, unknown>[];
        }>(ctx.identity, AUTOCOMPLETE_DATASOURCE_URL, {
          method: 'POST',
          body: JSON.stringify({ datasource: ds, query, parameters }),
        });
        // Item raw (record/master) không có label/value: lấy theo
        // labelField/valueField của datasource, nếu không mã chọn
        // (vd productCode) không vào cell (value rỗng).
        const labelField = 'labelField' in ds ? ds.labelField : undefined;
        const valueField = 'valueField' in ds ? ds.valueField : undefined;
        found = (body.items ?? []).map((item) => {
          const value = String(item.value
            ?? (valueField ? item[valueField] : undefined) ?? '');
          return {
            label: String(item.label
              ?? (labelField ? item[labelField] : undefined)
              ?? item.value
              ?? (valueField ? item[valueField] : undefined) ?? ''),
            value,
            raw: item,
            badge: badgeFromRaw(item, value,
              'badgeStyles' in ds ? ds.badgeStyles?.[value]
                : undefined),
          };
        });
      }
      if (seq.current !== mine) return;
      const kept = selectedRef.current.filter(
        (o) => !found.some((f) => f.value === o.value));
      setOptions([...kept, ...found]);
    } catch {
      if (seq.current === mine) setOptions(selectedRef.current);
    } finally {
      if (seq.current === mine) setLoaded(true);
    }
    // ds/parameters đổi theo biến cha: JSON key ở deps dưới.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [ctx.identity, ctx.locale, JSON.stringify(ds ?? {}),
    JSON.stringify(parameters)]);
  useEffect(() => { void fetchOptions(''); },
    [fetchOptions, ctx.reloadKeys[c.id] ?? 0]);
  const valueKey = JSON.stringify(currentValue ?? null);
  useEffect(() => {
    const selected = (Array.isArray(currentValue)
      ? currentValue : currentValue != null && currentValue !== ''
        ? [currentValue] : []).map(String);
    // R124: options vào deps — value đặt trước khi options load xong
    // (reorder/remount) vẫn cache được nhãn khi danh sách về.
    const known = options.filter((o) => selected.includes(o.value));
    if (known.length) selectedRef.current = known;
  }, [valueKey, options]);
  const onSearch = useCallback((query: string) => {
    window.clearTimeout(timer.current);
    timer.current = window.setTimeout(() => { void fetchOptions(query); },
      (ds && ds.type !== 'static' && ds.displayColumns?.length) ? 120 : 300);
  }, [fetchOptions]);
  // R124: label không phụ thuộc options đang load — ghép option đã
  // chọn từ sibling row[labelField] (DevExpress display member /
  // Appsmith cache nhãn / Budibase label kèm value).
  const labelField = rawDs && rawDs.type !== 'static'
    ? rawDs.labelField : undefined;
  const valueField = rawDs && rawDs.type !== 'static'
    ? rawDs.valueField : undefined;
  const withSelected = withSelectedOptions(options, currentValue, (value) => {
    const siblingLabel = labelField && siblingValues
      ? siblingValues[labelField] : undefined;
    if (typeof siblingLabel === 'string' && siblingLabel) {
      return siblingLabel;
    }
    return labelField && labelField === valueField ? value : undefined;
  });
  return { options: withSelected, loaded, onSearch };
}

function PickerField(props: {
  ctx: Ctx; kind: string; multiple?: boolean; disabled?: boolean;
  tabIndex?: number;
  assignmentTarget?: string;
  value?: string | string[]; onChange?: (v: string | string[]) => void;
}) {
  const { ctx } = props;
  const [options, setOptions] = useState<{ label: string; value: string }[]>([]);
  const [page, setPage] = useState(0);
  const [hasMore, setHasMore] = useState(false);
  const [query, setQuery] = useState('');
  const timer = useRef<number | undefined>(undefined);

  const fetchPage = useCallback(async (q: string, pageNo: number,
    append: boolean) => {
    const target = parseAssignmentTarget(props.assignmentTarget);
    if (target && KEY_TARGET_TYPES.includes(target.type)) {
      const found = await assignmentApi.options(ctx.identity, target.type)
        .catch(() => []);
      const scoped = target.key
        ? found.filter((option) => option.key === target.key) : found;
      const list = scoped.length ? scoped
        : target.key ? [{ key: target.key, label: target.key }] : [];
      setOptions(list.map((option) => ({
        label: option.label,
        value: target.type === 'user' || props.multiple
          ? option.key : `group:${option.key}`,
      })));
      setHasMore(false);
      return;
    }
    const kinds: ('user' | 'group')[] = props.kind === 'group' ? ['group']
      : props.kind === 'user' ? ['user'] : ['user', 'group'];
    const all: { label: string; value: string }[] = [];
    let more = false;
    for (const kind of kinds) {
      const params = new URLSearchParams({
        q, page: String(pageNo), size: '20',
        ...(kind === 'user' ? { activeOnly: 'true' } : {}),
      });
      const body = await requestJson<{ hasMore?: boolean }>(
        ctx.identity,
        `${kind === 'user' ? '/api/identity/users' : '/api/identity/groups'}?${params}`)
        .catch(() => null);
      if (body?.hasMore) more = true;
      const opts = identityItemsToOptions(body, kind);
      all.push(...(props.multiple
        ? opts.map((o) => ({ ...o, value: o.value.replace(/^group:/, '') }))
        : opts));
    }
    setHasMore(more);
    setOptions((prev) => {
      if (!append) return all;
      const seen = new Set(prev.map((o) => o.value));
      return [...prev, ...all.filter((o) => !seen.has(o.value))];
    });
  }, [ctx.identity, props.kind, props.multiple, props.assignmentTarget]);

  useEffect(() => { void fetchPage('', 0, false); }, [fetchPage]);

  // Giá trị đã chọn ngoài trang đầu: nạp nhãn theo id, chưa tìm thấy
  // thì nhãn trung tính — không bao giờ hiện raw id.
  const valueKey = JSON.stringify(props.value ?? null);
  useEffect(() => {
    const selected = (Array.isArray(props.value)
      ? props.value : props.value ? [props.value] : [])
      .map(String).filter(Boolean);
    if (selected.length === 0) return undefined;
    let alive = true;
    const missing = selected.filter(
      (value) => !options.some((option) => option.value === value));
    if (missing.length === 0) return undefined;
    const neutral = (value: string) => ({
      value,
      label: value.startsWith('group:') || props.kind === 'group'
        ? tr('common.groups') : tr('common.user'),
    });
    setOptions((prev) => [
      ...prev,
      ...missing.filter((v) => !prev.some((o) => o.value === v)).map(neutral),
    ]);
    void (async () => {
      for (const value of missing.slice(0, 20)) {
        const isGroup = value.startsWith('group:') || props.kind === 'group';
        const id = value.replace(/^group:/, '');
        const kinds: ('user' | 'group')[] = isGroup ? ['group']
          : props.kind === 'user' ? ['user'] : ['user', 'group'];
        for (const kind of kinds) {
          const params = new URLSearchParams({ q: id, page: '0', size: '20' });
          const body = await requestJson<unknown>(
            ctx.identity,
            `${kind === 'user' ? '/api/identity/users' : '/api/identity/groups'}?${params}`)
            .catch(() => null);
          const found = identityItemsToOptions(body, kind)
            .map((o) => (props.multiple
              ? { ...o, value: o.value.replace(/^group:/, '') } : o))
            .find((o) => o.value === value);
          if (found && alive) {
            setOptions((prev) => prev.map(
              (o) => (o.value === value ? found : o)));
            break;
          }
        }
      }
    })();
    return () => { alive = false; };
    // options cố ý ngoài deps: chỉ chạy khi value đổi.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [valueKey, ctx.identity, props.kind, props.multiple]);

  return (
    <Select
      showSearch allowClear disabled={props.disabled} tabIndex={props.tabIndex}
      mode={props.multiple ? 'multiple' : undefined}
      options={options} value={props.value} onChange={props.onChange}
      filterOption={false}
      onSearch={(value) => {
        setQuery(value);
        window.clearTimeout(timer.current);
        timer.current = window.setTimeout(() => {
          setPage(0);
          void fetchPage(value, 0, false);
        }, 300);
      }}
      popupRender={(menu) => (
        <>
          {menu}
          {hasMore && (
            <Button type="link" block onMouseDown={(e) => e.preventDefault()}
              onClick={() => {
                const next = page + 1;
                setPage(next);
                void fetchPage(query, next, true);
              }}>
              {tr('form.loadMore')}
            </Button>
          )}
        </>
      )}
      placeholder={tr('form.pleaseSelect')}
      data-testid="antd-user-picker"
    />
  );
}

function SignatureField(props: {
  value?: string; onChange?: (v: string) => void; disabled?: boolean; locale: Locale;
}) {
  const ref = useRef<HTMLCanvasElement>(null);
  const drawing = useRef(false);
  useEffect(() => {
    const canvas = ref.current;
    if (!canvas || !props.value?.startsWith('data:image')) return;
    const img = new window.Image();
    img.onload = () => canvas.getContext('2d')?.drawImage(img, 0, 0);
    img.src = props.value;
  }, []);
  const pos = (e: React.PointerEvent) => {
    const rect = ref.current!.getBoundingClientRect();
    return {
      x: (e.clientX - rect.left) * (ref.current!.width / rect.width),
      y: (e.clientY - rect.top) * (ref.current!.height / rect.height),
    };
  };
  return (
    <div>
      <canvas
        ref={ref} width={420} height={140} data-testid="antd-signature"
        style={{
          border: '1px solid rgba(128,128,128,.45)', borderRadius: 6,
          touchAction: 'none', background: 'var(--ds-surface)', maxWidth: '100%',
        }}
        onPointerDown={(e) => {
          if (props.disabled) return;
          drawing.current = true;
          const context = ref.current!.getContext('2d')!;
          const p = pos(e);
          context.beginPath();
          context.moveTo(p.x, p.y);
        }}
        onPointerMove={(e) => {
          if (!drawing.current) return;
          const context = ref.current!.getContext('2d')!;
          const p = pos(e);
          context.lineTo(p.x, p.y);
          context.stroke();
        }}
        onPointerUp={() => {
          drawing.current = false;
          props.onChange?.(ref.current!.toDataURL('image/png'));
        }}
      />
      <div>
        <Button
          size="small" disabled={props.disabled}
          onClick={() => {
            const canvas = ref.current!;
            canvas.getContext('2d')!.clearRect(0, 0, canvas.width, canvas.height);
            props.onChange?.('');
          }}
        >
          {tr('form.clearSignature')}
        </Button>
      </div>
    </div>
  );
}

function FileField(props: {
  ctx: Ctx; component: FormComponent; disabled?: boolean;
  value?: unknown; onChange?: (v: unknown) => void;
}) {
  const { ctx, component: c } = props;
  return (
    <AttachmentField
      identity={ctx.identity}
      component={c}
      formKey={ctx.schema.key}
      locale={ctx.locale}
      disabled={props.disabled}
      value={props.value}
      onChange={props.onChange}
      runtimeScope={ctx.runtimeScope}
      handlers={ctx.handlers}
      registerPendingUploader={ctx.registerPendingUploader}
      renderMetadataForm={(schema, initial, onChange) => (
        <AntdFormView
          identity={ctx.identity}
          schema={schema}
          locale={ctx.locale}
          initialData={initial}
          onDataChange={onChange}
        />
      )}
    />
  );
}

/** Action thiếu cấu hình / script không hỗ trợ -> nút disabled. */
function actionConfigProblem(
  component: FormComponent, actions: FormAction[],
  options?: ExpressionOptions,
): 'unsupported' | 'missing' | null {
  if (component.type === 'expressionButton' && actions.length === 0) {
    return 'missing';
  }
  if (component.type === 'serviceButton' && actions.length === 0) {
    return 'missing';
  }
  if ((component.type === 'userEventListenerButton'
    || component.planItemDefinitionId !== undefined)
    && !component.planItemDefinitionId?.trim()) {
    return 'missing';
  }
  for (const action of actions) {
    switch (action.kind) {
      case 'script':
        if (!action.script?.trim()) return 'missing';
        if (!parseAssignments(action.script, {}, options)) return 'unsupported';
        break;
      case 'assign':
        if (!action.targetVariable?.trim() || !action.expression?.trim()) {
          return 'missing';
        }
        if (!isValidExpression(action.expression, options)) return 'unsupported';
        break;
      case 'service':
        if (!action.serviceKey?.trim() || !action.operationKey?.trim()) {
          return 'missing';
        }
        break;
      case 'event':
        if (!action.channelKey?.trim()) return 'missing';
        break;
      case 'createInstance':
        if (!(action.definitionKey ?? component.definitionKey)?.trim()) {
          return 'missing';
        }
        break;
      case 'navigation':
        if (!action.navigationUrl?.trim()) return 'missing';
        break;
      case 'reload':
        if (!action.targetComponentId?.trim()) return 'missing';
        break;
      case 'openForm':
        if (!action.formKey?.trim()) return 'missing';
        break;
      case 'exportReport':
        if (!action.reportKey?.trim()) return 'missing';
        break;
      case 'submit':
        break;
      default:
        return 'unsupported';
    }
  }
  return null;
}

const API_ACTION_KINDS = new Set(['service', 'event', 'createInstance']);

/** Nút hành động dùng chung: actions[] tuần tự (assign/script/service/
 *  event/createInstance/navigation/reload) hoặc cấu hình cũ một action
 *  (action/expression/definitionKey/datasource service). Confirm dialog,
 *  permissionGroups, responseMapping, validate trước API trên page. */

// R117: icon cho nút toolbar — ưu tiên icon cấu hình, thiếu thì suy
// từ nhãn ngắn (Mới/Xoá/Lưu/Xuất/In/Khách hàng mới) để mọi nút phía
// trên form/grid đều icon+label ngắn trong một toolbar duy nhất.
function toolbarButtonIcon(c: FormComponent, locale: Locale) {
  const byIcon: Record<string, React.ReactNode> = {
    plus: <PlusOutlined aria-hidden />, print: <PrinterOutlined aria-hidden />,
    delete: <DeleteOutlined aria-hidden />, edit: <EditOutlined aria-hidden />,
    download: <DownloadOutlined aria-hidden />,
    upload: <UploadOutlined aria-hidden />, check: <CheckOutlined aria-hidden />,
    close: <CloseOutlined aria-hidden />, refresh: <ReloadOutlined aria-hidden />,
    search: <SearchOutlined aria-hidden />, filter: <FilterOutlined aria-hidden />,
    settings: <SettingOutlined aria-hidden />, home: <HomeOutlined aria-hidden />,
    file: <FileOutlined aria-hidden />, menu: <MenuOutlined aria-hidden />,
    more: <MoreOutlined aria-hidden />,
  };
  if (c.icon && byIcon[c.icon]) return byIcon[c.icon];
  const label = resolveLabel(c.label, locale).toLowerCase();
  if (/xoá|xóa|delete|remove/.test(label)) return byIcon.delete;
  if (/lưu|save/.test(label)) return <SaveOutlined aria-hidden />;
  if (/xuất|export/.test(label)) return <ExportOutlined aria-hidden />;
  if (/in |print/.test(label)) return byIcon.print;
  if (/khách hàng mới|new customer|thêm.*khách/.test(label)) {
    return <UserAddOutlined aria-hidden />;
  }
  if (/mới|new|thêm|add|tạo/.test(label)) return byIcon.plus;
  if (/sửa|edit/.test(label)) return byIcon.edit;
  if (/huỷ|hủy|cancel|đóng|close/.test(label)) return byIcon.close;
  return undefined;
}

function ActionButtonView(props: {
  ctx: Ctx; component: FormComponent; scope: Values;
}) {
  const { ctx, component: c, scope } = props;
  const [busy, setBusy] = useState(false);
  const [status, setStatus] = useState<
    { type: 'success' | 'error'; text: string } | null>(null);
  const actions = componentActions(c);
  const problem = actionConfigProblem(c, actions, ctx.exprOptions);
  const tooltip = problem === 'unsupported'
    ? tr('form.unsupportedScriptExpression')
    : problem === 'missing'
      ? tr('form.thisButtonIsNotFullyConfigured')
      : c.tooltip === undefined
        ? undefined : resolveLabel(c.tooltip, ctx.locale);
  const busyRef = useRef(false);
  const fail = (error: unknown) => {
    const raw = error instanceof Error ? error.message : String(error);
    const text = /HTTP \d{3}|[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}/i.test(raw)
      ? neutralLoadError() : raw;
    setStatus({ type: 'error', text });
    ctx.handlers?.onApiError?.(text);
  };
  useEffect(() => {
    if (status?.type !== 'success') return undefined;
    const timer = window.setTimeout(() => setStatus(null), 5000);
    return () => window.clearTimeout(timer);
  }, [status]);

  const runUserEvent = async () => {
    const values = { ...ctx.values, ...ctx.form.getFieldsValue(true), ...scope };
    const payload = userEventPayload(c, values);
    if (!payload) {
      fail(new Error(tr('form.missingCaseInstanceIdConfiguredVariableOrCaseInstanc')));
      return;
    }
    await requestJson(ctx.identity, USER_EVENT_ACTION_URL, {
      method: 'POST',
      body: JSON.stringify({
        ...payload,
        componentRef: {
          definitionKey: ctx.schema.key,
          modelType: ctx.schema.modelType ?? 'form',
          componentId: c.id,
        },
      }),
    });
    setStatus({
      type: 'success',
      text: tr('form.userEventListenerTriggered'),
    });
  };

  const validateFirst = async (): Promise<boolean> => {
    // Page: validate toàn bộ required/validations trước confirm/API.
    const callsApi = c.type === 'userEventListenerButton'
      || c.planItemDefinitionId !== undefined
      || actions.some((action) => API_ACTION_KINDS.has(action.kind));
    if (ctx.schema.modelType === 'page' && callsApi) {
      const errors = await ctx.validateBeforeAction();
      if (errors.length > 0) {
        setStatus({
          type: 'error',
          text: errors.map((error) => error.message).join(' '),
        });
        return false;
      }
    }
    return true;
  };

  const run = async () => {
    setBusy(true);
    setStatus(null);
    try {
      if ((c.type === 'userEventListenerButton'
          || c.planItemDefinitionId !== undefined)
          && actions.length === 0) {
        await runUserEvent();
        return;
      }
      const result = await ctx.runActions(c, actions);
      if (!result.ok) {
        fail(new Error(result.error ?? 'Action failed.'));
        return;
      }
      const successText = successMessage(ctx.locale, c, actions, result.results);
      if (successText) setStatus({ type: 'success', text: successText });
    } catch (error) {
      fail(error);
    } finally {
      busyRef.current = false;
      setBusy(false);
    }
  };

  const onClick = async () => {
    // Chặn double-click ngay từ click đầu, trước validate/confirm.
    if (busyRef.current) return;
    busyRef.current = true;
    setBusy(true);
    let confirmOpened = false;
    try {
      if (!(await validateFirst())) return;
      if (c.confirm) {
        const values = { ...ctx.values, ...ctx.form.getFieldsValue(true), ...scope };
        const resolveText = (text: string) => resolveExpression(text,
          { ...ctx.pageContext, temp: values }, values);
        confirmOpened = true;
        Modal.confirm({
          title: resolveText(resolveLabel(c.confirm.title, ctx.locale))
            || tr('common.confirm'),
          content: resolveText(resolveLabel(c.confirm.message, ctx.locale))
            || undefined,
          okText: tr('form.oK'),
          cancelText: tr('common.cancel'),
          onOk: () => run(),
          onCancel: () => { busyRef.current = false; setBusy(false); },
        });
        return;
      }
      await run();
    } finally {
      if (!confirmOpened) {
        busyRef.current = false;
        setBusy(false);
      }
    }
  };

  return (
    <div>
      <Button
        {...antdButtonProps(c)}
        className={componentClassName(c, 'flw-action-btn')}
        style={componentCssStyle(c.style)}
        icon={toolbarButtonIcon(c, ctx.locale)}
        loading={busy} tabIndex={c.tabIndex}
        disabled={problem !== null || isDisabled(c, scope, ctx.exprOptions)}
        title={tooltip}
        onClick={onClick}
      >
        {resolveLabel(c.label, ctx.locale)}
      </Button>
      {c.tooltip && (
        <Tooltip title={resolveLabel(c.tooltip, ctx.locale)}
          placement={c.tooltipPosition ?? 'top'}>
          <span className="builder-tooltip-icon" role="img"
            aria-label={resolveLabel(c.tooltip, ctx.locale)}>
            <QuestionCircleOutlined />
          </span>
        </Tooltip>
      )}
      {status ? (
        <Alert
          type={status.type} showIcon message={status.text} closable
          onClose={() => setStatus(null)}
          style={{ marginTop: 8 }}
        />
      ) : null}
      <DisplayDescription component={c} locale={ctx.locale} />
    </div>
  );
}

function successMessage(
  _locale: Locale,
  component: FormComponent,
  actions: FormAction[],
  results: unknown[],
): string | null {
  for (let index = actions.length - 1; index >= 0; index -= 1) {
    const action = actions[index];
    const body: Record<string, unknown> = isRecord(results[index])
      ? results[index] as Record<string, unknown> : {};
    if (action.kind === 'createInstance') {
      const kind = (action.instanceKind ?? component.instanceKind) === 'case'
        ? 'case' : 'process';
      return tr('form.createdInstance', [kind, '']);
    }
    if (action.kind === 'event') {
      return tr('form.publishedEvent', [String(body.eventKey ?? action.eventKey ?? ''), '']);
    }
    if (action.kind === 'service' && component.type === 'serviceButton') {
      return tr('form.serviceCalled');
    }
  }
  return null;
}

/** link: chỉ href an toàn (safeHref); href nguy hiểm/rỗng hiển thị dạng
 *  disabled kèm thông báo, không render anchor bấm được. */
function LinkView(props: { ctx: Ctx; component: FormComponent; scope: Values }) {
  const { ctx, component: c, scope } = props;
  const href = safeHref(resolveExpression(c.href ?? '',
    { ...ctx.pageContext, temp: scope }, scope), scope);
  const label = resolveExpression(resolveLabel(c.label, ctx.locale),
    { ...ctx.pageContext, temp: scope }, scope);
  const disabled = !href || isDisabled(c, scope, ctx.exprOptions);
  return (
    <div>
      {disabled ? (
        <Typography.Text
          type="secondary" tabIndex={c.tabIndex}
          title={href ? undefined : tr('form.noValidHrefConfiguredHttpHttpsMailto')}
        >
          {label}
        </Typography.Text>
      ) : (
        <Typography.Link
          href={href} tabIndex={c.tabIndex}
          title={c.tooltip === undefined
            ? undefined : resolveLabel(c.tooltip, ctx.locale)}
          {...(/^https?:\/\//i.test(href)
            ? { target: '_blank', rel: 'noreferrer' } : {})}
        >
          {label}
        </Typography.Link>
      )}
      <DisplayDescription component={c} locale={ctx.locale} />
    </div>
  );
}

type RenderList = (
  list: FormComponent[], scope: Values,
  prefix?: (string | number)[] | null, disabled?: boolean,
) => React.ReactNode;

function WizardView(props: {
  ctx: Ctx; component: FormComponent; scope: Values;
  prefix: (string | number)[] | null; disabled: boolean;
  renderList: RenderList;
}) {
  const { ctx, component: c, scope } = props;
  const cfg = resolveWizardConfig(c);
  const [step, setStep] = useState(0);
  const [visitedMax, setVisitedMax] = useState(0);
  const [stepErrors, setStepErrors] = useState<string[]>([]);
  const steps = (c.steps ?? []).filter(
    (s) => isSectionVisible(s, scope, ctx.identity.user, ctx.exprOptions));
  if (steps.length === 0) return null;
  const current = Math.min(step, steps.length - 1);
  const stepDisabled = props.disabled
    || isSectionDisabled(steps[current], scope, ctx.exprOptions);
  const goTo = (target: number) => {
    setStepErrors([]);
    setVisitedMax((max) => Math.max(max, target));
    setStep(target);
  };
  const next = async () => {
    if (cfg.validateOnNext && !stepDisabled) {
      const errors = validateWizardStep(
        steps[current].components, scope, ctx.locale, ctx.exprOptions);
      if (errors.length > 0) {
        setStepErrors(errors.map((e) => e.message));
        return;
      }
      try {
        await ctx.form.validateFields(
          fieldNames(steps[current].components, scope, ctx.exprOptions).map(
            (name) => (props.prefix ? [...props.prefix, name] : name)));
      } catch {
        setStepErrors([tr('form.currentStepHasValidationErrors')]);
        return;
      }
    }
    goTo(current + 1);
  };
  return (
    <Card size="small" title={resolveLabel(c.label, ctx.locale)}
      className={componentClassName(c)} style={componentCssStyle(c.style)}>
      <Steps
        current={current} size="small" style={{ marginBottom: 12 }}
        orientation={cfg.orientation}
        onChange={(target) => {
          if (wizardCanJump(target, current, visitedMax, cfg.allowJump)) {
            goTo(target);
          }
        }}
        items={steps.map((s, index) => ({
          title: resolveLabel(s.label, ctx.locale),
          description: s.description
            ? resolveLabel(s.description, ctx.locale) : undefined,
          disabled: !wizardCanJump(index, current, visitedMax, cfg.allowJump)
            && index !== current,
        }))}
      />
      {cfg.showProgress ? (
        <div className="p0e-wizard-progress">
          <span>{tr('element.stepOf', [current + 1, steps.length])}</span>
          <Progress
            percent={Math.round(((current + 1) / steps.length) * 100)}
            size="small" showInfo={false} style={{ flex: 1 }} />
        </div>
      ) : null}
      {stepErrors.length > 0 ? (
        <Alert type="error" showIcon style={{ marginBottom: 12 }}
          message={(
            <ul style={{ margin: 0, paddingLeft: 18 }}>
              {stepErrors.map((message) => <li key={message}>{message}</li>)}
            </ul>
          )} />
      ) : null}
      <div key={current}>{props.renderList(
        steps[current].components, scope, props.prefix, stepDisabled)}</div>
      <Space style={{ marginTop: 12 }}>
        <Button disabled={current === 0} onClick={() => goTo(current - 1)}>
          {cfg.backLabel ? resolveLabel(cfg.backLabel, ctx.locale)
            : tr('common.back')}
        </Button>
        {current < steps.length - 1 ? (
          <Button type="primary" onClick={() => void next()}>
            {cfg.nextLabel ? resolveLabel(cfg.nextLabel, ctx.locale)
              : tr('form.next')}
          </Button>
        ) : null}
      </Space>
    </Card>
  );
}

/** Tab container doanh nghiệp: khóa ổn định, badge biến/lỗi validation,
 *  ẩn theo nhóm quyền, lazy/keep-state, đóng/thêm (editable-card),
 *  tab mặc định + biến active, vị trí/kiểu/cỡ. Overflow và phím mũi
 *  tên do antd Tabs (more dropdown + roving tabindex). */
/** R120 icon tab detail (XAF): cùng allowlist CommandIcon. */
const TAB_ICONS: Record<string, React.ReactNode> = {
  grid: <TableOutlined aria-hidden />,
  card: <CreditCardOutlined aria-hidden />,
  note: <FileOutlined aria-hidden />,
  paperclip: <PaperClipOutlined aria-hidden />,
  calendar: <CalendarOutlined aria-hidden />,
  user: <UserOutlined aria-hidden />,
  file: <FileOutlined aria-hidden />,
  home: <HomeOutlined aria-hidden />,
  settings: <SettingOutlined aria-hidden />,
  search: <SearchOutlined aria-hidden />,
  filter: <FilterOutlined aria-hidden />,
  plus: <PlusOutlined aria-hidden />,
  refresh: <ReloadOutlined aria-hidden />,
  print: <PrinterOutlined aria-hidden />,
  check: <CheckOutlined aria-hidden />,
  close: <CloseOutlined aria-hidden />,
  edit: <EditOutlined aria-hidden />,
  delete: <DeleteOutlined aria-hidden />,
  more: <MoreOutlined aria-hidden />,
  menu: <MenuOutlined aria-hidden />,
  download: <DownloadOutlined aria-hidden />,
  upload: <UploadOutlined aria-hidden />,
};

function TabsView(props: {
  ctx: Ctx; component: FormComponent; scope: Values;
  prefix: (string | number)[] | null; disabled: boolean;
  renderList: RenderList;
}) {
  const { ctx, component: c, scope } = props;
  const config = c.tabConfig ?? {};
  const [closed, setClosed] = useState<string[]>([]);
  const [added, setAdded] = useState<{ key: string; label: string }[]>([]);
  const visible = (c.tabs ?? [])
    .map((tab, index) => ({ tab, key: tabKey(tab, index) }))
    .filter(({ tab, key }) => !closed.includes(key)
      && tabPermitted(tab, ctx.userGroups)
      && isSectionVisible(tab, scope, ctx.identity.user, ctx.exprOptions));
  const allKeys = [
    ...visible.map(({ tab, key }) => ({ key, disabled: tab.disabled })),
    ...added.map((tab) => ({ key: tab.key })),
  ];
  const [active, setActive] = useState<string | undefined>(() =>
    resolveActiveTabKey(allKeys,
      config.activeVariable ? scope[config.activeVariable] : undefined,
      config.defaultTabKey));
  const [visited, setVisited] = useState<string[]>(() => active ? [active] : []);
  const activeKey = allKeys.some((tab) => tab.key === active)
    ? active : resolveActiveTabKey(allKeys, undefined, config.defaultTabKey);
  if (allKeys.length === 0) return null;
  const editable = config.type === 'editable-card';
  const open = (key: string) => {
    setActive(key);
    setVisited((prev) => prev.includes(key) ? prev : [...prev, key]);
    if (config.activeVariable) {
      ctx.setValues((prev) => ({ ...prev, [config.activeVariable as string]: key }));
    }
  };
  const items = [
    ...visible.map(({ tab, key }) => {
      const errors = tabErrorCount(tab, ctx.errors);
      const badge = tabBadge(tab, scope);
      const label = resolveLabel(tab.label, ctx.locale);
      return {
        key,
        disabled: tab.disabled === true,
        closable: editable && (tab.closable ?? config.closable ?? false),
        label: (
          <span>
            {tab.icon ? (
              <span aria-hidden data-tab-icon={tab.icon}
                style={{ marginRight: 6 }}>
                {TAB_ICONS[tab.icon]}
              </span>
            ) : null}
            {label}
            {errors > 0 ? (
              <Badge count={errors} size="small" style={{ marginLeft: 6 }} />
            ) : badge ? (
              <Badge count={badge} size="small" color="var(--ds-primary, #0e7490)"
                style={{ marginLeft: 6 }} />
            ) : null}
          </span>
        ),
        forceRender: config.lazy ? visited.includes(key) || key === activeKey : true,
        destroyInactiveTabPane: config.destroyInactive === true,
        children: props.renderList(tab.components, scope, props.prefix,
          props.disabled || isSectionDisabled(tab, scope, ctx.exprOptions)),
      };
    }),
    ...added.map((tab) => ({
      key: tab.key,
      closable: true,
      label: tab.label,
      forceRender: true,
      destroyInactiveTabPane: config.destroyInactive === true,
      children: null,
    })),
  ];
  return (
    <div className={componentClassName(c, 'flw-styled')}
      style={componentCssStyle(c.style)}>
      <Tabs
        activeKey={activeKey}
        onChange={open}
        type={config.type ?? 'line'}
        tabPosition={config.position ?? 'top'}
        size={config.size ?? 'middle'}
        centered={config.centered === true}
        hideAdd={!editable || config.addable !== true}
        onEdit={(targetKey, action) => {
          if (action === 'add') {
            const key = `tab-moi-${added.length + 1}-${Date.now()}`;
            setAdded((prev) => [...prev, {
              key, label: `${tr('formBuilder.tabSection')} ${allKeys.length + 1}`,
            }]);
            open(key);
          } else if (typeof targetKey === 'string') {
            setAdded((prev) => prev.filter((tab) => tab.key !== targetKey));
            setClosed((prev) => [...prev, targetKey]);
            if (activeKey === targetKey) {
              const next = allKeys.find((tab) => tab.key !== targetKey);
              if (next) open(next.key);
            }
          }
        }}
        items={items}
      />
    </div>
  );
}

function ModalView(props: {
  ctx: Ctx; component: FormComponent; scope: Values;
  prefix: (string | number)[] | null; disabled: boolean;
  renderList: RenderList;
}) {
  const { ctx, component: c, scope } = props;
  const [open, setOpen] = useState(false);
  const [modalErrors, setModalErrors] = useState<string[]>([]);
  const disabled = props.disabled || isDisabled(c, scope, ctx.exprOptions);
  // Submit lỗi ở field trong modal: mở lại để người dùng sửa tại chỗ.
  const innerNames = fieldNames(c.components ?? [], scope, ctx.exprOptions);
  const errorsKey = modalReopenKey(ctx.errors, ctx.submitAttempt);
  useEffect(() => {
    if (errorsTouchFields(ctx.errors, innerNames)) {
      setOpen(true);
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [errorsKey]);
  const save = async () => {
    const errors = validateComponents(c.components ?? [], scope, ctx.locale, ctx.exprOptions);
    let formInvalid = false;
    try {
      await ctx.form.validateFields(innerNames.map(
        (name) => (props.prefix ? [...props.prefix, name] : name)));
    } catch {
      // Rules antd bắt lỗi mà validateComponents không thấy (vd rule
      // chéo chỉ ở tầng field): vẫn giữ modal mở, không đóng lặng lẽ.
      formInvalid = true;
    }
    if (errors.length > 0) {
      setModalErrors(errors.map((e) => e.message));
      return;
    }
    if (formInvalid) {
      setModalErrors([tr('form.currentStepHasValidationErrors')]);
      return;
    }
    setModalErrors([]);
    setOpen(false);
  };
  return (
    <>
      <Button {...antdButtonProps(c)} disabled={disabled}
        className={componentClassName(c)} style={componentCssStyle(c.style)}
        onClick={() => setOpen(true)}>
        {resolveLabel(c.triggerLabel ?? c.label, ctx.locale)}
      </Button>
      <Modal
        open={open} forceRender
        title={resolveLabel(c.label, ctx.locale)}
        onOk={() => void save()} onCancel={() => setOpen(false)}
        okText={tr('common.save')}
        cancelText={tr('common.close')}
      >
        {modalErrors.length > 0 ? (
          <Alert type="error" showIcon style={{ marginBottom: 12 }}
            message={(
              <ul style={{ margin: 0, paddingLeft: 18 }}>
                {modalErrors.map((message) => <li key={message}>{message}</li>)}
              </ul>
            )} />
        ) : null}
        {props.renderList(c.components ?? [], scope, props.prefix, disabled)}
      </Modal>
    </>
  );
}

/**
 * Props nhãn cho antd Form.Item từ contract FieldWrapper.
 * Form.Item là chủ sở hữu duy nhất label/instructions(help)/
 * error trên đường runtime này (còn tiêm value/onChange/rules);
 * không chồng thêm <Field> của src/ui (double label). Nhãn
 * 'hidden' vẫn giữ accessible name qua span sr-only mà antd nối
 * htmlFor; accessibilityText đi cùng instructions trong extra để
 * antd nối aria-describedby xuống control.
 */
function formItemLabelProps(
  resolved: ResolvedFieldWrapper,
  opts: { hideLabel?: boolean } = {},
) {
  const extra = resolved.instructions || resolved.accessibilityText ? (
    <>
      {resolved.instructions}
      {resolved.accessibilityText ? (
        <span className="sr-only">
          {resolved.instructions ? ' ' : ''}
          {resolved.accessibilityText}
        </span>
      ) : null}
    </>
  ) : undefined;
  return {
    label: opts.hideLabel || !resolved.label
      ? undefined
      : resolved.labelPosition === 'hidden'
        ? <span className="sr-only">{resolved.label}</span>
        : resolved.label,
    tooltip: resolved.help ? {
      title: resolved.help,
      placement: resolved.tooltipPosition ?? 'top',
    } : undefined,
    extra,
    labelCol: resolved.labelPosition === 'left' ? { span: 8 } : undefined,
    wrapperCol: resolved.labelPosition === 'left' ? { span: 16 } : undefined,
  };
}

function FieldControl(props: {
  ctx: Ctx; component: FormComponent; disabled: boolean;
  /** R115 đường dẫn tuyệt đối của scope chứa field (dòng grid) để
   *  datasource fill ghi đúng dòng, không ghi biến cấp form. */
  fillPath?: (string | number)[] | null;
  // Form.Item tiêm value/onChange/id vào child trực tiếp: phải forward
  // xuống control thật, nếu không onValuesChange không bao giờ bắn và
  // $temp/visibleWhen/payload đều không thấy giá trị nhập.
  value?: unknown;
  checked?: boolean;
  onChange?: (value: unknown) => void;
  id?: string;
}) {
  const { ctx, component: c } = props;
  const siblingValues = (() => {
    if (!props.fillPath?.length) return ctx.values;
    let node: unknown = ctx.values;
    for (const seg of props.fillPath) {
      node = isRecord(node) || Array.isArray(node)
        ? (node as Record<string, unknown>)[seg as never] : undefined;
    }
    return isRecord(node) ? node as Values : ctx.values;
  })();
  const { options, loaded, onSearch } = datasourceOptions(
    ctx, c, props.value, siblingValues);
  // Đổi trường cha -> options nạp lại: giá trị con không còn trong danh
  // sách mới bị xoá (không nộp giá trị cũ lặng lẽ). Lần nạp đầu giữ
  // nguyên giá trị có sẵn để không mất dữ liệu khi mở form.
  const parentValue = c.lookup?.dependsOn
    ? ctx.values[c.lookup.dependsOn] : undefined;
  const prevParentRef = useRef<unknown>(parentValue);
  const optionsKey = options.map((o) => o.value).join('\u0000');
  useEffect(() => {
    // R124: chỉ xoá giá trị con khi trường cha (dependsOn) thật sự
    // đổi. Trước đây options đổi do search-filter/paging/reorder cũng
    // xoá value đã chọn (mất data cột autocomplete).
    if (!loaded || !c.lookup?.dependsOn
      || !['select', 'radio', 'dataObjectSelect',
        'serviceModelSelect', 'lookup'].includes(c.type)) return;
    if (prevParentRef.current === parentValue) return;
    prevParentRef.current = parentValue;
    const valid = new Set(options.map((o) => o.value));
    if (Array.isArray(props.value)) {
      const kept = props.value.filter((v) => valid.has(String(v)));
      if (kept.length !== props.value.length) props.onChange?.(kept);
    } else if (props.value !== undefined && props.value !== null
      && props.value !== '' && !valid.has(String(props.value))) {
      props.onChange?.(undefined);
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [optionsKey, loaded, parentValue]);
  const placeholder = c.placeholder === undefined
    ? undefined : resolveLabel(c.placeholder, ctx.locale);
  const common = {
    disabled: props.disabled,
    placeholder,
    tabIndex: c.tabIndex,
    style: { width: '100%' } as React.CSSProperties,
    value: props.value as never,
    onChange: props.onChange as never,
    id: props.id,
  };
  const dsFill = effectiveDatasource(c);
  const selectChange = (value: unknown) => {
    props.onChange?.(value);
    const fill = fillWithoutSelf(
      dsFill && dsFill.type !== 'static' ? dsFill.fill : undefined,
      c.variable);
    if (!fill || value == null || Array.isArray(value)) return;
    const chosen = options.find((o) => o.value === String(value));
    if (!chosen?.raw) return;
    const filled: Values = {};
    for (const [target, source] of Object.entries(fill)) {
      if (source in chosen.raw) filled[target] = chosen.raw[source];
    }
    if (Object.keys(filled).length > 0) {
      if (props.fillPath?.length) {
        // Trong dòng grid: ghi từng ô theo đường dẫn dòng và cập nhật
        // state lồng tương ứng (computed thành tiền tính lại từ đây).
        for (const [target, value] of Object.entries(filled)) {
          ctx.form.setFieldValue([...props.fillPath, target], value);
        }
        ctx.setValues((prev) => {
          const clone = JSON.parse(JSON.stringify(prev)) as Values;
          let node: Record<string, unknown> = clone;
          for (const seg of props.fillPath!.slice(0, -1)) {
            node = node[seg] as Record<string, unknown>;
          }
          const last = props.fillPath![props.fillPath!.length - 1];
          node[last] = { ...(node[last] as Values), ...filled };
          return clone;
        });
      } else {
        ctx.form.setFieldsValue(filled);
        ctx.setValues((prev) => ({ ...prev, ...filled }));
      }
    }
  };
  // R47 sự kiện select kiểu Appsmith onDropdownOpen/onFilterUpdate.
  const runEventActions = (actions: FormAction[] | undefined) => {
    if (!actions?.length) return;
    void ctx.runActions(c, actions).then((result) => {
      if (!result.ok && result.error) {
        ctx.handlers?.onApiError?.(result.error);
      }
    });
  };
  const handleSearch = (query: string) => {
    onSearch(query);
    runEventActions(c.onSearch);
  };
  // R116 lookup grid kiểu DevExpress/Telerik: dropdown là listview/
  // grid nhiều cột có header, cột liền kề phân cách dọc, hàng đang
  // chọn/hover nổi rõ; gõ từng ký tự lọc lại phía server.
  const lookupColumns = dsFill && dsFill.type !== 'static'
    ? dsFill.displayColumns : undefined;
  // R125 placement popup cấu hình designer: auto lật theo mép
  // viewport tính từ anchor cell khi focus, width clamp viewport
  // để popup không lệch ra ngoài container cha/màn hình.
  const [popupPlacement, setPopupPlacement] = useState<
    'bottomLeft' | 'bottomRight' | 'topLeft' | 'topRight'>('bottomLeft');
  const popupWidth = lookupColumns
    ? resolvePopupWidth(
      dsFill && dsFill.type !== 'static' ? dsFill.popupWidth : undefined,
      lookupColumns.reduce((sum, col) => sum + (col.width ?? 140), 0),
      typeof window !== 'undefined' ? window.innerWidth : 1440)
    : undefined;
  const updatePopupPlacement = (event: React.FocusEvent) => {
    const anchor = (event.target as HTMLElement)
      .closest('.ant-select')?.getBoundingClientRect();
    if (!anchor || !popupWidth) return;
    setPopupPlacement(resolvePopupPlacement(
      dsFill && dsFill.type !== 'static'
        ? dsFill.popupPlacement : undefined,
      anchor, popupWidth,
      { width: window.innerWidth, height: window.innerHeight }));
  };
  const lookupGrid = lookupColumns && lookupColumns.length > 1
    ? {
      popupMatchSelectWidth: false as const,
      classNames: { popup: { root: 'flw-lookup-grid-popup' } },
      placement: popupPlacement,
      styles: { popup: { root: { width: popupWidth } } },
      listHeight: 288,
      dropdownRender: (menu: React.ReactNode) => (
        <div data-lookup-grid={c.variable ?? c.id}
          style={{ overflow: 'auto', maxHeight: 340,
            scrollbarGutter: 'stable' }}>
          <style>{`.flw-lookup-grid-popup .ant-select-item{padding:0;border-radius:0}
            .flw-lookup-grid-popup .ant-select-item-option-active{background:#e6f4f1;box-shadow:inset 0 0 0 2px #0f766e}
            .flw-lookup-grid-popup .ant-select-item-option-selected{background:#ccfbf1;font-weight:600}
            .flw-lookup-grid-popup [data-lookup-grid]::-webkit-scrollbar{width:10px;height:10px}
            .flw-lookup-grid-popup [data-lookup-grid]::-webkit-scrollbar-thumb{background:#c4cdd1;border-radius:5px;border:2px solid #fff}
            .flw-lookup-grid-popup [data-lookup-grid]::-webkit-scrollbar-track{background:#f0f2f3}
            .flw-lookup-grid-popup .rc-virtual-list-holder{overflow-y:auto!important}
            .flw-lookup-grid-popup .rc-virtual-list-holder::-webkit-scrollbar{width:10px}
            .flw-lookup-grid-popup .rc-virtual-list-holder::-webkit-scrollbar-thumb{background:#c4cdd1;border-radius:5px}`}</style>
          <div style={{ minWidth: lookupColumns
            .reduce((sum, col) => sum + (col.width ?? 140), 0) }}>
          <div style={{ display: 'grid',
            gridTemplateColumns: lookupColumns
              .map((col) => `${col.width ?? 140}px`).join(' '),
            background: '#f5f5f5', borderBottom: '1px solid #d9d9d9',
            fontSize: 11, fontWeight: 600, color: '#595959',
            textTransform: 'uppercase', letterSpacing: 0.3 }}>
            {lookupColumns.map((col) => (
              <span key={col.field} style={{ padding: '6px 10px',
                textAlign: col.align ?? 'left',
                borderRight: '1px solid #e8e8e8' }}>
                {resolveLabel(col.label, ctx.locale)}
              </span>
            ))}
          </div>
          {menu}
          </div>
        </div>
      ),
      optionRender: (option: { data?: DatasourceOption }) => {
        const raw = option.data?.raw ?? {};
        return (
          <span style={{ display: 'grid',
            gridTemplateColumns: lookupColumns
              .map((col) => `${col.width ?? 140}px`).join(' ') }}>
            {lookupColumns.map((col) => (
              <span key={col.field} style={{ padding: '6px 10px',
                textAlign: col.align ?? 'left', overflow: 'hidden',
                textOverflow: 'ellipsis', whiteSpace: 'nowrap',
                borderRight: '1px solid #f0f0f0',
                fontVariantNumeric: 'tabular-nums' }}>
                {typeof raw[col.field] === 'number'
                  ? (raw[col.field] as number).toLocaleString(
                    ctx.locale === 'vi' ? 'vi-VN' : 'en-US')
                  : String(raw[col.field] ?? '')}
              </span>
            ))}
          </span>
        );
      },
    } : {};
  const showEnumBadge = (dsFill && 'showBadge' in dsFill
    && dsFill.showBadge)
    || options.some((o) => o.badge);
  const enumBadgeRender = showEnumBadge && !lookupColumns?.length
    ? {
      optionRender: (option: { data?: DatasourceOption;
        label?: React.ReactNode }) => (
        <EnumBadge label={String(option.data?.label
          ?? option.label ?? '')} badge={option.data?.badge} />
      ),
      labelRender: (props: { label?: React.ReactNode;
        value?: unknown }) => {
        const chosen = options.find(
          (o) => o.value === String(props.value ?? ''));
        return chosen?.badge
          ? <EnumBadge label={chosen.label} badge={chosen.badge} />
          : <>{props.label}</>;
      },
    } : {};
  const selectProps = {
    showSearch: true, allowClear: true, filterOption: false,
    onSearch: handleSearch, options, loading: !loaded,
    onChange: selectChange, ...enumBadgeRender, ...lookupGrid,
    onFocus: updatePopupPlacement,
    onDropdownVisibleChange: (open: boolean) => {
      if (open) runEventActions(c.onOpen);
    },
    onKeyDown: (event: React.KeyboardEvent) => {
      // Esc chỉ đóng dropdown, không đóng drawer/modal chứa form.
      if (event.key === 'Escape') event.stopPropagation();
      // ↑/↓/Enter/Esc: Ant Select native chọn dòng; ←/→ cuộn
      // ngang popup grid xem cột khác khi dropdown đang mở.
      if (!lookupGrid || !['ArrowLeft', 'ArrowRight'].includes(event.key)) return;
      const popup = [...document.querySelectorAll<HTMLElement>(
        '.flw-lookup-grid-popup [data-lookup-grid]')]
        .filter((el) => el.getBoundingClientRect().height > 0 && getComputedStyle(el).visibility !== 'hidden').at(-1);
      if (!popup) return;
      event.preventDefault();
      popup.scrollBy({
        left: event.key === 'ArrowRight' ? 140 : -140,
        behavior: 'smooth',
      });
    },
  };
  // R45 preset trên primitive: cấu hình quyết định render, không
  // cần type riêng (text+masked/secret, number+currency,
  // date+dateRange). R47 thêm select+lookup/tagbox/treeSelect.
  // Type cũ currency/masked/lookup/... vẫn đi đường cũ.
  if ((c.type === 'text' && c.masked)
    || (c.type === 'number' && c.currency)
    || (c.type === 'date' && c.dateRange)
    || (c.type === 'select' && !lookupColumns?.length
      && ['lookup', 'tagbox', 'treeSelect']
        .includes(effectiveComponentType(c)))) {
    const shim = { ...c, type: (c.type === 'select'
      ? effectiveComponentType(c)
      : c.masked ? 'masked'
        : c.currency ? 'currency' : 'dateRange') as typeof c.type };
    return (
      <Suspense fallback={<Input disabled placeholder={placeholder} />}>
        <P0ElementField component={shim} locale={ctx.locale}
          disabled={props.disabled} placeholder={placeholder}
          value={props.value}
          onChange={effectiveComponentType(c) === 'lookup'
            ? selectChange : props.onChange}
          options={options} loaded={loaded} onSearch={handleSearch}
          siblingValues={ctx.values} identity={ctx.identity}
          onSiblingChange={(filled) => {
            if (props.fillPath?.length) {
              for (const [target, value] of Object.entries(filled)) {
                ctx.form.setFieldValue([...props.fillPath, target], value);
              }
            } else ctx.form.setFieldsValue(filled);
            ctx.setValues((prev) => ({ ...prev, ...filled }));
          }} />
      </Suspense>
    );
  }
  switch (c.type) {
    case 'text':
      if (c.textConfig?.multiline) {
        return (
          <Input.TextArea {...common}
            rows={c.textConfig.rows ?? 4}
            autoSize={c.textConfig.autoGrow
              ? { minRows: c.textConfig.rows ?? 4, maxRows: 12 }
              : false}
            showCount={Boolean(c.textConfig.showCount)}
            maxLength={c.textConfig.maxLength}
            onPressEnter={c.textConfig.enterSubmits
              ? (event) => {
                  if (!event.shiftKey) event.preventDefault();
                } : undefined} />
        );
      }
      return c.secret
        ? <Input.Password {...common} />
        : <Input {...common} />;
    case 'password': return <Input.Password {...common} />;
    case 'textarea':
      return (
        <Input.TextArea {...common} rows={c.textConfig?.rows ?? 3}
          autoSize={c.textConfig?.autoGrow
            ? { minRows: c.textConfig.rows ?? 3, maxRows: 12 } : false}
          showCount={Boolean(c.textConfig?.showCount)}
          maxLength={c.textConfig?.maxLength} />
      );
    case 'number': {
      const bounds = numericBounds(c);
      // R138 kind/decimals/rounding từ properties cột/component:
      // integer ép 0 thập phân, currency/percent hậu tố, làm tròn
      // theo mode khi rời ô (antd precision + roundNumeric).
      const numeric = resolveNumericConfig(c.numberConfig, undefined,
        c.percent ? 'percent' : undefined);
      const configured = Boolean(c.numberConfig || c.percent);
      return (
        <InputNumber {...common} min={bounds.min} max={bounds.max}
          data-numeric-kind={numeric.kind}
          precision={configured ? numeric.decimals : undefined}
          step={configured ? numericStep(c.numberConfig) : undefined}
          // Editor không nhóm nghìn (tránh nhảy cursor khi gõ như
          // Syncfusion numericedit); lưới đọc mới format đầy đủ.
          formatter={configured ? (v) => {
            if (v == null) return '';
            const num = Number(v);
            if (Number.isNaN(num)) return String(v);
            const text = roundNumeric(num, numeric.decimals,
              numeric.rounding).toFixed(numeric.decimals);
            const localized = ctx.locale === 'vi'
              ? text.replace('.', ',') : text;
            return numeric.kind === 'percent' ? `${localized}%`
              : numeric.kind === 'currency'
                ? `${localized} ${numeric.currencyCode === 'VND'
                  ? '₫' : numeric.currencyCode}` : localized;
          } : undefined}
          parser={configured ? (v) => {
            const raw = String(v ?? '').replace(/[^\d,.\-]/g, '');
            // vi: "1.234,56" chấm=nghìn phẩy=thập phân; gõ
            // "2.7"/"45000.567" một chấm duy nhất = thập phân.
            const normalized = ctx.locale === 'vi'
              ? raw.includes(',')
                ? raw.replace(/\./g, '').replace(',', '.')
                : (raw.match(/\./g) ?? []).length > 1
                  ? raw.replace(/\./g, '') : raw
              : raw.replace(/,/g, '');
            const num = Number(normalized);
            return (Number.isNaN(num) ? null
              : roundNumeric(num, numeric.decimals,
                numeric.rounding)) as never;
          } : undefined} />
      );
    }
    case 'date':
      return (
        <DateField
          disabled={props.disabled}
          placeholder={placeholder}
          config={c.dateConfig}
          value={props.value as string | undefined}
          onChange={props.onChange as never}
        />
      );
    case 'select':
      return c.multiple
        ? <Select {...common} {...selectProps} mode="multiple" />
        : <Select {...common} {...selectProps} />;
    case 'multiSelect':
      return <Select {...common} {...selectProps} mode="multiple" />;
    case 'radio':
      // Nhiều option: Select có search thay vì render toàn bộ radio.
      return options.length > 12
        ? <Select {...common} {...selectProps} placeholder={tr('form.search')} />
        : <Radio.Group id={props.id} aria-label={resolveLabel(c.label, ctx.locale)} options={options} disabled={props.disabled} value={props.value as never} onChange={props.onChange as never} />;
    case 'checkboxGroup':
      return options.length > 12
        ? <Select {...common} {...selectProps} mode="multiple" placeholder={tr('form.search')} />
        // Checkbox.Group không nhận id: div bọc mang id để label
        // của Form.Item nối đúng + role group cho screen reader.
        : (
          <div id={props.id} role="group" aria-label={resolveLabel(c.label, ctx.locale)}>
            <Checkbox.Group options={options} disabled={props.disabled} value={props.value as never} onChange={props.onChange as never} />
          </div>
        );
    case 'checkbox':
      return (
        <Checkbox disabled={props.disabled} checked={Boolean(props.checked ?? props.value)} onChange={(e) => props.onChange?.(e.target.checked)}>
          {!c.labelPosition ? resolveLabel(c.label, ctx.locale) : null}
        </Checkbox>
      );
    case 'switch':
      return !c.labelPosition ? (
        <span style={{ display: 'inline-flex', alignItems: 'center', gap: 8 }}>
          <Switch disabled={props.disabled} aria-label={resolveLabel(c.label, ctx.locale)} title={resolveLabel(c.label, ctx.locale)} checked={Boolean(props.checked ?? props.value)} onChange={(v) => props.onChange?.(v)} />
          <span>{resolveLabel(c.label, ctx.locale)}</span>
        </span>
      ) : <Switch disabled={props.disabled} aria-label={resolveLabel(c.label, ctx.locale)} title={resolveLabel(c.label, ctx.locale)} checked={Boolean(props.checked ?? props.value)} onChange={(v) => props.onChange?.(v)} />;
    case 'slider':
      // R53: rating serialize thành slider + rating{} khi deploy
      // (backend chưa nhận type rating); runtime render sao.
      if (c.rating) {
        return (
          <span style={{ display: 'inline-flex', alignItems: 'center', gap: 8 }}>
            <Rate disabled={props.disabled}
              count={c.rating.max ?? 5}
              allowHalf={Boolean(c.rating.allowHalf)}
              value={Number(props.value ?? 0) || 0}
              onChange={(v) => props.onChange?.(v)} />
            {c.rating.showValue ? (
              <Typography.Text>{Number(props.value ?? 0) || 0}/{
                c.rating.max ?? 5}</Typography.Text>) : null}
          </span>
        );
      }
      return (
        <Slider
          disabled={props.disabled} value={props.value as number | undefined}
          onChange={(v) => props.onChange?.(v)}
          min={c.min ?? 0} max={c.max ?? 100}
          step={c.step ?? 1} tooltip={{ open: true }}
        />
      );
    case 'rating':
      return (
        <span style={{ display: 'inline-flex', alignItems: 'center', gap: 8 }}>
          <Rate disabled={props.disabled}
            count={c.rating?.max ?? 5}
            allowHalf={Boolean(c.rating?.allowHalf)}
            value={Number(props.value ?? 0) || 0}
            onChange={(v) => props.onChange?.(v)} />
          {c.rating?.showValue ? (
            <Typography.Text>{Number(props.value ?? 0) || 0}/{
              c.rating?.max ?? 5}</Typography.Text>) : null}
        </span>
      );
    case 'file':
      return <FileField ctx={ctx} component={c} disabled={props.disabled} value={props.value} onChange={props.onChange} />;
    case 'userPicker':
      return <PickerField ctx={ctx} kind={c.pickerKind ?? 'userGroup'} assignmentTarget={c.assignmentTarget} disabled={props.disabled} tabIndex={c.tabIndex} value={props.value as never} onChange={props.onChange as never} />;
    case 'person':
      // Một user duy nhất; Select hiển thị nhãn của user đã chọn.
      return <PickerField ctx={ctx} kind="user" assignmentTarget={c.assignmentTarget} disabled={props.disabled} tabIndex={c.tabIndex} value={props.value as never} onChange={props.onChange as never} />;
    case 'dataObjectSelect':
    case 'serviceModelSelect':
      return <Select {...common} {...selectProps} />;
    case 'groupOfPeople':
      return <PickerField ctx={ctx} kind="group" multiple assignmentTarget={c.assignmentTarget} disabled={props.disabled} tabIndex={c.tabIndex} value={props.value as never} onChange={props.onChange as never} />;
    case 'lookup':
    case 'tagbox':
    case 'treeSelect':
    case 'masked':
    case 'currency':
    case 'dateRange':
      return (
        <Suspense fallback={<Input disabled placeholder={placeholder} />}>
          <P0ElementField
            component={c}
            locale={ctx.locale}
            disabled={props.disabled}
            placeholder={placeholder}
            value={props.value}
            onChange={effectiveComponentType(c) === 'lookup'
              ? selectChange : props.onChange}
            options={options}
            loaded={loaded}
            onSearch={onSearch}
            siblingValues={ctx.values}
            identity={ctx.identity}
            onSiblingChange={(filled) => {
              ctx.form.setFieldsValue(filled);
              ctx.setValues((prev) => ({ ...prev, ...filled }));
            }}
          />
        </Suspense>
      );
    case 'savedView':
    case 'approvalChecklist':
    case 'importWizard':
      return (
        <Suspense fallback={<Input disabled placeholder={placeholder} />}>
          <P1WorkflowField component={c} locale={ctx.locale}
            disabled={props.disabled} value={props.value}
            onChange={props.onChange} />
        </Suspense>
      );
    case 'cardList':
    case 'smartInput':
    case 'barcode':
    case 'mapPicker':
    case 'unitDuration':
    case 'codeEditor':
      return (
        <Suspense fallback={<Input disabled placeholder={placeholder} />}>
          <P1bElementField
            component={c}
            locale={ctx.locale}
            disabled={props.disabled}
            placeholder={placeholder}
            value={props.value}
            onChange={props.onChange}
            options={options}
          />
        </Suspense>
      );
    case 'navigationBar':
    case 'mediaViewer':
    case 'operationsPanel':
    case 'commandBar':
      return (
        <Suspense fallback={<Spin />}>
          <P1SupplementField component={c} locale={ctx.locale}
            disabled={props.disabled} value={props.value}
            values={ctx.values} identity={ctx.identity}
            userGroups={ctx.userGroups}
            onSiblingChange={(patch) => {
              ctx.form.setFieldsValue(patch);
              ctx.setValues((prev) => ({ ...prev, ...patch }));
            }}
            onRunActions={(actions) => {
              void ctx.runActions(c, actions);
            }}
            onChange={props.onChange} />
        </Suspense>
      );
    case 'chatThread':
      return (
        <Suspense fallback={<Spin />}>
          <ChatThreadField
            component={c} locale={ctx.locale} disabled={props.disabled}
            placeholder={placeholder} value={props.value}
            onChange={props.onChange}
            currentUser={{ id: ctx.identity.user, name: ctx.identity.user }}
          />
        </Suspense>
      );
    case 'richText':
      return (
        <Suspense fallback={<Input.TextArea disabled rows={4} />}>
          <RichTextEditor component={c} disabled={props.disabled}
            value={props.value as string | undefined}
            onChange={props.onChange as never} locale={ctx.locale}
            placeholder={placeholder} id={props.id} />
        </Suspense>
      );
    case 'queryBuilder':
      return (
        <Suspense fallback={<Input.TextArea disabled rows={3} />}>
          <QueryBuilderField component={c} disabled={props.disabled}
            value={props.value} onChange={props.onChange as never}
            locale={ctx.locale} id={props.id} />
        </Suspense>
      );
    case 'signature':
      return <SignatureField disabled={props.disabled} locale={ctx.locale} value={props.value as string | undefined} onChange={props.onChange as never} />;
    default: return <Input {...common} />;
  }
}

/** DatePicker cần value dayjs nhưng biến form là chuỗi ISO: bọc
 *  chuyển đổi. R138 format hiển thị/nhập theo properties cột
 *  (mặc định dd/MM/yyyy), icon lịch cuối ô, click mở calendar;
 *  giá trị lưu vẫn YYYY-MM-DD (showTime thêm THH:mm). */
function DateField(props: {
  value?: string; onChange?: (v: string | undefined) => void;
  disabled: boolean; placeholder?: string;
  config?: DateColumnConfig;
}) {
  const showTime = Boolean(props.config?.showTime);
  return (
    <DatePicker
      style={{ width: '100%' }}
      format={antdDateFormat(props.config)}
      showTime={showTime ? { format: 'HH:mm' } : false}
      disabled={props.disabled}
      placeholder={props.placeholder}
      data-date-format={antdDateFormat(props.config)}
      value={props.value ? dayjs(props.value) : null}
      onChange={(date) => props.onChange?.(date
        ? date.format(showTime ? 'YYYY-MM-DDTHH:mm' : 'YYYY-MM-DD')
        : undefined)}
    />
  );
}

/** R61 matrix nhập liệu: bảng hàng cố định × cột, payload mảng dòng
 * [{row, <cột>: giá trị}] khớp subform repeat backend validate. */
function MatrixField(props: {
  ctx: Ctx; component: FormComponent; scope: Values;
  namePath: (string | number)[] | null; disabled: boolean;
}) {
  const { ctx, component: c, scope } = props;
  const cfg = c.matrixConfig;
  if (!cfg || !c.variable) return null;
  const raw = Array.isArray(scope[c.variable])
    ? scope[c.variable] as Record<string, unknown>[] : [];
  const byKey = new Map(raw.map((r) => [String(r?.row ?? ''), r]));
  const rows = cfg.rows.map((row) => ({ row: row.key, ...(byKey.get(row.key) ?? {}) }));
  const update = (rowKey: string, colKey: string, value: unknown) => {
    const next = rows.map((r) => r.row === rowKey
      ? { ...r, [colKey]: value } : r);
    const path = props.namePath ? [...props.namePath, c.variable!] : [c.variable!];
    ctx.form.setFieldValue(path as never, next as never);
    if (!props.namePath) {
      ctx.setValues((prev) => ({ ...prev, [c.variable!]: next }));
    }
  };
  const label = resolveLabel(c.label, ctx.locale);
  return (
    <div data-testid="matrix-field" className="matrix-field">
      <Typography.Text strong>{label}
        {c.required ? <span style={{ color: 'var(--ds-danger)' }}> *</span> : null}
      </Typography.Text>
      <table className="matrix-table">
        <thead><tr><th aria-label="Hàng" />
          {cfg.columns.map((col) => (
            <th key={col.key}>{resolveLabel(col.label, ctx.locale)}
              {col.required ? ' *' : ''}</th>))}
        </tr></thead>
        <tbody>
          {cfg.rows.map((row) => {
            const cells = byKey.get(row.key) ?? {};
            return (
              <tr key={row.key}>
                <th scope="row">{resolveLabel(row.label, ctx.locale)}</th>
                {cfg.columns.map((col) => {
                  const v = cells[col.key];
                  const aria = `${resolveLabel(row.label, ctx.locale)} - ${resolveLabel(col.label, ctx.locale)}`;
                  let control: React.ReactNode;
                  if (col.cellType === 'radio') {
                    control = (
                      <Radio.Group aria-label={aria} disabled={props.disabled}
                        value={(v as string) ?? undefined}
                        onChange={(e) => update(row.key, col.key, e.target.value)}
                        options={(col.options ?? []).map((o) => ({
                          label: resolveLabel(o.label, ctx.locale), value: o.value }))} />
                    );
                  } else if (col.cellType === 'checkbox') {
                    control = <Checkbox aria-label={aria} disabled={props.disabled}
                      checked={Boolean(v)}
                      onChange={(e) => update(row.key, col.key, e.target.checked)} />;
                  } else if (col.cellType === 'number') {
                    control = <InputNumber aria-label={aria} disabled={props.disabled}
                      value={typeof v === 'number' ? v : undefined}
                      onChange={(n) => update(row.key, col.key, n ?? undefined)} />;
                  } else if (col.cellType === 'select') {
                    control = <Select aria-label={aria} disabled={props.disabled}
                      style={{ minWidth: 140 }} allowClear
                      value={(v as string) ?? undefined}
                      onChange={(n) => update(row.key, col.key, n)}
                      options={(col.options ?? []).map((o) => ({
                        label: resolveLabel(o.label, ctx.locale), value: o.value }))} />;
                  } else {
                    control = <Input aria-label={aria} disabled={props.disabled}
                      value={typeof v === 'string' ? v : ''}
                      onChange={(e) => update(row.key, col.key, e.target.value)} />;
                  }
                  return <td key={col.key}>{control}</td>;
                })}
              </tr>
            );
          })}
        </tbody>
      </table>
      {ctx.errors.filter((e) => e.name === c.variable
        || e.name.startsWith(`${c.variable}.`)
        || e.name.startsWith(`${c.variable}[`)).map((e) => (
        <Alert key={e.name} type="error" showIcon
          message={e.errors[0]} />))}
    </div>
  );
}

function renderComponent(
  ctx: Ctx,
  c: FormComponent,
  scope: Values,
  // Prefix đường dẫn antd của scope hiện tại (null = cấp form phẳng;
  // trong subform là [rows, index]...) để container lồng bind đúng dòng.
  namePath: (string | number)[] | null,
  inheritedDisabled = false,
  fillPath?: (string | number)[] | null,
): React.ReactNode {
  if (!isVisible(c, scope, ctx.identity.user, ctx.exprOptions)) return null;
  // R54: plugin render ở runtime/preview như canvas designer —
  // model = props + dữ liệu scope lọc theo dataPermissions,
  // event plugin gán payload vào biến host qua setValues.
  if (c.pluginRef) {
    const plugin = findPlugin(c.pluginRef.pluginId);
    if (!plugin) {
      return (
        <div role="alert" data-plugin-error={c.pluginRef.pluginId}>
          Plugin không tồn tại: {c.pluginRef.pluginId}
        </div>
      );
    }
    return (
      <PluginFrame plugin={plugin} props={c.pluginRef.props ?? {}}
        data={scope}
        onEvent={(detail) => {
          const patch = Object.fromEntries(
            Object.entries(detail.payload ?? {})
              .filter(([key]) => /^[A-Za-z_$][A-Za-z0-9_$]*$/.test(key)));
          if (Object.keys(patch).length) {
            ctx.form.setFieldsValue(patch);
            ctx.setValues((prev) => ({ ...prev, ...patch }));
          }
        }} />
    );
  }
  // R47: control gốc + cấu hình variant render như variant cũ
  // (datatable truy vấn/máy chủ/Data Object/service, chart gọn,
  // panel bên). Select variant xử lý ở FieldControl.
  if (['datatable', 'chart', 'panel', 'textDisplay', 'button']
    .includes(c.type)) {
    const effective = effectiveComponentType(c);
    if (effective !== c.type) {
      return renderComponent(ctx, { ...c, type: effective }, scope,
        namePath, inheritedDisabled);
    }
  }
  if (c.type === 'matrix' || (c.type === 'subform' && c.matrixConfig)) {
    return <MatrixField ctx={ctx} component={c} scope={scope}
      namePath={namePath}
      disabled={inheritedDisabled || isDisabled(c, scope, ctx.exprOptions)} />;
  }
  if (c.type === 'dynamicPanel') {
    return renderComponent(ctx,
      { ...c, type: 'subform', repeat: true }, scope, namePath,
      inheritedDisabled);
  }
  // Lát B: permissionGroups trên element dữ liệu/layout ẩn ở runtime;
  // backend vẫn chặn khi nộp/truy vấn (fail-closed).
  if (['gridData', 'propertyGrid', 'splitter', 'masterDetail',
    'miniChart', 'orgChart', 'a11yToolbar', 'documentGallery',
    'allocationPanel']
    .includes(c.type)
    && !hasElementPermission(c.permissionGroups, ctx.userGroups)) {
    return null;
  }
  // P1 cụm A: permissionGroups ẩn hẳn mọi type; backend chặn nộp.
  if (P1_WORKFLOW_TYPE_SET.has(c.type)
    && !hasElementPermission(c.permissionGroups, ctx.userGroups)) {
    return null;
  }
  if (P1_SUPPLEMENT_TYPE_SET.has(c.type)
    && !hasElementPermission(c.permissionGroups, ctx.userGroups)) {
    return null;
  }
  if ((c.type === 'richText' || c.type === 'queryBuilder'
    || c.type === 'wizard') && !hasButtonPermission(c, ctx.userGroups)) {
    return null;
  }
  const label = resolveExpression(resolveLabel(c.label, ctx.locale),
    { ...ctx.pageContext, temp: scope }, scope);
  const disabledHere = inheritedDisabled || isDisabled(c, scope, ctx.exprOptions);
  const renderList: RenderList = (
    list, childScope, prefix = namePath, disabled = disabledHere,
  ) => (
    <Row gutter={[16, 4]}>
      {list.map((child) => (
        <Col
          key={child.id}
          xs={24}
          md={layoutSpan(child) * 2}
          offset={0}
          style={{
            ...(layoutOffset(child) > 0
              ? { marginLeft: `${(layoutOffset(child) / 12) * 100}%` }
              : {}),
            ...(child.type === 'sidePanel'
              || child.type === 'navigationBar'
              || child.type === 'commandBar'
              ? { display: 'flex', flexDirection: 'column' as const,
                minHeight: 0, minWidth: 0 } : {}),
          }}
        >
          {renderComponent(ctx, child, childScope, prefix, disabled)}
        </Col>
      ))}
    </Row>
  );

  // Event field-first: onBlur/onFocus/onClick chạy cùng chuỗi
  // FormAction như onChange/actions; wrapper ngoài Form.Item để
  // không phá injection value/onChange của antd.
  const withEvents = (node: React.ReactNode): React.ReactNode => {
    if (!c.onBlur?.length && !c.onFocus?.length && !c.onClick?.length) {
      return node;
    }
    const run = (actions: FormAction[] | undefined) => {
      if (!actions?.length || disabledHere) return;
      void ctx.runActions(c, actions).then((result) => {
        if (!result.ok && result.error) {
          ctx.handlers?.onApiError?.(result.error);
        }
      });
    };
    return (
      <div onBlur={() => run(c.onBlur)} onFocus={() => run(c.onFocus)}
        onClick={() => run(c.onClick)}>
        {node}
      </div>
    );
  };
  // Binding bản ghi trên element bảng/chi tiết hiện có thay mặt
  // hiển thị của element đó; nút/link mở drawer; element record
  // luôn render mặt bản ghi (chưa gắn thì trạng thái trống).
  if (c.type === 'record'
    || (c.recordBinding && supportsRecordBinding(c.type))) {
    // Nút hành động bản ghi hiện trực tiếp cạnh chi tiết/bảng để
    // chọn dòng xong bấm duyệt ngay; nút/link mặt khác (in, Excel,
    // danh sách) mở drawer như cũ.
    if ((c.type === 'button' || c.type === 'link')
      && c.recordBinding?.view !== 'action') {
      return withEvents(
        <RecordBindingTrigger identity={ctx.identity} component={c}
          values={scope} locale={ctx.locale} disabled={disabledHere}
          reloadKey={ctx.reloadKeys[c.id] ?? 0}
          callbacks={ctx.recordCallbacks} />);
    }
    return withEvents(
      <div className={componentClassName(c, 'flw-styled')}
        style={componentCssStyle(c.style)}>
        <RecordBindingView identity={ctx.identity} component={c}
          values={scope} locale={ctx.locale} disabled={disabledHere}
          reloadKey={ctx.reloadKeys[c.id] ?? 0}
          callbacks={ctx.recordCallbacks} />
      </div>);
  }

  switch (c.type) {
    case 'calculated': {
      const raw = c.variable ? scope[c.variable] : undefined;
      const text = raw === undefined || raw === null ? '—'
        : formatDisplayValue(raw);
      return withEvents((
        <Form.Item
          {...formItemLabelProps(resolveFieldWrapper(c, ctx.locale, {
            disabled: true,
          }))}
          name={c.variable
            ? (namePath ? [...namePath, c.variable] : c.variable)
            : undefined}
        >
          <Input readOnly value={text} aria-label={label} />
        </Form.Item>
      ));
    }
    case 'heading':
      // Cấp ngữ nghĩa h1-h6 tách khỏi cỡ chữ; definition cũ không
      // khai headingLevel giữ nguyên hình cũ (cấp 4, cỡ lg).
      return (
        <div className={componentClassName(c)}
          style={{ margin: '8px 0', ...componentCssStyle(c.style) }}>
          <Heading
            level={headingLevelOf(c)}
            size={c.headingLevel === undefined ? 'lg' : undefined}
            accessibilityText={resolveFieldWrapper(c, ctx.locale)
              .accessibilityText}
          >
            {label}
          </Heading>
        </div>
      );
    case 'label':
      return (
        <Typography.Paragraph className={componentClassName(c)}
          style={componentCssStyle(c.style)}>{label}</Typography.Paragraph>
      );
    case 'divider':
      return <Divider>{label || undefined}</Divider>;
    case 'blankSpace':
      return <div aria-hidden="true"
        style={{ height: clampHeight(c.height, 24) }} />;
    case 'image': {
      const src = safeImageSrc(resolveDisplayText(c.src ?? '', scope, ctx.exprOptions));
      if (!src) {
        return <Empty image={Empty.PRESENTED_IMAGE_SIMPLE}
          description={label || tr('form.noImages')} />;
      }
      return (
        <Image src={src} alt={label}
          fallback={'data:image/svg+xml;utf8,'
            + '%3Csvg xmlns=%22http://www.w3.org/2000/svg%22 width=%22320%22'
            + ' height=%22120%22%3E%3Crect width=%22320%22 height=%22120%22'
            + ' fill=%22%23e5e7eb%22/%3E%3C/svg%3E'}
          wrapperStyle={{ display: 'block', maxWidth: '100%' }}
          style={{
            width: 'auto', maxWidth: '100%', height: 'auto',
            display: 'block',
            ...(c.height ? { maxHeight: clampHeight(c.height, 240) } : {}),
          }} />
      );
    }
    case 'badge': {
      // Trạng thái không chỉ bằng màu: icon hình dạng theo tone +
      // chữ tone cho screen reader + nội dung nhìn thấy.
      const tone = statusToneOf(c.level);
      return (
        <Space>
          {label && c.text ? <Typography.Text>{label}</Typography.Text> : null}
          <span className={componentClassName(c)}
            style={componentCssStyle(c.style)}>
            <StatusText tone={tone} toneLabel={tr(`field.tone_${tone}` as never)}>
              {resolveExpression(resolveLabel(c.text ?? c.label, ctx.locale), { ...ctx.pageContext, temp: scope }, scope)}
            </StatusText>
          </span>
        </Space>
      );
    }
    case 'progress': {
      const raw = c.variable ? scope[c.variable] : c.value;
      const percent = Math.max(0, Math.min(100, Number(raw ?? 0) || 0));
      return (
        <div>
          {label ? <Typography.Text>{label}</Typography.Text> : null}
          <Progress percent={percent} strokeColor={DS_TOKENS.color.primary}
            aria-label={label || undefined} />
        </div>
      );
    }
    case 'alert': {
      const text = resolveExpression(resolveLabel(c.text ?? c.label, ctx.locale), { ...ctx.pageContext, temp: scope }, scope);
      const title = c.text ? label : '';
      return (
        <Alert
          aria-label={resolveFieldWrapper(c, ctx.locale).accessibilityText}
          className={componentClassName(c)} style={componentCssStyle(c.style)}
          type={c.level === 'danger' ? 'error' : (c.level ?? 'info')}
          showIcon message={title && title !== text ? title : text}
          description={title && title !== text ? text : undefined}
        />
      );
    }
    case 'textDisplay': {
      const value = c.variable && scope[c.variable] !== undefined
        ? formatDisplayValue(scope[c.variable])
        : c.text === undefined ? ''
          : resolveDisplayText(resolveLabel(c.text, ctx.locale), scope, ctx.exprOptions);
      return (
        <div className={componentClassName(c, 'flw-styled')}
          style={componentCssStyle(c.style)}>
          {label ? <Typography.Text strong>{label}: </Typography.Text> : null}
          <Typography.Text>{value}</Typography.Text>
        </div>
      );
    }
    case 'textList':
      return (
        <div>
          {label ? <Typography.Text strong>{label}</Typography.Text> : null}
          <ul>
            {(c.items ?? []).map((item, index) => (
              <li key={index}>{resolveDisplayText(
                resolveLabel(item, ctx.locale), scope, ctx.exprOptions)}</li>
            ))}
          </ul>
        </div>
      );
    case 'iframe': {
      const src = safeIframeSrc(resolveDisplayText(c.src ?? '', scope, ctx.exprOptions));
      return src ? (
        <iframe
          title={label} src={src} sandbox="allow-scripts"
          referrerPolicy="no-referrer"
          style={{
            width: '100%', height: clampHeight(c.height, 400), border: 0,
          }}
        />
      ) : (
        <Alert type="warning" message={tr('form.noValidIframeURLConfiguredHttpHttps')} />
      );
    }
    case 'activityTimeline':
    case 'auditDiff':
    case 'notificationCenter':
      return (
        <div className={componentClassName(c, 'flw-styled')}
          style={componentCssStyle(c.style)}>
          {label ? (
            <Typography.Text strong>{label}</Typography.Text>) : null}
          <Suspense fallback={<Input disabled />}>
            <P1WorkflowField component={c} locale={ctx.locale}
              disabled={disabledHere} />
          </Suspense>
        </div>
      );
    case 'datatable':
    case 'kpi':
    case 'scopeDetail':
      return (
        <div className={componentClassName(c, 'flw-styled')}
          style={componentCssStyle(c.style)}>
        <UnifiedPageDataView
          identity={ctx.identity} pageKey={ctx.schema.key} component={c}
          locale={ctx.locale} handlers={ctx.handlers}
          reloadKey={ctx.reloadKeys[c.id] ?? 0}
          parameters={resolveParameters(
            { ...(c.pageDatasource?.parameters ?? {}), ...(c.parameters ?? {}) },
            { ...ctx.pageContext, temp: scope })}
          keyword={typeof scope.keyword === 'string' ? scope.keyword : undefined}
          scopeId={typeof scope.scopeId === 'string' ? scope.scopeId : undefined}
          onSelection={(rows) => {
            const variable = c.selectionVariable ?? c.variable;
            if (variable) {
              ctx.form.setFieldsValue({
                [variable]: c.selectable === 'single' ? rows[0] : rows,
              });
            }
          }}
        />
        </div>
      );
    case 'chart':
      return c.pageDatasource ? (
        <UnifiedPageDataView
          identity={ctx.identity} pageKey={ctx.schema.key} component={c}
          locale={ctx.locale} handlers={ctx.handlers}
          reloadKey={ctx.reloadKeys[c.id] ?? 0}
          parameters={resolveParameters(
            { ...(c.pageDatasource.parameters ?? {}), ...(c.parameters ?? {}) },
            { ...ctx.pageContext, temp: scope })}
          keyword={typeof scope.keyword === 'string' ? scope.keyword : undefined}
        />
      ) : <ChartView component={c} locale={ctx.locale} values={scope} />;
    case 'validationPanel': {
      // Đúng trạng thái thật, kể cả lỗi required đang trống; form sạch
      // thì không banner thường trực.
      const live = validateComponents(ctx.schema.components, scope, ctx.locale, ctx.exprOptions);
      const summary = collectValidationSummary([
        ...ctx.errors.flatMap((e) => e.errors.map((message) => ({
          variable: e.name, label: e.name, message,
        }))),
        ...live,
      ]);
      const messages = summary.byField.flatMap((group) => group.issues.map(
        (issue) => (group.label && group.label !== issue.message
          ? `${group.label}: ${issue.message}` : issue.message)));
      if (messages.length === 0) return null;
      return (
        <Alert
          type="error" showIcon
          message={label || tr('form.validationErrors')}
          description={(
            <ul style={{ margin: 0, paddingLeft: 18 }}>
              {messages.map((message) => <li key={message}>{message}</li>)}
            </ul>
          )}
        />
      );
    }
    case 'kanban':
    case 'calendar': {
      // permissionGroups ẩn element như nút; quyền đọc/ghi bản ghi
      // vẫn do API bản ghi ép phía server khi chuyển thẻ/đổi lịch.
      if (!hasButtonPermission(c, ctx.userGroups)) return null;
      return withEvents(
        <div className={componentClassName(c, 'flw-styled')}
          style={componentCssStyle(c.style)}>
          {label ? (
            <Typography.Text strong
              style={{ display: 'block', marginBottom: 8 }}>
              {label}
            </Typography.Text>
          ) : null}
          <Suspense fallback={null}>
            <KanbanCalendarElement identity={ctx.identity} component={c}
              locale={ctx.locale} disabled={disabledHere}
              reloadKey={ctx.reloadKeys[c.id] ?? 0}
              onMoved={() => ctx.recordCallbacks.onActionDone?.(c)} />
          </Suspense>
        </div>);
    }
    case 'work-action': {
      if (!hasButtonPermission(c, ctx.userGroups)) return null;
      if (disabledHere) {
        return <Button disabled>{label}</Button>;
      }
      if (!c.confirm) {
        return (
          <WorkActionView identity={ctx.identity} component={c}
            locale={ctx.locale} values={scope}
            componentRef={{ definitionKey: ctx.schema.key,
              modelType: ctx.schema.modelType ?? 'form',
              componentId: c.id }} />
        );
      }
      // Confirm của component: chặn click đầu, xác nhận xong mới chạy.
      return (
        <div
          onClickCapture={(event) => {
            const host = event.currentTarget;
            if (host.dataset.confirmed === '1') {
              delete host.dataset.confirmed;
              return;
            }
            event.preventDefault();
            event.stopPropagation();
            Modal.confirm({
              title: resolveLabel(c.confirm?.title, ctx.locale)
                || tr('common.confirm'),
              content: resolveLabel(c.confirm?.message, ctx.locale)
                || undefined,
              okText: tr('form.oK'),
              cancelText: tr('common.cancel'),
              onOk: () => {
                host.dataset.confirmed = '1';
                host.querySelector('button')?.click();
              },
            });
          }}
        >
          <WorkActionView identity={ctx.identity} component={c}
            locale={ctx.locale} values={scope}
            componentRef={{ definitionKey: ctx.schema.key,
              modelType: ctx.schema.modelType ?? 'form',
              componentId: c.id }} />
        </div>
      );
    }
    case 'actionButton':
    case 'button':
    case 'createInstanceButton':
    case 'userEventListenerButton':
    case 'expressionButton':
    case 'serviceButton':
      // R98: nút canvas không action trùng nhãn outcome = nút gửi
      // trùng với footer outcome; ẩn để chỉ còn một nút gửi thật.
      if (ctx.schema.modelType !== 'page'
        && isDuplicateOutcomeButton(c, ctx.schema.outcomes)) return null;
      if (!hasButtonPermission(c, ctx.userGroups)) return null;
      return <ActionButtonView ctx={ctx} component={c} scope={scope} />;
    case 'link':
      return <LinkView ctx={ctx} component={c} scope={scope} />;
    case 'list':
      if (c.pageDatasource) {
        return (
          <UnifiedPageDataView
            identity={ctx.identity} pageKey={ctx.schema.key} component={c}
            locale={ctx.locale} handlers={ctx.handlers}
            reloadKey={ctx.reloadKeys[c.id] ?? 0}
            parameters={resolveParameters(
              { ...(c.pageDatasource.parameters ?? {}), ...(c.parameters ?? {}) },
              { ...ctx.pageContext, temp: scope })}
            keyword={typeof scope.keyword === 'string' ? scope.keyword : undefined}
          />
        );
      }
      return (
        <div title={c.tooltip === undefined
          ? undefined : resolveLabel(c.tooltip, ctx.locale)}
          tabIndex={c.tabIndex}>
        <ListView
          identity={ctx.identity} component={c} locale={ctx.locale}
          values={scope}
        />
        </div>
      );
    case 'dataObjectTable':
    case 'serviceModelTable':
    case 'attachmentList':
    case 'imageGallery':
      return (
        <div title={c.tooltip === undefined
          ? undefined : resolveLabel(c.tooltip, ctx.locale)}
          tabIndex={c.tabIndex}>
          {c.type === 'dataObjectTable' ? (
            <QueryTableView
              identity={ctx.identity} component={c} locale={ctx.locale} />
          ) : c.type === 'serviceModelTable' ? (
            <ServiceModelTableView
              identity={ctx.identity} component={c} locale={ctx.locale} />
          ) : c.type === 'attachmentList' ? (
            <AttachmentListView
              identity={ctx.identity} component={c} locale={ctx.locale}
              values={scope} />
          ) : (
            <ImageGalleryView
              identity={ctx.identity} component={c} locale={ctx.locale}
              values={scope} />
          )}
        </div>
      );
    case 'taskList':
    case 'processList':
    case 'caseList':
      return (
        <WorkListView
          identity={ctx.identity} component={c} locale={ctx.locale}
          handlers={ctx.handlers}
        />
      );
    case 'queryTable':
      return <QueryTableView identity={ctx.identity} component={c} locale={ctx.locale} />;
    case 'allocationPanel':
      return (
        <Suspense fallback={<Spin />}>
          <AllocationPanel identity={ctx.identity} component={c}
            locale={ctx.locale} disabled={disabledHere} values={scope} />
    case 'ledgerHistory':
          <LedgerPanel identity={ctx.identity} compact
            fixedBookKey={c.ledgerHistory?.bookKey ?? 'main'}
            accountKey={c.ledgerHistory?.accountKey} />
        </Suspense>
      );
    case 'documentGallery':
      return (
        <Suspense fallback={<Spin />}>
          <DocumentGalleryField
            identity={ctx.identity} component={c} locale={ctx.locale}
            values={scope} runtimeScope={ctx.runtimeScope}
          />
        </Suspense>
      );
    case 'miniChart':
      return (
        <Suspense fallback={<Spin />}>
          <MiniChartField component={c} locale={ctx.locale}
            variableValue={c.variable ? scope[c.variable] : undefined} />
        </Suspense>
      );
    case 'orgChart':
      return (
        <Suspense fallback={<Spin />}>
          <OrgChartField component={c} locale={ctx.locale}
            variableValue={c.variable ? scope[c.variable] : undefined} />
        </Suspense>
      );
    case 'a11yToolbar':
      return (
        <Suspense fallback={<Spin />}>
          <A11yToolbarField component={c} locale={ctx.locale} />
        </Suspense>
      );
    case 'recordSummary':
      return (
        <Suspense fallback={<Spin />}>
          <P1SupplementField component={c} locale={ctx.locale}
            disabled={disabledHere} values={scope}
            identity={ctx.identity} />
        </Suspense>
      );
    case 'pdfViewer':
      return (
        <PdfViewerView
          identity={ctx.identity} component={c} locale={ctx.locale} values={scope}
          runtimeScope={ctx.runtimeScope}
        />
      );
    case 'gridData':
    case 'propertyGrid': {
      if (!c.variable) return null;
      const required = !inheritedDisabled
        && isRequired(c, scope, ctx.exprOptions);
      const componentRef = c.permissionGroups?.length ? {
        definitionKey: ctx.schema.key,
        modelType: ctx.schema.modelType ?? 'form' as const,
        componentId: c.id,
      } : undefined;
      const control = c.type === 'gridData' ? (
        <GridDataField
          identity={ctx.identity} component={c} locale={ctx.locale}
          disabled={disabledHere} reloadKey={ctx.reloadKeys[c.id] ?? 0}
          componentRef={componentRef}
          onFill={(filled) => {
            ctx.form.setFieldsValue(filled);
            ctx.setValues((prev) => ({ ...prev, ...filled }));
          }}
        />
      ) : (
        <PropertyGridField
          component={c} locale={ctx.locale} disabled={disabledHere}
          userGroups={ctx.userGroups}
        />
      );
      return withEvents((
        <Form.Item
          {...formItemLabelProps(resolveFieldWrapper(c, ctx.locale, {
            required, disabled: disabledHere,
          }))}
          name={namePath ? [...namePath, c.variable] : c.variable}
          required={required}
          rules={[{
            validator: async (_rule: unknown, value: unknown) => {
              const errors = validateValue(c, value, scope, ctx.locale,
                { required, expressionOptions: ctx.exprOptions });
              if (errors.length > 0) throw new Error(errors[0]);
            },
          }]}
          validateTrigger={['onBlur', 'onChange']}
        >
          <Suspense fallback={<Spin />}>{control}</Suspense>
        </Form.Item>
      ));
    }
    case 'splitter':
      return (
        <Suspense fallback={<Spin />}>
          <SplitterField
            component={c} locale={ctx.locale}
            renderPane={(section) => (
              isSectionVisible(section, scope, ctx.identity.user,
                ctx.exprOptions)
                ? renderList(section.components, scope, namePath,
                  disabledHere
                    || isSectionDisabled(section, scope, ctx.exprOptions))
                : null
            )}
          />
        </Suspense>
      );
    case 'masterDetail':
      if (isUpgradedMasterDetail(c)) {
        return (
          <Suspense fallback={<Spin />}>
            <MasterDetailGridField
              identity={ctx.identity} component={c} locale={ctx.locale}
              disabled={disabledHere}
              reloadKey={ctx.reloadKeys[c.id] ?? 0}
              componentRef={c.permissionGroups?.length ? {
                definitionKey: ctx.schema.key,
                modelType: ctx.schema.modelType ?? 'form' as const,
                componentId: c.id,
              } : undefined}
              onSelectRow={(row) => {
                if (!c.selectionVariable) return;
                const value = row
                  ? rowKeyOf(row, c.masterDetail?.rowKeyField) : undefined;
                ctx.form.setFieldsValue({ [c.selectionVariable]: value });
                ctx.setValues((prev) => ({
                  ...prev, [c.selectionVariable as string]: value,
                }));
              }}
              renderDetailAction={(detail, row) => {
                if (!isDetailActionComponent(detail)) return undefined;
                const detailCtx: Ctx = {
                  ...ctx,
                  runActions: (component, actions) =>
                    ctx.runActions(component, actions, row),
                };
                return renderComponent(detailCtx, detail,
                  detailActionScope(scope, row), null, disabledHere);
              }}
            />
          </Suspense>
        );
      }
      return (
        <MasterDetailView identity={ctx.identity} component={c}
          locale={ctx.locale}
          renderDetailAction={(detail, row) => {
            // adv-4: nút trong detail chạy action thật qua đúng
            // renderComponent cấp form (permissionGroups/confirm/
            // disabled/visibleWhen/componentRef như nút thường),
            // scope = biến form phủ dòng đang chọn.
            if (!isDetailActionComponent(detail)) return undefined;
            const detailCtx: Ctx = {
              ...ctx,
              runActions: (component, actions) =>
                ctx.runActions(component, actions, row),
            };
            return renderComponent(detailCtx, detail,
              detailActionScope(scope, row), null, disabledHere);
          }} />
      );
    case 'commandBar':
      return withEvents((
        <div className={componentClassName(c, 'flw-styled')}
          style={componentCssStyle(c.style)}>
          <Suspense fallback={<Spin />}>
            <P1SupplementField component={c} locale={ctx.locale}
              disabled={disabledHere} values={scope}
              identity={ctx.identity} userGroups={ctx.userGroups}
              onSiblingChange={(patch) => {
                ctx.form.setFieldsValue(patch);
                ctx.setValues((prev) => ({ ...prev, ...patch }));
              }}
              onRunActions={(actions) => {
                void ctx.runActions(c, actions);
              }} />
          </Suspense>
        </div>
      ));
    case 'panel':
      return (
        <Card size="small" title={label || undefined}
          className={componentClassName(c)} style={componentCssStyle(c.style)}>
          {renderList(c.components ?? [], scope)}
        </Card>
      );
    case 'sidePanel':
      return (
        <Suspense fallback={<Spin />}>
          <SidePanelShell component={c} locale={ctx.locale}
            disabled={disabledHere} values={scope}
            identity={ctx.identity} userGroups={ctx.userGroups}
            header={label ? (
              <Typography.Text strong>{label}</Typography.Text>
            ) : undefined}>
            {renderList(c.components ?? [], scope, namePath, disabledHere)}
          </SidePanelShell>
        </Suspense>
      );
    case 'tabs':
      return <TabsView ctx={ctx} component={c} scope={scope}
        prefix={namePath} disabled={disabledHere} renderList={renderList} />;
    case 'accordion':
      return (
        <div className={componentClassName(c, 'flw-styled')}
          style={componentCssStyle(c.style)}>
        <Collapse
          items={(c.sections ?? [])
            .filter((section) => isSectionVisible(
              section, scope, ctx.identity.user, ctx.exprOptions))
            .map((section, index) => ({
              key: String(index),
              label: resolveLabel(section.label, ctx.locale),
              forceRender: true,
              children: renderList(section.components, scope, namePath,
                disabledHere || isSectionDisabled(section, scope, ctx.exprOptions)),
            }))}
        />
        </div>
      );
    case 'wizard':
      return <WizardView ctx={ctx} component={c} scope={scope}
        prefix={namePath} disabled={disabledHere} renderList={renderList} />;
    case 'modal':
      return <ModalView ctx={ctx} component={c} scope={scope}
        prefix={namePath} disabled={disabledHere} renderList={renderList} />;
    case 'subform': {
      if (!c.variable) return null;
      const subPath = namePath ? [...namePath, c.variable] : [c.variable];
      const subRequired = !disabledHere && isRequired(c, scope, ctx.exprOptions);
      const title = label ? (
        <span>
          {subRequired ? (
            <span style={{ color: 'var(--ds-danger)', marginRight: 4 }}>*</span>
          ) : null}
          {label}
        </span>
      ) : undefined;
      if (!c.repeat) {
        const rowScope = isRecord(scope[c.variable])
          ? { ...scope, ...(scope[c.variable] as Values) } : scope;
        const empty = !isRecord(scope[c.variable])
          || Object.keys(scope[c.variable] as Values).length === 0;
        const showRequired = subRequired && empty
          && ctx.errors.some((e) => e.name === subPath.join('.'));
        return (
          <Card size="small" title={title}
            className={componentClassName(c)} style={componentCssStyle(c.style)}>
            {showRequired ? (
              <Alert type="error" showIcon style={{ marginBottom: 8 }}
                message={tr('form.isRequired', [label])} />
            ) : null}
            {renderList(c.components ?? [], rowScope, subPath, disabledHere)}
          </Card>
        );
      }
      const isGrid = c.grid?.display === 'grid';
      const gridColumns = isGrid ? resolveGridColumns(c, ctx.locale) : [];
      const gridRows = Array.isArray(scope[c.variable])
        ? (scope[c.variable] as unknown[]) : [];
      const totals = gridTotals(gridRows, gridColumns);
      const gridUi = resolveGridToolbar(c, ctx.locale);
      const minRows = c.repeatConfig?.minRows ?? c.grid?.minRows;
      const maxRows = c.repeatConfig?.maxRows ?? c.grid?.maxRows;
      const gridMaxed = maxRows !== undefined
        && gridRows.length >= maxRows;
      return (
        <div className={componentClassName(c)} style={componentCssStyle(c.style)}>
          {!isGrid && title ? (
            <div style={{ fontWeight: 600, marginBottom: 8 }}>{title}</div>
          ) : null}
          <Form.List
            name={subPath}
            rules={subRequired ? [{
              validator: async (_rule: unknown, value: unknown) => {
                if (!Array.isArray(value) || value.length === 0) {
                  throw new Error(tr('form.isRequired', [label]));
                }
              },
            }] : undefined}
          >
            {(fields, { add, remove }, { errors: listErrors }) => (
              <Space orientation="vertical" style={{ width: '100%' }}>
                {listErrors.length > 0 ? (
                  <Alert type="error" showIcon message={listErrors[0]} />
                ) : null}
                {gridRowCountError(c, fields.length) ? (
                  <Alert type="warning" showIcon
                    message={gridRowCountError(c, fields.length) === 'min'
                    ? tr('form.gridMinRows', [String(minRows ?? 0)])
                    : tr('form.gridMaxRows', [String(maxRows ?? 0)])} />
                ) : null}
                {isGrid ? (
                  <Suspense fallback={<Spin />}>
                    <SubformGridEditor gridStyle={c.grid?.style} gridContainer={c.grid?.container} gridEditing={c.grid?.editing} gridEnterprise={c.grid?.enterprise} showValidation={ctx.submitAttempt > 0 && (ctx.schema.validationDisplay ?? 'toast') !== 'toast'}
                      toolbarStart={!disabledHere ? (<>
{gridUi.addRow.enabled ? (
                      <Button size="small" icon={<PlusOutlined />} disabled={gridMaxed}
                        onClick={() => add(newSubformRow(
                          c, scope, {}, ctx.exprOptions))}>
                        {gridUi.addRow.label ?? tr('common.addRow')}
                      </Button>
                    ) : null}
                    {gridUi.import ? (
                      <label className="ant-btn ant-btn-default"
                        style={{ cursor: 'pointer', display: 'inline-flex',
                          alignItems: 'center', gap: 8, height: 28,
                          padding: '0 10px', fontSize: 13, whiteSpace: 'nowrap',
                          border: '1px solid var(--ds-border, #d9d9d9)',
                          borderRadius: 6 }}>
                        <UploadOutlined />
                        {gridUi.importLabel ?? (ctx.locale === 'vi' ? 'Nhập' : 'Import')}
                        <input type="file"
                          accept={gridUi.importFormats.map((format) => (
                            format === 'xlsx' ? '.xlsx'
                              : format === 'tsv' ? '.tsv,.txt' : '.csv'
                          )).join(',')}
                          style={{ display: 'none' }}
                          aria-label={gridUi.importLabel
                            ?? tr('form.gridImportFile')}
                          onChange={(event) => {
                            const file = event.target.files?.[0];
                            event.target.value = '';
                            if (!file) return;
                            const room = c.grid?.maxRows === undefined
                              ? undefined
                              : Math.max(0, c.grid.maxRows - fields.length);
                            const applyRows = (
                              rows: Record<string, unknown>[],
                            ) => rows.slice(0, room).forEach((row) => add({
                              ...newSubformRow(c, scope, {}, ctx.exprOptions),
                              ...row,
                            }));
                            if (file.name.toLowerCase().endsWith('.xlsx')) {
                              void file.arrayBuffer().then((buffer) => (
                                parseGridXlsx(buffer, gridColumns)
                              )).then(applyRows);
                            } else {
                              void file.text().then((text) => applyRows(
                                parseGridImport(text, gridColumns)));
                            }
                          }} />
                      </label>
                    ) : null}
                      </>) : undefined}
                      toolbarEnd={!disabledHere ? (<>
{gridUi.cancel.enabled ? (
                      <Button size="small" icon={<CloseOutlined />} onClick={() => {
                        const actions = c.grid?.toolbar?.cancel?.actions;
                        if (actions?.length) {
                          void ctx.runActions(c, actions);
                          return;
                        }
                        fields.map((field) => field.name)
                          .reverse().forEach((name) => remove(name));
                        const min = Math.max(0, c.grid?.minRows ?? 0);
                        for (let i = 0; i < min; i += 1) {
                          add(newSubformRow(c, scope, {}, ctx.exprOptions));
                        }
                      }}>
                        {gridUi.cancel.label ?? tr('common.cancel')}
                      </Button>
                    ) : null}
                    {gridUi.save.enabled ? (
                      <Button size="small" type="primary" icon={<SaveOutlined />} onClick={() => {
                        const actions = c.grid?.toolbar?.save?.actions;
                        if (actions?.length) {
                          void ctx.runActions(c, actions);
                        } else {
                          ctx.submitForm?.();
                        }
                      }}>
                        {gridUi.save.label ?? tr('common.save')}
                      </Button>
                    ) : null}
                      </>) : undefined}
                      variable={c.variable as string}
                      columns={gridColumns}
                      rows={gridRows.filter(isRecord) as Record<string, unknown>[]}
                      fieldKeys={fields.map((field) => field.key)}
                      disabled={disabledHere}
                      minRows={c.grid?.minRows}
                      maxRows={c.grid?.maxRows}
                      totals={totals}
                      locale={ctx.locale}
                      keyboard={gridUi.keyboard}
                      rowActions={gridUi.rowActions}
                      currentUserId={ctx.identity.user}
                      createRow={(seed) => ({
                        ...newSubformRow(c, scope, {}, ctx.exprOptions),
                        ...(seed ?? {}),
                      })}
                      onRowsChange={(nextRows) => {
                        ctx.form.setFieldValue(subPath, nextRows);
                        ctx.setValues((prev) => {
                          const setNested = (
                            node: Record<string, unknown>,
                            path: (string | number)[],
                          ): Record<string, unknown> => {
                            const [head, ...rest] = path;
                            if (rest.length === 0) {
                              return { ...node, [head]: nextRows };
                            }
                            const child = node[head];
                            const childRecord = isRecord(child)
                              ? child : {};
                            return {
                              ...node,
                              [head]: setNested(childRecord, rest),
                            };
                          };
                          return setNested(prev, subPath);
                        });
                      }}
                      renderCell={(column, rowIndex, cellDisabled) => {
                        const row: Values = isRecord(gridRows[rowIndex])
                          ? gridRows[rowIndex] as Values : {};
                        return renderComponent(ctx,
                          { ...column.component, label: '' },
                          { ...scope, ...row }, [fields[rowIndex]?.name ?? rowIndex],
                          cellDisabled,
                          [...subPath, fields[rowIndex]?.name ?? rowIndex]);
                      }}
                    />
                  </Suspense>
                ) : fields.map((field) => {
                  const rows = Array.isArray(scope[c.variable as string])
                    ? (scope[c.variable as string] as unknown[]) : [];
                  const row: Values = isRecord(rows[field.name]) ? rows[field.name] as Values : {};
                  const rowScope = { ...scope, ...row };
                  return (
                    <Card
                      key={field.key} size="small"
                      extra={(
                        <Button size="small" danger type="link"
                          disabled={disabledHere
                            || (minRows !== undefined
                              && fields.length <= minRows)}
                          onClick={() => remove(field.name)}>
                          {tr('form.removeRow')}
                        </Button>
                      )}
                    >
                      {/* Form.List tự prefix tên list (subPath) vào
                          Form.Item con: prefix phải tương đối
                          [field.name], tuyệt đối sẽ thành
                          items.items.0.name và giá trị nhập không
                          vào state (submit im lặng, R54). */}
                      {renderList(c.components ?? [], rowScope,
                        [field.name], disabledHere)}
                    </Card>
                  );
                })}
                {!isGrid ? (
                <Space wrap>
                  <Button type="dashed"
                    disabled={disabledHere || gridMaxed}
                    onClick={() => add(newSubformRow(c, scope, {}, ctx.exprOptions))}>
                    {c.repeatConfig?.addLabel
                      ? resolveLabel(c.repeatConfig.addLabel, ctx.locale)
                      : tr('common.addRow')}
                  </Button>
                  {false ? (
                    <label className="ant-btn ant-btn-default"
                      style={{ cursor: 'pointer', display: 'inline-flex', alignItems: 'center', height: 32, padding: '0 15px', border: '1px solid var(--ds-border, #d9d9d9)', borderRadius: 6 }}>
                      {tr('form.gridImport')}
                      <input type="file" accept=".csv,.tsv,.txt" style={{ display: 'none' }}
                        aria-label={tr('form.gridImport')}
                        onChange={(event) => {
                          const file = event.target.files?.[0];
                          event.target.value = '';
                          if (!file) return;
                          void file.text().then((text) => {
                            parseGridImport(text, gridColumns)
                              .slice(0, c.grid?.maxRows === undefined
                                ? undefined
                                : Math.max(0, c.grid.maxRows - fields.length))
                              .forEach((row) => add(
                                newSubformRow(c, scope, row, ctx.exprOptions)));
                          });
                        }} />
                    </label>
                  ) : null}
                </Space>
                ) : null}
              </Space>
            )}
          </Form.List>
        </div>
      );
    }
    case 'hidden':
      return c.variable ? (
        <Form.Item
          name={namePath ? [...namePath, c.variable] : c.variable} hidden>
          <Input />
        </Form.Item>
      ) : null;
    default: {
      if (!c.variable) return null;
      // Quyền trường doanh nghiệp: hidden > masked > readonly >
      // disabled > editable (enterpriseCore.resolveFieldAccess).
      // Backend vẫn chặn khi nộp (fail-closed) + audit.
      const access = resolveFieldAccess({
        permissionGroups: c.permissionGroups,
        readonlyGroups: c.readonlyGroups,
        editableGroups: c.editableGroups,
        maskGroups: c.maskGroups,
        maskUnlessGroups: c.maskUnlessGroups,
        readonly: c.readonly,
        disabled: disabledHere,
      }, ctx.userGroups);
      if (access === 'hidden') return null;
      if (access === 'masked') {
        return withEvents((
          <Form.Item
            {...formItemLabelProps(
              { ...resolveFieldWrapper(c, ctx.locale), label },
              { hideLabel: (c.type === 'checkbox' || c.type === 'switch')
                && !c.labelPosition },
            )}
          >
            <Input
              readOnly
              data-field-access="masked"
              value={maskValue(scope[c.variable], c.maskKind ?? 'generic')}
            />
          </Form.Item>
        ));
      }
      const required = access === 'editable' && !inheritedDisabled
        && isRequired(c, scope, ctx.exprOptions);
      const disabled = access !== 'editable' || isValueSourceReadOnly(c);
      const rules = !inheritedDisabled
        && (required || c.validations?.length || c.type === 'file'
          || P0_ELEMENT_TYPE_SET.has(c.type)
          || P1_WORKFLOW_TYPE_SET.has(c.type)
          || P1B_ELEMENT_TYPE_SET.has(c.type)
          || P1C_TYPE_SET.has(c.type)) ? [{
        validator: async (_rule: unknown, value: unknown) => {
          const errors = validateValue(c, value, scope, ctx.locale,
            { required, expressionOptions: ctx.exprOptions });
          if (errors.length > 0) {
            throw new Error(errors[0]);
          }
        },
      }] : [];
      const control = c.type === 'date' ? (
        <DateField
          disabled={disabled}
          config={c.dateConfig}
          placeholder={c.placeholder === undefined
            ? undefined : resolveLabel(c.placeholder, ctx.locale)}
        />
      ) : (
        <FieldControl ctx={ctx} component={c} disabled={disabled}
          fillPath={fillPath ?? namePath} />
      );
      const dependencies = validationDependencies(c, ctx.exprOptions).flatMap((dep) => (
        namePath ? [[...namePath, dep], dep] : [dep]));
      return withEvents((
        <Form.Item
          {...formItemLabelProps(
            {
              ...resolveFieldWrapper(c, ctx.locale, {
                required, disabled,
              }),
              label,
            },
            { hideLabel: (c.type === 'checkbox' || c.type === 'switch')
                && !c.labelPosition },
          )}
          name={namePath ? [...namePath, c.variable] : c.variable}
          dependencies={dependencies.length > 0 ? dependencies : undefined}
          required={required}
          rules={rules}
          validateTrigger={['onBlur', 'onChange']}
          valuePropName={c.type === 'checkbox' || c.type === 'switch'
            ? 'checked' : 'value'}
          className={`flw-field-access-${access}`}
        >
          {control}
        </Form.Item>
      ));
    }
  }
}

export interface AntdFormViewProps {
  identity: Identity;
  schema: FormSchema;
  locale: Locale;
  submitUrl?: string;
  initialData?: Record<string, unknown>;
  handlers?: FormHandlers;
  onDataChange?: (values: Record<string, unknown>) => void;
  /** Ngữ cảnh page hợp nhất: $temp/$currentUser/$route. */
  pageContext?: PageContext;
}

export const AntdFormView = memo(function AntdFormView(props: AntdFormViewProps) {
  const [form] = Form.useForm();
  const exprOptions = useMemo<ExpressionOptions>(() => ({
    semanticsVersion: expressionSemanticsOf(props.schema),
  }), [props.schema]);
  const userGroups = useMemo(
    () => props.identity.groups.split(',').map((g) => g.trim()).filter(Boolean),
    [props.identity.groups],
  );
  const pageContext: PageContext = props.pageContext ?? {
    ...EMPTY_PAGE_CONTEXT,
    currentUser: { id: props.identity.user, groups: userGroups },
  };
  const extraScope = {
    $currentUser: pageContext.currentUser,
    $route: pageContext.route,
  };
  const initial = useMemo(() => {
    const base = props.initialData
      ? normalizeInitialVariables(props.schema, props.initialData) : {};
    // defaultValue chỉ điền chỗ chưa có giá trị; computed tính ngay.
    const withDefaults = applyDefaultValues(
      props.schema.components, base, extraScope, exprOptions);
    return {
      ...withDefaults,
      ...computeComputedValues(
        props.schema.components, withDefaults, extraScope, exprOptions),
    };
    // extraScope suy từ identity/pageContext, không đưa vào deps để
    // tránh reset form khi object ngữ cảnh đổi identity.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [props.schema, props.initialData]);
  const [values, setValuesState] = useState<Values>(initial);
  const [errors, setErrors] = useState<{ name: string; errors: string[] }[]>([]);
  const [submitAttempt, setSubmitAttempt] = useState(0);
  const [submitting, setSubmitting] = useState('');
  const [reloadKeys, setReloadKeys] = useState<Record<string, number>>({});
  // R107: Form mở từ Page (modal/drawer) + preview Report xuất từ Page.
  const [formOverlay, setFormOverlay] = useState<{
    formKey: string; presentation: 'modal' | 'drawer';
    context: Record<string, unknown>; schema: FormSchema | null;
    error: string | null; nonce?: number;
  } | null>(null);
  const [reportPreview, setReportPreview] = useState<{
    reportKey: string; url: string; format: string;
    context: Record<string, unknown>;
  } | null>(null);
  const [overlayNotice, setOverlayNotice] = useState<string | null>(null);
  // Sự kiện nối element bản ghi gần nhất: valueSource khai refreshOn
  // khớp loại sự kiện thì nạp lại giá trị từ bản ghi.
  const [recordRefresh, setRecordRefresh] = useState<{
    tick: number; kind: RefreshTrigger | null;
  }>({ tick: 0, kind: null });
  const handlersRef = useRef(props.handlers);
  handlersRef.current = props.handlers;
  const onDataChangeRef = useRef(props.onDataChange);
  onDataChangeRef.current = props.onDataChange;
  const valuesRef = useRef<Values>(initial);
  const onChangeGuardRef = useRef(new OnChangeGuard());

  const setValues = useCallback((next: Values) => {
    valuesRef.current = next;
    setValuesState(next);
    onDataChangeRef.current?.(next);
  }, []);

  useEffect(() => {
    form.setFieldsValue(initial);
    setValues(initial);
  }, [form, initial, setValues]);

  // computed: tự cập nhật khi biến nguồn đổi, không vòng lặp (diff rỗng
  // thì dừng).
  useEffect(() => {
    const diff = computeComputedValues(
      props.schema.components, values, extraScope, exprOptions);
    if (Object.keys(diff).length > 0) {
      form.setFieldsValue(diff);
      setValues({ ...valuesRef.current, ...diff });
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [values, props.schema, form, setValues]);

  const currentValues = useCallback((): Values => ({
    ...valuesRef.current, ...form.getFieldsValue(true),
  }), [form]);

  const scopeOf = useCallback((vals: Values): Values => ({
    ...vals,
    $temp: vals,
    $currentUser: pageContext.currentUser,
    $route: pageContext.route,
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }), [props.pageContext, props.identity]);

  // Nguồn giá trị từ bản ghi/trường bản ghi: nạp qua API thật khi
  // id bản ghi đổi, ghi vào biến (chỉ đọc ở UI). Khoá theo cấu hình
  // + id đã resolve nên gõ phím ở field khác không nạp lại; lỗi hiện
  // thông điệp trung tính qua handler như action.
  // Nguồn hệ thống trên field: người dùng/Hồ sơ/Việc/đơn vị hiện
  // tại từ ngữ cảnh trang + biến form, chỉ đọc ở UI.
  useEffect(() => {
    const context: Record<string, unknown> = {
      currentUser: pageContext.currentUser,
      currentCase: values.currentCase,
      currentTask: values.currentTask,
      orgUnit: values.orgUnit,
      process: values.process,
      document: values.document,
    };
    for (const component of flatFormComponents(
      props.schema.components)) {
      if (!component.variable
          || component.valueSource?.kind !== 'system') continue;
      const next = resolveSystemValueSource(
        component.valueSource, context);
      if (next === undefined) continue;
      if (JSON.stringify(valuesRef.current[component.variable])
        === JSON.stringify(next)) continue;
      form.setFieldsValue({ [component.variable]: next });
      setValues({ ...valuesRef.current,
        [component.variable]: next });
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [values, props.schema, props.pageContext, form, setValues]);

  const recordSourceRef = useRef('');
  useEffect(() => {
    const targets = flatFormComponents(props.schema.components).filter(
      (component) => component.variable
        && ((component.valueSource?.kind === 'record'
          || component.valueSource?.kind === 'recordField')
          && component.valueSource.typeKey?.trim()
          || (component.valueSource?.kind === 'custom'
            && component.valueSource.sourceType === 'recordType'
            && component.valueSource.sourceKey?.trim())));
    const key = JSON.stringify(targets.map((component) => [
      component.id, component.variable, component.valueSource,
      refreshOnMatches(component.valueSource, recordRefresh.kind)
        ? recordRefresh.tick : 0,
      reloadKeys[component.id] ?? 0,
      resolveRecordId(
        { view: 'detail', typeKey: component.valueSource?.typeKey,
          recordIdVariable: component.valueSource?.recordIdVariable,
          recordId: component.valueSource?.recordId },
        values),
    ]));
    if (key === recordSourceRef.current) return;
    recordSourceRef.current = key;
    for (const component of targets) {
      const source = component.valueSource;
      const sourceTypeKey = source?.kind === 'custom'
        ? source.sourceKey : source?.typeKey;
      if (!source || !sourceTypeKey || !component.variable) continue;
      const recordId = resolveRecordId(
        { view: 'detail', typeKey: sourceTypeKey,
          recordIdVariable: source.recordIdVariable,
          recordId: source.recordId },
        values);
      if (!recordId) continue;
      const variable = component.variable;
      void recordBuilderApi.getRecord(
        props.identity, sourceTypeKey, recordId)
        .then((record) => {
          const next = source.kind === 'recordField'
            || source.kind === 'custom'
            ? (source.field ? record.data[source.field] ?? null : null)
            : { ...record.data, status: record.status };
          if (JSON.stringify(valuesRef.current[variable])
            === JSON.stringify(next)) return;
          form.setFieldsValue({ [variable]: next });
          setValues({ ...valuesRef.current, [variable]: next });
        })
        .catch(() => {
          handlersRef.current?.onApiError?.(
            tr('formBuilder.recordLoadFailed'));
        });
    }
    // values chỉ để resolve recordId; khoá ở trên chặn nạp thừa.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [values, props.schema, props.identity, form, setValues,
    recordRefresh, reloadKeys]);

  const componentRefOf = useCallback((component: FormComponent) => ({
    definitionKey: props.schema.key,
    modelType: props.schema.modelType ?? 'form',
    componentId: component.id,
  }), [props.schema]);

  // Khai báo vòng: executeAction -> applyAssignments -> triggerOnChange
  // -> runActions -> executeAction. Dùng ref để tránh phụ thuộc vòng.
  const runActionsRef = useRef<Ctx['runActions']>(
    async () => ({ ok: true, results: [] }));

  const triggerOnChangeFor = useCallback(async (
    variables: string[], sourceComponentId?: string,
  ): Promise<void> => {
    const targets = flatFormComponents(props.schema.components).filter(
      (component) => component.variable
        && variables.includes(component.variable)
        && component.id !== sourceComponentId
        && component.onChange && component.onChange.length > 0);
    for (const target of targets) {
      if (!onChangeGuardRef.current.tryEnter(target.id)) continue;
      try {
        const result = await runActionsRef.current(
          target, target.onChange ?? []);
        if (!result.ok && result.error) {
          handlersRef.current?.onApiError?.(result.error);
        }
      } finally {
        onChangeGuardRef.current.exit(target.id);
      }
    }
  }, [props.schema]);

  const applyAssignments = useCallback(async (
    assignments: Record<string, unknown>, sourceComponentId?: string,
  ): Promise<void> => {
    if (Object.keys(assignments).length === 0) return;
    form.setFieldsValue(assignments);
    setValues({ ...currentValues(), ...assignments });
    await triggerOnChangeFor(Object.keys(assignments), sourceComponentId);
  }, [form, currentValues, setValues, triggerOnChangeFor]);

  const navigate = useCallback((rawUrl: string, vals: Values,
    response?: unknown): void => {
    const resolved = resolveTemplateValue(rawUrl, {
      ...scopeOf(vals),
      ...(response !== undefined ? { $response: response } : {}),
    }, exprOptions);
    const target = safeNavigationUrl(
      typeof resolved === 'string' ? resolved : undefined);
    if (!target) return;
    if (target.startsWith('#/')) window.location.hash = target.slice(1);
    else window.location.assign(target);
  }, [scopeOf, exprOptions]);

  const executeAction = useCallback(async (
    component: FormComponent, action: FormAction, extraScope?: Values,
  ): Promise<unknown> => {
    const vals = currentValues();
    // adv-4: tham số/biểu thức action thấy field của dòng đang chọn;
    // collectPayload bên dưới vẫn dùng vals (chỉ biến form) để dòng
    // không rò vào payload event/createInstance/service variables.
    const scope = scopeOf(detailActionScope(vals, extraScope));
    const resolveParams = (
      parameters: Record<string, unknown> | undefined,
    ): Record<string, unknown> => Object.fromEntries(
      Object.entries(parameters ?? {}).map(([key, value]) => [
        key, expressionValueToFormValue(
          resolveTemplateValue(value, scope, exprOptions)),
      ]));
    const mappingOf = () => action.responseMapping
      ?? component.responseMapping;
    switch (action.kind) {
      case 'script': {
        const assignments = parseAssignments(action.script, scope, exprOptions);
        if (!assignments) {
          throw new Error(tr('form.unsupportedScript'));
        }
        await applyAssignments(assignments, component.id);
        return assignments;
      }
      case 'assign': {
        const target = (action.targetVariable ?? '').replace(/^\$temp\./, '');
        if (!/^[A-Za-z_$][A-Za-z0-9_$]*$/.test(target)
          || target.startsWith('$') || !action.expression) {
          throw new Error(tr('form.assignIsNotFullyConfigured'));
        }
        const value = expressionValueToFormValue(
          evaluateExpression(action.expression, scope, exprOptions));
        await applyAssignments({ [target]: value }, component.id);
        return value;
      }
      case 'service': {
        if (!action.serviceKey?.trim() || !action.operationKey?.trim()) {
          throw new Error(tr('form.serviceOperationNotConfigured'));
        }
        const body = await requestJson<Record<string, unknown>>(
          props.identity, SERVICE_REGISTRY_DATASOURCE_URL, {
            method: 'POST',
            body: JSON.stringify({
              serviceKey: action.serviceKey,
              operationKey: action.operationKey,
              parameters: resolveParams(action.parameters),
              variables: collectPayload(
                props.schema, vals, props.identity.user),
              componentRef: componentRefOf(component),
            }),
          });
        await applyAssignments(
          applyResponseMapping(mappingOf(), body), component.id);
        return body;
      }
      case 'event': {
        if (!action.channelKey?.trim()) {
          throw new Error(tr('form.channelNotConfigured'));
        }
        const variables = collectPayload(
          props.schema, vals, props.identity.user);
        delete variables.outcome;
        const body = await requestJson<Record<string, unknown>>(
          props.identity, EVENT_PUBLISH_URL, {
            method: 'POST',
            body: JSON.stringify({
              channelKey: action.channelKey,
              eventKey: action.eventKey,
              payload: { ...resolveParams(action.parameters), ...variables },
              componentRef: componentRefOf(component),
            }),
          });
        if (body?.status === 'FAILED') {
          throw new Error(tr('form.eventPublishFailed', [String(body.eventKey ?? action.eventKey ?? '')]));
        }
        await applyAssignments(
          applyResponseMapping(mappingOf(), body), component.id);
        return body;
      }
      case 'createInstance': {
        const definitionKey = (action.definitionKey
          ?? component.definitionKey)?.trim();
        if (!definitionKey) {
          throw new Error(tr('form.definitionKeyNotConfigured'));
        }
        const variables = collectPayload(
          props.schema, vals, props.identity.user);
        delete variables.outcome;
        const body = await requestJson<Record<string, unknown>>(
          props.identity, CREATE_INSTANCE_ACTION_URL, {
            method: 'POST',
            body: JSON.stringify({
              kind: (action.instanceKind ?? component.instanceKind) === 'case'
                ? 'case' : 'process',
              key: definitionKey,
              variables,
              componentRef: componentRefOf(component),
            }),
          });
        await applyAssignments(
          applyResponseMapping(mappingOf(), body), component.id);
        const navigationUrl = action.navigationUrl ?? component.navigationUrl;
        if (navigationUrl) navigate(navigationUrl, currentValues(), body);
        return body;
      }
      case 'navigation': {
        if (!action.navigationUrl) {
          throw new Error(tr('form.uRLNotConfigured'));
        }
        navigate(action.navigationUrl, detailActionScope(vals, extraScope));
        return action.navigationUrl;
      }
      case 'reload': {
        const targetId = action.targetComponentId?.trim();
        if (!targetId) {
          throw new Error(tr('form.targetComponentNotConfigured'));
        }
        setReloadKeys((prev) => ({
          ...prev, [targetId]: (prev[targetId] ?? 0) + 1,
        }));
        return targetId;
      }
      case 'openForm': {
        // R107: Form là action của Page — mở modal/drawer, truyền
        // record/context (parameters resolve {{biến}} từ Page/dòng).
        const formKey = action.formKey?.trim();
        if (!formKey) throw new Error('openForm requires formKey');
        const context = resolveParams(action.parameters);
        const presentation = action.presentation === 'drawer'
          ? 'drawer' as const : 'modal' as const;
        setOverlayNotice(null);
        setFormOverlay({
          formKey, presentation, context, schema: null, error: null,
        });
        try {
          const definition = await workApi.getFormDefinition(
            props.identity, formKey);
          const formDef = normalizeFormDefinition(definition, formKey);
          const base = formDef
            ? normalizeUnifiedPageDefinition(formDef, formKey) : null;
          if (!base || !formDef) throw new Error('form definition empty');
          const schema = {
            ...base, modelType: 'form' as const,
            outcomes: formDef.outcomes?.length ? formDef.outcomes
              : [{ value: 'submit',
                  label: { vi: 'Gửi', en: 'Submit' }, primary: true }],
          } as FormSchema;
          setFormOverlay((prev) => (prev && prev.formKey === formKey
            ? { ...prev, schema } : prev));
        } catch (error) {
          setFormOverlay((prev) => (prev && prev.formKey === formKey
            ? { ...prev, error: error instanceof Error
                ? error.message : String(error) } : prev));
        }
        return { formKey, presentation, context };
      }
      case 'submit': {
        ctx.submitForm?.(action.outcomeValue);
        return { outcome: action.outcomeValue ?? 'primary' };
      }
      case 'exportReport': {
        // R107: Report là action export của Page — filter context từ
        // parameters, PDF xem preview rồi tải, định dạng khác tải thẳng.
        const reportKey = action.reportKey?.trim();
        if (!reportKey) throw new Error('exportReport requires reportKey');
        const context = resolveParams(action.parameters);
        const format = action.exportFormat ?? 'PDF';
        const [{ designApi }, { parseReportDefinition, renderReport }] =
          await Promise.all([
            import('../api/design'),
            import('../reportdesigner/reportApi'),
          ]);
        const model = await designApi.getModel(
          props.identity, reportKey, 'report');
        const definition = parseReportDefinition(
          model.content ?? null, reportKey, model.name ?? reportKey);
        if (!definition) throw new Error('report definition empty');
        const blob = await renderReport(
          props.identity, 'export', definition, format, context);
        const url = URL.createObjectURL(blob);
        if (format === 'PDF') {
          setReportPreview({ reportKey, url, format, context });
        } else {
          const anchor = document.createElement('a');
          anchor.href = url;
          anchor.download = `${reportKey}.${format.toLowerCase()}`;
          anchor.click();
          window.setTimeout(() => URL.revokeObjectURL(url), 4000);
          setOverlayNotice(props.locale === 'en'
            ? `Exported ${reportKey}.${format.toLowerCase()}`
            : `Đã xuất ${reportKey}.${format.toLowerCase()}`);
        }
        return { reportKey, format, context };
      }
      default:
        throw new Error(tr('form.unsupportedAction'));
    }
  }, [applyAssignments, componentRefOf, currentValues, exprOptions, navigate,
    props.identity, props.locale, props.schema, scopeOf]);

  const runActions = useCallback<Ctx['runActions']>(
    async (component, actions, extraScope) => {
      const result = await runActionChain(actions,
        (action) => executeAction(component, action, extraScope));
      return {
        ok: result.error === undefined,
        error: result.error,
        results: result.results,
      };
    }, [executeAction]);
  runActionsRef.current = runActions;

  // R100 onLoad cấp form/page: chạy một lần cho mỗi definition
  // (key + nội dung chuỗi) sau khi mount, kể cả xem thử trong
  // designer; sửa chuỗi trong designer thì chạy lại bản mới.
  const onLoadGuardRef = useRef('');
  useEffect(() => {
    const actions = props.schema.onLoad;
    if (!actions?.length) return;
    const guardKey = `${props.schema.key}:${JSON.stringify(actions)}`;
    if (onLoadGuardRef.current === guardKey) return;
    onLoadGuardRef.current = guardKey;
    const host: FormComponent = {
      id: '__onLoad', type: 'button',
      label: { vi: 'Khi mở', en: 'On load' },
    };
    void runActionsRef.current(host, actions).then((result) => {
      if (!result.ok && result.error) {
        handlersRef.current?.onApiError?.(result.error);
      }
    });
  }, [props.schema]);

  // Nối element bản ghi: chọn dòng ghi selectionVariable (chi
  // tiết/nút kề bên đọc cùng biến tự nạp), events chạy chuỗi
  // FormAction như onChange (reload element đích), refreshOn của
  // valueSource khớp loại sự kiện thì nạp lại.
  const runRecordEvents = useCallback((
    component: FormComponent,
    actions: FormAction[] | undefined,
  ) => {
    if (!actions?.length) return;
    void runActionsRef.current(component, actions).then((result) => {
      if (!result.ok && result.error) {
        handlersRef.current?.onApiError?.(result.error);
      }
    });
  }, []);
  const bumpRecordRefresh = useCallback((kind: RefreshTrigger) => {
    setRecordRefresh((prev) => ({ tick: prev.tick + 1, kind }));
  }, []);
  const recordCallbacks = useMemo<RecordBindingCallbacks>(() => ({
    onSelectionChange: (component, ids) => {
      const config = effectiveRecordListConfig(component);
      if (config.selectionVariable) {
        const value = selectionValue(config.selectable, ids);
        if (value !== undefined) {
          void applyAssignments(
            { [config.selectionVariable]: value }, component.id);
        }
      }
      bumpRecordRefresh('rowSelect');
      runRecordEvents(component, component.events?.onRowSelect);
    },
    onActionDone: (component) => {
      bumpRecordRefresh('actionDone');
      runRecordEvents(component, component.events?.onActionDone);
    },
    onRecordSaved: (component) => {
      bumpRecordRefresh('recordSaved');
      runRecordEvents(component, component.events?.onRecordSaved);
    },
  }), [applyAssignments, bumpRecordRefresh, runRecordEvents]);

  const validateBeforeAction = useCallback(
    async (): Promise<FieldValidationError[]> => {
      const vals = currentValues();
      const fieldErrors = validateComponents(
        props.schema.components, vals, props.locale, exprOptions);
      // Hiện lỗi dưới field qua rules antd + validationPanel.
      await form.validateFields().catch(() => undefined);
      if (fieldErrors.length > 0) {
        const grouped = new Map<string, string[]>();
        for (const error of fieldErrors) {
          const name = error.variable ?? error.componentId ?? '';
          grouped.set(name, [...(grouped.get(name) ?? []), error.message]);
        }
        setErrors([...grouped.entries()]
          .map(([name, messages]) => ({ name, errors: messages })));
        setSubmitAttempt((attempt) => attempt + 1);
        if ((props.schema.validationDisplay ?? 'toast') !== 'inline') Modal.warning({
          centered: true,
          title: tr('form.validationTitle'),
          content: fieldErrors.slice(0, 8).map((e) => e.message).join('\n'),
        });
        const first = fieldErrors.find((error) => error.variable);
        if (first?.variable) {
          try {
            form.scrollToField(first.variable, { behavior: 'smooth' });
            form.focusField?.(first.variable);
          } catch { /* field trong wizard/tab chưa render */ }
        }
      } else {
        setErrors([]);
      }
      return fieldErrors;
    }, [currentValues, exprOptions, form, props.locale, props.schema]);

  const pendingUploadersRef = useRef(new Map<string, PendingUploader>());
  const registerPendingUploader = useCallback((
    componentId: string, uploader: PendingUploader | null,
  ) => {
    if (uploader) pendingUploadersRef.current.set(componentId, uploader);
    else pendingUploadersRef.current.delete(componentId);
  }, []);
  const runtimeScope = runtimeScopeFrom(
    props.submitUrl, { ...initial, ...values }, props.identity.user);

  const ctx: Ctx = {
    identity: props.identity,
    locale: props.locale,
    schema: props.schema,
    exprOptions,
    values,
    form,
    handlers: props.handlers,
    errors,
    submitAttempt,
    setValues: (updater) => setValues(updater(valuesRef.current)),
    pageContext,
    userGroups,
    reloadKeys,
    runActions,
    validateBeforeAction,
    runtimeScope,
    registerPendingUploader,
    recordCallbacks,
  };
  const rootScope: Values = {
    ...values,
    $temp: values,
    $currentUser: pageContext.currentUser,
    $route: pageContext.route,
  };

  const submittingRef = useRef(false);
  const submit = useCallback(async (outcome: FormOutcome) => {
    if (submittingRef.current) return;
    submittingRef.current = true;
    try {
    const url = props.submitUrl ?? formSubmitUrl(props.schema.key);
    if (!outcome.ignoreValidation) {
      // Gate toàn form (subform required, section/container, validation
      // chéo) trước rules antd của field đang render.
      const fieldErrors = validateComponents(
        props.schema.components, currentValues(), props.locale, exprOptions);
      if (fieldErrors.length > 0) {
        const grouped = new Map<string, string[]>();
        for (const error of fieldErrors) {
          const name = error.variable ?? error.componentId ?? '';
          grouped.set(name, [...(grouped.get(name) ?? []), error.message]);
        }
        setErrors([...grouped.entries()]
          .map(([name, messages]) => ({ name, errors: messages })));
        setSubmitAttempt((attempt) => attempt + 1);
        if ((props.schema.validationDisplay ?? 'toast') !== 'inline') {
          Modal.warning({
            centered: true,
            title: tr('form.validationTitle'),
            content: fieldErrors.slice(0, 8)
              .map((e) => e.message).join('\n'),
          });
        }
        // Lỗi phải hiện inline cạnh trường (NN/g errors-in-forms):
        // setErrors một mình chỉ nuôi validationPanel/modal, form không
        // có panel thì bấm outcome im lặng (finding form-page-qa-ui-1).
        await form.validateFields().catch(() => undefined);
        const first = fieldErrors.find((error) => error.variable);
        if (first?.variable) {
          try {
            form.scrollToField(first.variable, { behavior: 'smooth' });
            form.focusField?.(first.variable);
          } catch { /* field trong modal/wizard: modal tự mở qua errors */ }
        }
        return;
      }
      try {
        await form.validateFields();
        setErrors([]);
      } catch (error) {
        const fields = (error as {
          errorFields?: { name: (string | number)[]; errors: string[] }[];
        }).errorFields ?? [];
        setErrors(fields.map((f) => ({
          name: f.name.join('.'), errors: f.errors,
        })));
        setSubmitAttempt((attempt) => attempt + 1);
        // Lỗi tại trường (rules) + toast nêu rõ còn thiếu gì:
        // không im lặng sau khi bấm Hoàn thành (wave1b ui-1).
        if (fields.length > 0) {
          handlersRef.current?.onApiError?.(
            fields.flatMap((f) => f.errors).join(' '));
        }
        if (fields[0]) {
          form.scrollToField(fields[0].name, { behavior: 'smooth' });
          try {
            form.focusField?.(fields[0].name);
          } catch { /* field chưa render (tab/wizard) */ }
        }
        return;
      }
    }
    let current = { ...values, ...form.getFieldsValue(true) };
    setSubmitting(outcome.value);
    // DOC-06 autoupload=false: upload staged files before submit and
    // swap pending refs for real references anywhere in the values.
    if (!outcome.ignorePayload && pendingUploadersRef.current.size > 0) {
      try {
        const uploaded = new Map<string, AttachmentRef>();
        for (const uploader of pendingUploadersRef.current.values()) {
          for (const [localId, ref] of await uploader()) {
            uploaded.set(localId, ref);
          }
        }
        if (uploaded.size > 0) {
          const replacePending = (node: unknown): unknown => {
            if (Array.isArray(node)) return node.map(replacePending);
            if (isRecord(node)) {
              if (node.pending === true
                && typeof node.localId === 'string'
                && uploaded.has(node.localId)) {
                return uploaded.get(node.localId);
              }
              return Object.fromEntries(Object.entries(node)
                .map(([key, value]) => [key, replacePending(value)]));
            }
            return node;
          };
          current = replacePending(current) as Values;
          form.setFieldsValue(current);
          setValues(current);
        }
      } catch (error) {
        setSubmitting('');
        handlersRef.current?.onApiError?.(
          error instanceof Error ? error.message : String(error));
        return;
      }
    }
    const variables = outcome.ignorePayload ? {} : collectPayload(props.schema, current, props.identity.user);
    try {
      const response = await fetch(url, {
        method: 'POST',
        headers: {
          'Content-Type': 'application/json',
          ...identityHeaders(props.identity),
        },
        body: JSON.stringify({ outcome: outcome.value, variables }),
      });
      const text = await response.text().catch(() => '');
      let body: unknown = null;
      try { body = text ? JSON.parse(text) : null; } catch { body = text; }
      const problems = extractProblems(body);
      if (response.ok && outcome.navigationUrl) {
        window.location.assign(outcome.navigationUrl);
      }
      handlersRef.current?.onSubmit?.({
        kind: classifySubmitUrl(url) ?? 'form',
        url,
        ok: response.ok,
        status: response.status,
        body,
        outcome: outcome.value,
        problems: response.ok ? [] : (problems.length > 0 ? problems : [{
          problemId: `HTTP_${response.status}`,
          description: isRecord(body) && typeof body.message === 'string'
            ? body.message : tr('form.requestFailedHTTP', [response.status]),
        }]),
      });
    } catch {
      handlersRef.current?.onSubmit?.({
        kind: classifySubmitUrl(url) ?? 'form',
        url, ok: false, status: 0, body: null,
        problems: [{
          problemId: 'NETWORK_ERROR',
          description: tr('common.cannotConnectToTheBackendCheckThe'),
        }],
      });
    } finally {
      setSubmitting('');
    }
    } finally {
      submittingRef.current = false;
    }
  }, [exprOptions, form, props.identity, props.locale, props.schema,
    props.submitUrl, values, currentValues]);

  ctx.submitForm = (outcomeValue?: string) => {
    const outcome = (outcomeValue
      ? props.schema.outcomes.find((item) => item.value === outcomeValue)
      : undefined)
      ?? props.schema.outcomes.find((item) => item.primary)
      ?? props.schema.outcomes[0];
    if (outcome) void submit(outcome);
  };

  // Dirty-state doanh nghiệp: so với giá trị khởi tạo, bỏ biến tạm.
  const dirty = useMemo(() => diffValues(initial, values, {
    ignoreVariables: ['$temp', '$currentUser', '$route'],
  }), [initial, values]);
  const [draftSavedAt, setDraftSavedAt] = useState('');
  const submitPrimaryRef = useRef(ctx.submitForm);
  submitPrimaryRef.current = ctx.submitForm;
  useEffect(() => {
    const binding = props.schema.enterprise?.saveShortcut;
    if (binding === false) return undefined;
    const onKeyDown = (event: KeyboardEvent) => {
      if (!matchShortcut(event, binding ?? 'ctrl+s')) return;
      event.preventDefault();
      const draftKey = props.schema.enterprise?.draftKey;
      if (draftKey) {
        try {
          const snapshot = createDraftSnapshot(currentValues(), {
            formKey: props.schema.key, userId: props.identity.user,
          });
          window.localStorage.setItem(
            `enterprise-draft:${props.identity.user}:${draftKey}`,
            serializeDraft(snapshot));
          setDraftSavedAt(snapshot.savedAt);
        } catch { /* storage đầy/private mode: không chặn nhập liệu */ }
      } else {
        submitPrimaryRef.current?.();
      }
    };
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, [props.schema, props.identity.user, currentValues]);
  useEffect(() => {
    if (!dirty.isDirty) return undefined;
    const onBeforeUnload = (event: BeforeUnloadEvent) => {
      event.preventDefault();
    };
    window.addEventListener('beforeunload', onBeforeUnload);
    return () => window.removeEventListener('beforeunload', onBeforeUnload);
  }, [dirty.isDirty]);

  return (
    <ConfigProvider
      locale={props.locale === 'vi' ? viVN : enUS}
      theme={{ algorithm: theme.defaultAlgorithm, ...DS_ANTD_THEME }}
    >
      {(props.schema.validationDisplay ?? 'toast') === 'toast' ? (
        <style>{'.flw-validation-toast .ant-form-item-explain{display:none}'}</style>
      ) : null}
      <Form
        className={(props.schema.validationDisplay ?? 'toast') === 'toast'
          ? 'flw-validation-toast' : undefined}
        form={form}
        layout="vertical"
        initialValues={initial}
        onValuesChange={(changed, all) => {
          // Giữ biến chưa đăng ký Form.Item (field masked/hidden theo
          // quyền, biến khởi tạo) — ghi đè bằng all sẽ làm mất giá trị.
          // R117: lưới ảo hoá >50 dòng chỉ mount cửa sổ cuộn; `all`
          // chỉ chứa field đã đăng ký nên ghi đè sẽ cắt mất dòng ngoài
          // cửa sổ (tổng hoá đơn tụt). Lấy store đầy đủ
          // getFieldsValue(true) + merge từng phần tử mảng với giá trị
          // trước để giữ dòng/field chưa mount; độ dài mảng theo store
          // nên xoá dòng thật vẫn xoá.
          const store = form.getFieldsValue(true) as Values;
          const merged: Values = { ...valuesRef.current };
          for (const [key, value] of Object.entries(
            { ...(all as Values), ...store })) {
            const prev = valuesRef.current[key];
            if (Array.isArray(value) && Array.isArray(prev)) {
              merged[key] = value.map((item, index) => (
                isRecord(item) && isRecord(prev[index])
                  ? { ...prev[index], ...Object.fromEntries(
                    Object.entries(item).filter(
                      ([, v]) => v !== undefined)) }
                  : item ?? prev[index]));
            } else {
              merged[key] = value;
            }
          }
          setValues(merged);
          const changedKeys = Object.keys(changed ?? {});
          // Validation chéo: sửa biến nguồn -> revalidate field phụ
          // thuộc đã chạm/có lỗi, lỗi cũ không treo lại.
          for (const component of flatFormComponents(
            props.schema.components)) {
            if (!component.variable || changedKeys.includes(component.variable)) {
              continue;
            }
            const deps = validationDependencies(component, exprOptions);
            if (!deps.some((dep) => changedKeys.includes(dep))) continue;
            if (form.isFieldTouched(component.variable)
              || form.getFieldError(component.variable).length > 0) {
              void form.validateFields([component.variable])
                .catch(() => undefined);
            }
          }
          // onChange của input vừa đổi (guard chống loop/đệ quy).
          void triggerOnChangeFor(changedKeys);
        }}
      >
        {(() => {
          // R117: nút hành động liên tiếp ở đầu form gộp một toolbar
          // duy nhất một hàng (icon+label ngắn), quá 4 nút vào overflow
          // "Thêm" — không rời rạc nhiều hàng như trước.
          const buttonTypes = new Set(['button', 'actionButton',
            'createInstanceButton', 'userEventListenerButton',
            'expressionButton', 'serviceButton']);
          const leading = [];
          for (const component of props.schema.components) {
            if (!buttonTypes.has(component.type)
              || effectiveComponentType(component) !== component.type
              || !isVisible(component, rootScope, props.identity.user,
                ctx.exprOptions)
              || !hasButtonPermission(component, ctx.userGroups)
              || (props.schema.modelType !== 'page'
                && isDuplicateOutcomeButton(
                  component, props.schema.outcomes))) break;
            leading.push(component);
          }
          if (leading.length < 2) return null;
          const visibleButtons = leading.slice(0, 4);
          const overflowButtons = leading.slice(4);
          return (
            <div data-form-toolbar="true" role="toolbar"
              style={{ display: 'flex', gap: 6, flexWrap: 'nowrap',
                overflowX: 'auto', alignItems: 'center', padding: '6px 8px',
                marginBottom: 10, background: '#fafafa',
                border: '1px solid #e8e8e8', borderRadius: 8,
                scrollbarWidth: 'none' }}>
              <style>{`.flw-toolbar-btn .ant-btn{height:28px;padding:0 10px;font-size:13px;white-space:nowrap}`}</style>
              {visibleButtons.map((component) => (
                <span key={component.id} className="flw-toolbar-btn"
                  style={{ flex: 'none' }}>
                  {renderComponent(ctx, component, rootScope, null)}
                </span>
              ))}
              {overflowButtons.length > 0 ? (
                <Dropdown trigger={['click']} popupRender={() => (
                  <div data-form-toolbar-overflow="true"
                    style={{ display: 'flex', flexDirection: 'column',
                      gap: 6, padding: 8, background: '#fff',
                      border: '1px solid #e8e8e8', borderRadius: 8,
                      boxShadow: '0 6px 16px rgba(0,0,0,0.12)' }}>
                    {overflowButtons.map((component) => (
                      <span key={component.id} className="flw-toolbar-btn">
                        {renderComponent(ctx, component, rootScope, null)}
                      </span>
                    ))}
                  </div>
                )}>
                  <Button size="small" icon={<MoreOutlined />}
                    data-form-toolbar-more="true">
                    {tr('form.toolbarMore')}
                  </Button>
                </Dropdown>
              ) : null}
            </div>
          );
        })()}
        <Row gutter={[16, 4]}>
          {props.schema.components
            .filter((_component, index) => {
              // Bỏ các nút đầu form đã hoist vào toolbar phía trên.
              const buttonTypes = new Set(['button', 'actionButton',
                'createInstanceButton', 'userEventListenerButton',
                'expressionButton', 'serviceButton']);
              let leadingCount = 0;
              for (const item of props.schema.components) {
                if (!buttonTypes.has(item.type)
                  || effectiveComponentType(item) !== item.type
                  || !isVisible(item, rootScope, props.identity.user,
                    ctx.exprOptions)
                  || !hasButtonPermission(item, ctx.userGroups)
                  || (props.schema.modelType !== 'page'
                    && isDuplicateOutcomeButton(
                      item, props.schema.outcomes))) break;
                leadingCount += 1;
              }
              return leadingCount < 2 || index >= leadingCount;
            })
            .map((component) => (
            <Col
              key={component.id} xs={24} md={layoutSpan(component) * 2}
              style={{
                ...(layoutOffset(component) > 0
                  ? { marginLeft: `${(layoutOffset(component) / 12) * 100}%` }
                  : {}),
                ...(component.type === 'sidePanel'
                  || component.type === 'navigationBar'
                  || component.type === 'commandBar'
                  ? { display: 'flex', flexDirection: 'column' as const,
                    minHeight: 0, minWidth: 0 } : {}),
              }}
            >
              {renderComponent(ctx, component, rootScope, null)}
            </Col>
          ))}
        </Row>
        {props.schema.enterprise?.showDirty !== false
          && draftSavedAt ? (
          <Space data-form-outcomes style={{ marginTop: 16, display: 'flex', justifyContent: 'flex-end', position: 'sticky', bottom: 0, background: 'var(--ds-surface, #fff)', padding: '10px 0', borderTop: '1px solid #f0f0f0', zIndex: 5 }} wrap>
            {draftSavedAt ? (
              <Tag data-draft-saved="true">
                {props.locale === 'vi' ? 'Đã lưu nháp' : 'Draft saved'}
                {' '}{draftSavedAt.slice(11, 19)}
              </Tag>
            ) : null}
          </Space>
          ) : null}
        {overlayNotice && (
          <Alert type="success" showIcon closable message={overlayNotice}
            style={{ marginTop: 12 }} data-overlay-notice="true"
            onClose={() => setOverlayNotice(null)} />
        )}
        {props.schema.modelType !== 'page' && props.schema.outcomes.length > 0 ? (
          <Space data-form-outcomes style={{ marginTop: 16, display: 'flex', justifyContent: 'flex-end', position: 'sticky', bottom: 0, background: 'var(--ds-surface, #fff)', padding: '10px 0', borderTop: '1px solid #f0f0f0', zIndex: 5 }} wrap>
            {props.schema.outcomes
              .filter((outcome) => evaluateCondition(outcome.visibleWhen, values, true, exprOptions))
              .map((outcome) => (
              <Button
                key={outcome.value}
                className={['flw-outcome-btn', styleClassName(outcome.styleClass)]
                  .filter(Boolean).join(' ')}
                type={outcome.primary ? 'primary' : 'default'}
                danger={outcome.ignoreValidation}
                disabled={!evaluateCondition(outcome.enabledWhen, values, true, exprOptions)}
                data-optional-form={outcome.optionalOutcomeFormKey}
                loading={submitting === outcome.value}
                aria-label={resolveLabel(outcome.label, props.locale)}
                onClick={() => void submit(outcome)}
              >
                {resolveLabel(outcome.label, props.locale)}
              </Button>
            ))}
          </Space>
        ) : null}
      </Form>
      {formOverlay && (() => {
        const close = () => setFormOverlay(null);
        const title = formOverlay.schema
          ? resolveLabel(formOverlay.schema.name, props.locale)
            || formOverlay.formKey
          : formOverlay.formKey;
        const body = (
          <div data-form-overlay={formOverlay.presentation}
            data-form-key={formOverlay.formKey}
            data-form-context={JSON.stringify(formOverlay.context)}>
            {Object.keys(formOverlay.context).length > 0 && (
              <p className="muted" style={{ marginTop: 0, fontSize: 12.5 }}>
                {Object.entries(formOverlay.context)
                  .map(([k, v]) => `${k}: ${String(v)}`).join(' · ')}
              </p>
            )}
            {formOverlay.error && (
              <Alert type="error" showIcon message={formOverlay.error} />
            )}
            {!formOverlay.error && !formOverlay.schema && (
              <Spin />
            )}
            {formOverlay.schema && (
              <AntdFormView key={formOverlay.nonce ?? 0} identity={props.identity}
                schema={formOverlay.schema} locale={props.locale}
                initialData={formOverlay.context}
                pageContext={pageContext}
                handlers={{
                  onApiError: (m) => handlersRef.current?.onApiError?.(m),
                  onSubmit: (result) => {
                    handlersRef.current?.onSubmit?.(result);
                    if (!result.ok) return;
                    if (result.outcome === 'saveAndNew') {
                      // XAF Save and New: giữ form, reset trắng.
                      setFormOverlay((prev) => prev ? {
                        ...prev, context: {}, nonce: (prev.nonce ?? 0) + 1,
                      } : prev);
                      setOverlayNotice(props.locale === 'en'
                        ? 'Saved. New record ready.'
                        : 'Đã lưu. Sẵn sàng tạo bản ghi mới.');
                      return;
                    }
                    // Submit xong: đóng + thông báo + refresh Page.
                    close();
                    setOverlayNotice(props.locale === 'en'
                      ? 'Form submitted. Page data refreshed.'
                      : 'Đã gửi biểu mẫu. Dữ liệu trang đã làm mới.');
                    setReloadKeys((prev) => {
                      const next = { ...prev };
                      for (const c of flatFormComponents(
                        props.schema.components)) {
                        next[c.id] = (next[c.id] ?? 0) + 1;
                      }
                      return next;
                    });
                    setRecordRefresh((prev) => ({
                      tick: prev.tick + 1, kind: 'recordSaved',
                    }));
                  },
                }} />
            )}
          </div>
        );
        return formOverlay.presentation === 'drawer' ? (
          <Drawer open title={title} width="min(980px, 94vw)" onClose={close}
            destroyOnHidden>
            {body}
          </Drawer>
        ) : (
          <Modal open title={title} width={720} footer={null}
            onCancel={close} destroyOnHidden>
            {body}
          </Modal>
        );
      })()}
      {reportPreview && (
        <Modal open width={900} footer={null}
          title={`${reportPreview.reportKey} · ${reportPreview.format}`}
          onCancel={() => {
            URL.revokeObjectURL(reportPreview.url);
            setReportPreview(null);
          }} destroyOnHidden>
          <div data-report-preview={reportPreview.reportKey}
            data-report-context={JSON.stringify(reportPreview.context)}>
            {Object.keys(reportPreview.context).length > 0 && (
              <p className="muted" style={{ marginTop: 0, fontSize: 12.5 }}>
                {Object.entries(reportPreview.context)
                  .map(([k, v]) => `${k}: ${String(v)}`).join(' · ')}
              </p>
            )}
            <div data-report-pdf-canvas>
              <Suspense fallback={<Spin />}>
                <PdfViewerAdapter src={reportPreview.url} height={620}
                  toolbar initialPage={1}
                  label={reportPreview.reportKey} />
              </Suspense>
            </div>
            <Space style={{ marginTop: 12 }}>
              <Button type="primary" href={reportPreview.url}
                download={`${reportPreview.reportKey}.pdf`}>
                {props.locale === 'en' ? 'Download PDF' : 'Tải PDF'}
              </Button>
            </Space>
          </div>
        </Modal>
      )}
    </ConfigProvider>
  );
}, (prev, next) => prev.identity === next.identity
  && prev.schema === next.schema
  && prev.locale === next.locale
  && prev.submitUrl === next.submitUrl
  && prev.initialData === next.initialData);
