import { t as tr } from '../i18n';
import {
  Datasource, FormComponent, FormSchema, expressionSemanticsOf,
  isDisplayComponent, LegacyDatasource, Locale, PageSort, resolveLabel,
} from './schema';
import { evaluateCondition, isEmptyValue } from './wizard';
import { ExpressionOptions, tryEvaluateExpression } from './expression';
import { attachmentPayload } from './attachment';
import { canonicalPollingSeconds } from './listViewPanel';

// Adapter thuần cho renderer antd: schema riêng vẫn là nguồn sự thật.
// Không import antd/React ở đây để unit test nhanh.

export type Values = Record<string, unknown>;

export function normalizeDatasource(
  datasource: Datasource | LegacyDatasource | undefined,
): Datasource | undefined {
  if (!datasource) return undefined;
  if ('type' in datasource) return datasource;
  const { kind, ...rest } = datasource;
  return { ...rest, type: kind } as Datasource;
}

export function parseFormDefinition(
  text: string,
): { schema: FormSchema | null; error: string | null } {
  try {
    const parsed: unknown = JSON.parse(text);
    if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) {
      return { schema: null, error: tr('form.definitionMustBeAJSONObject') };
    }
    const record = parsed as Record<string, unknown>;
    if (typeof record.key !== 'string' || !Array.isArray(record.components)) {
      return { schema: null, error: tr('form.definitionIsMissingKeyOrComponents') };
    }
    // C4 forward-compat: giữ TOÀN BỘ top-level như đã gõ (kể cả
    // allowedGroups/version/description/enterprise và field chưa
    // biết của bản mới hơn) để JSON round-trip diff rỗng; chỉ chuẩn
    // hoá field UI dựa vào kiểu (allowedGroups string[], name/outcomes
    // mặc định). Validator server vẫn là cổng cuối khi Xuất bản.
    return {
      schema: {
        ...record,
        key: record.key,
        name: (record.name as FormSchema["name"]) ?? record.key,
        components: record.components as FormComponent[],
        outcomes: Array.isArray(record.outcomes)
          ? (record.outcomes as FormSchema["outcomes"]) : [],
        ...(Array.isArray(record.allowedGroups)
          ? { allowedGroups: record.allowedGroups.filter(
              (group): group is string =>
                typeof group === "string" && group.trim() !== "") }
          : {}),
      } as FormSchema,
      error: null,
    };
  } catch (error) {
    // Không lộ SyntaxError thô (tiếng Anh kỹ thuật) lên UI: chỉ nêu
    // JSON chưa hợp lệ + dòng/cột nếu trích được vị trí.
    const message = error instanceof Error ? error.message : "";
    const position = /position (\d+)/.exec(message);
    if (position) {
      const upto = text.slice(0, Number(position[1]));
      const lines = upto.split("\n");
      return {
        schema: null,
        error: tr('form.definitionJsonInvalid',
          [lines.length, lines[lines.length - 1].length + 1]),
      };
    }
    return { schema: null, error: tr('form.definitionJsonInvalidPlain') };
  }
}

/** Script actionButton an toàn: chỉ gán literal, không eval. */
export function parseScriptAction(
  script: string | undefined,
): Record<string, string | number | boolean | null> | null {
  if (!script || !script.trim()) return null;
  const assignments: Record<string, string | number | boolean | null> = {};
  const pattern = /^\s*([A-Za-z_$][A-Za-z0-9_$]*)\s*=\s*(?:'((?:\\.|[^'\\])*)'|"((?:\\.|[^"\\])*)"|(-?\d+(?:\.\d+)?)|(true|false|null))\s*$/;
  for (const part of script.split(/[;\n]/)) {
    if (!part.trim()) continue;
    const match = pattern.exec(part);
    if (!match) return null;
    const [, variable, single, double, number, keyword] = match;
    assignments[variable] = single !== undefined
      ? single.replace(/\\(.)/g, '$1')
      : double !== undefined
        ? double.replace(/\\(.)/g, '$1')
        : number !== undefined
          ? Number(number)
          : keyword === 'null' ? null : keyword === 'true';
  }
  return Object.keys(assignments).length > 0 ? assignments : null;
}

export function pageSortsParam(sorts: PageSort[] | undefined): string {
  return (sorts ?? [])
    .filter((s) => /^[A-Za-z_$][A-Za-z0-9_$]*$/.test(s.field))
    .map((s) => `${s.field}:${s.direction === 'desc' ? 'desc' : 'asc'}`)
    .join(',');
}

export function isVisible(
  c: FormComponent, values: Values, currentUser = '',
  options?: ExpressionOptions,
): boolean {
  const scoped = { ...values, __flwCurrentUser: currentUser };
  return evaluateCondition(c.visibleWhen, scoped, true, options);
}

/**
 * P2-T3: MỘT nguồn sự thật precedence Hiện/Bật/Bắt buộc, khớp
 * validateComponents (validation.ts) và backend suppressRequired:
 *   ignored > ẩn (visibleWhen sai) > tắt (disabled tĩnh, enabledWhen
 *   sai, hoặc container/section cha tắt) > bắt buộc (required tĩnh
 *   HOẶC requiredWhen đúng).
 * Field ẩn/tắt/bỏ-qua không bao giờ bắt buộc; required tĩnh không
 * bị requiredWhen sai huỷ (OR, không phải ghi đè).
 */
export interface ComponentState {
  visible: boolean;
  enabled: boolean;
  required: boolean;
}

export function resolveComponentState(
  c: FormComponent, values: Values,
  inherited: { visible?: boolean; enabled?: boolean } = {},
  currentUser = '', options?: ExpressionOptions,
): ComponentState {
  const visible = !c.ignored
    && inherited.visible !== false
    && isVisible(c, values, currentUser, options);
  const enabled = visible
    && inherited.enabled !== false
    && !isDisabled(c, values, options);
  const required = enabled && (Boolean(c.required)
    || (c.requiredWhen
      ? evaluateCondition(c.requiredWhen, values, false, options)
      : false));
  return { visible, enabled, required };
}

export function isRequired(
  c: FormComponent, values: Values, options?: ExpressionOptions,
): boolean {
  return resolveComponentState(c, values, {}, '', options).required;
}

export function isDisabled(
  c: FormComponent, values: Values, options?: ExpressionOptions,
): boolean {
  if (c.disabled) return true;
  return c.enabledWhen
    ? !evaluateCondition(c.enabledWhen, values, true, options) : false;
}

/** Section (tab/bước/mục): visibleWhen ẩn cả mục (khớp backend submit),
 *  enabledWhen/disabled làm con chỉ đọc + không bắt required. */
export interface FormSectionLike {
  visibleWhen?: FormComponent['visibleWhen'];
  enabledWhen?: FormComponent['enabledWhen'];
  disabled?: boolean;
}

export function isSectionVisible(
  section: FormSectionLike, values: Values, currentUser = '',
  options?: ExpressionOptions,
): boolean {
  const scoped = { ...values, __flwCurrentUser: currentUser };
  return evaluateCondition(section.visibleWhen, scoped, true, options);
}

export function isSectionDisabled(
  section: FormSectionLike, values: Values, options?: ExpressionOptions,
): boolean {
  if (section.disabled) return true;
  return section.enabledWhen
    ? !evaluateCondition(section.enabledWhen, values, true, options) : false;
}

function collectFrom(
  components: FormComponent[], source: Values, out: Values,
  currentUser: string, conditionScope: Values = source,
  options?: ExpressionOptions,
): void {
  for (const c of components) {
    if (c.ignored) continue;
    if (!isVisible(c, conditionScope, currentUser, options)) continue;
    if (c.type === 'panel' || c.type === 'modal' || c.type === 'sidePanel') {
      collectFrom(
        c.components ?? [], source, out, currentUser, conditionScope, options);
      continue;
    }
    const sections = c.type === 'tabs' ? c.tabs
      : c.type === 'wizard' ? c.steps
        : (c.type === 'accordion' || c.type === 'splitter')
          ? c.sections : undefined;
    if (sections) {
      for (const s of sections) {
        // Section ẩn: backend loại biến con khi submit, payload khớp.
        if (!isSectionVisible(s, conditionScope, currentUser, options)) continue;
        collectFrom(
          s.components, source, out, currentUser, conditionScope, options);
      }
      continue;
    }
    if (c.type === 'subform' && c.variable) {
      const raw = source[c.variable];
      const collectRow = (row: unknown): Values => {
        const rowSource: Values = (row && typeof row === 'object'
          && !Array.isArray(row)) ? row as Values : {};
        const rowOut: Values = {};
        // Con đọc giá trị từ chính dòng (kể cả container/subform lồng);
        // điều kiện thấy thêm biến ngoài qua conditionScope.
        collectFrom(c.components ?? [], rowSource, rowOut, currentUser,
          { ...conditionScope, ...rowSource }, options);
        return rowOut;
      };
      out[c.variable] = c.repeat
        ? (Array.isArray(raw) ? raw : []).map(collectRow)
        : collectRow(raw);
      continue;
    }
    if (!c.variable || isDisplayComponent(c.type)) continue;
    if (c.variable in source && source[c.variable] !== undefined) {
      // DOC-06: file variable as contract reference(s); pending
      // (autoupload=false, not yet uploaded) entries never submit.
      out[c.variable] = c.type === 'file'
        ? attachmentPayload(c, source[c.variable])
        : source[c.variable];
    }
  }
}

/** Payload submit: chỉ biến bound, visible, không ignored/display. */
export function collectPayload(
  schema: FormSchema, values: Values, currentUser = '',
): Values {
  const out: Values = {};
  collectFrom(schema.components, values, out, currentUser, values, {
    semanticsVersion: expressionSemanticsOf(schema),
  });
  return out;
}

/** Mọi name path cần validate cho một nhóm component (wizard step). */
export function fieldNames(
  components: FormComponent[], values: Values, options?: ExpressionOptions,
): string[] {
  const names: string[] = [];
  const walk = (list: FormComponent[]) => {
    for (const c of list) {
      if (!isVisible(c, values, '', options)) continue;
      if (c.type === 'panel' || c.type === 'modal' || c.type === 'sidePanel') walk(c.components ?? []);
      else if (c.type === 'tabs') c.tabs?.forEach((t) => {
        if (isSectionVisible(t, values, '', options)) walk(t.components);
      });
      else if (c.type === 'accordion' || c.type === 'splitter') c.sections?.forEach((s) => {
        if (isSectionVisible(s, values, '', options)) walk(s.components);
      });
      else if (c.type === 'wizard') c.steps?.forEach((s) => {
        if (isSectionVisible(s, values, '', options)) walk(s.components);
      });
      else if (c.variable && !isDisplayComponent(c.type) && c.type !== 'hidden') {
        names.push(c.variable);
      }
    }
  };
  walk(components);
  return names;
}

export const ALL_COMPONENT_TYPES = [
  'text', 'number', 'select', 'textarea', 'hidden', 'date', 'radio',
  'checkbox', 'switch', 'file', 'userPicker', 'subform', 'richText', 'queryBuilder',
  'signature', 'slider', 'password', 'checkboxGroup', 'multiSelect',
  'heading', 'label', 'divider', 'image', 'badge', 'progress', 'panel',
  'tabs', 'wizard', 'accordion', 'modal', 'alert', 'actionButton', 'chart',
  'validationPanel', 'taskList', 'processList', 'caseList',
  'documentGallery', 'pdfViewer', 'queryTable', 'blankSpace', 'textDisplay',
  'textList', 'groupOfPeople', 'iframe', 'masterDetail',
  'button', 'link', 'list', 'person', 'createInstanceButton',
  'userEventListenerButton', 'expressionButton', 'serviceButton',
  'dataObjectSelect', 'dataObjectTable', 'serviceModelSelect',
  'serviceModelTable', 'attachmentList', 'imageGallery',
  'datatable', 'kpi', 'scopeDetail', 'work-action', 'record',
  'lookup', 'tagbox', 'treeSelect', 'masked', 'currency', 'dateRange',
  'gridData', 'propertyGrid', 'splitter',
  'savedView', 'activityTimeline', 'approvalChecklist', 'importWizard',
  'auditDiff', 'notificationCenter',
  'cardList', 'smartInput', 'barcode', 'mapPicker', 'unitDuration',
  'codeEditor',
  'miniChart', 'orgChart', 'chatThread', 'a11yToolbar',
  'kanban', 'calendar',
  'navigationBar', 'recordSummary', 'mediaViewer', 'operationsPanel',
  'commandBar', 'sidePanel', 'allocationPanel', 'ledgerHistory',
] as const;

export function staticOptions(
  ds: Datasource | undefined, locale: Locale,
): { label: string; value: string }[] {
  if (!ds || ds.type !== 'static') return [];
  return ds.options.map((o) => ({ label: resolveLabel(o.label, locale), value: o.value }));
}

export { isEmptyValue };

/** Biến bound sẽ vào payload (không display/ignored), phẳng qua container. */
export function formVariables(schema: FormSchema): string[] {
  const probe: Values = {};
  const collect = (list: FormComponent[]) => {
    for (const c of list) {
      if (c.type === 'panel' || c.type === 'modal' || c.type === 'sidePanel') collect(c.components ?? []);
      else if (c.type === 'tabs') c.tabs?.forEach((t) => collect(t.components));
      else if (c.type === 'wizard') c.steps?.forEach((s) => collect(s.components));
      else if (c.type === 'accordion' || c.type === 'splitter') c.sections?.forEach((s) => collect(s.components));
      else if (c.variable && !c.ignored && !isDisplayComponent(c.type)) {
        probe[c.variable] = probe[c.variable] ?? null;
      }
    }
  };
  collect(schema.components);
  return Object.keys(probe);
}

/** link an toàn: chỉ http/https/mailto/tel hoặc đường dẫn tương đối
 *  (/ # ? ./ ../). {variable}/${variable} thay bằng giá trị form (encode).
 *  Trả null nếu href rỗng hoặc scheme nguy hiểm (javascript:/data:...). */
export function safeHref(
  href: string | undefined, values: Values = {},
): string | null {
  if (!href || !href.trim()) return null;
  const substituted = href.trim().replace(
    /\$\{(\w+)\}|\{(\w+)\}/g,
    (_match, a: string | undefined, b: string | undefined) =>
      encodeURIComponent(String(values[a ?? b ?? ''] ?? '')),
  );
  if (/^(https?:\/\/|mailto:|tel:)/i.test(substituted)) return substituted;
  if (/^(\/(?!\/)|#|\?|\.\/|\.\.\/)/.test(substituted)) return substituted;
  return null;
}

/** Body POST /api/forms/actions/create-instance; null khi chưa cấu hình
 *  definitionKey. variables đã lọc sẵn bằng collectPayload ở renderer. */
export function createInstancePayload(
  component: FormComponent, variables: Values,
): { kind: 'process' | 'case'; key: string; variables: Values } | null {
  const key = component.definitionKey?.trim();
  if (!key) return null;
  return {
    kind: component.instanceKind === 'case' ? 'case' : 'process',
    key,
    variables,
  };
}

/** Body POST /api/forms/actions/user-event; caseInstanceId lấy từ biến
 *  cấu hình (caseInstanceIdVariable) hoặc biến 'caseInstanceId'.
 *  Null khi thiếu caseInstanceId hoặc planItemDefinitionId. */
export function userEventPayload(
  component: FormComponent, values: Values,
): { caseInstanceId: string; planItemDefinitionId: string } | null {
  const planItemDefinitionId = component.planItemDefinitionId?.trim();
  const raw = values[component.caseInstanceIdVariable?.trim() || 'caseInstanceId'];
  const caseInstanceId = raw === null || raw === undefined ? '' : String(raw).trim();
  if (!planItemDefinitionId || !caseInstanceId) return null;
  return { caseInstanceId, planItemDefinitionId };
}

/** Body gọi service registry (endpoint datasource hiện có) cho
 *  serviceButton/button action service: ưu tiên action, sau đó datasource
 *  serviceRegistry. Null khi chưa cấu hình đủ service/operation key. */
export function serviceRequestBody(
  component: FormComponent,
): { serviceKey: string; operationKey: string; parameters: Record<string, unknown> } | null {
  const action = component.action;
  if (action?.kind === 'service' && action.serviceKey && action.operationKey) {
    return {
      serviceKey: action.serviceKey,
      operationKey: action.operationKey,
      parameters: action.parameters ?? {},
    };
  }
  const ds = normalizeDatasource(component.datasource);
  if (ds?.type === 'serviceRegistry' && ds.serviceKey && ds.operationKey) {
    return {
      serviceKey: ds.serviceKey,
      operationKey: ds.operationKey,
      parameters: ds.parameters ?? {},
    };
  }
  // Key trần trên component (contract backend): chạy như datasource.
  if (component.serviceKey?.trim() && component.operationKey?.trim()) {
    return {
      serviceKey: component.serviceKey.trim(),
      operationKey: component.operationKey.trim(),
      parameters: component.parameters ?? {},
    };
  }
  return null;
}

/** Datasource hiệu dụng của component select/table: dataObjectSelect/
 *  dataObjectTable chỉ khai definitionKey thì suy ra datasource dataObject. */
export function effectiveDatasource(
  component: FormComponent,
): Datasource | undefined {
  const ds = normalizeDatasource(component.datasource);
  if (ds) return ds;
  if ((component.type === 'dataObjectSelect'
    || component.type === 'dataObjectTable')
    && component.definitionKey?.trim()) {
    return { type: 'dataObject', definitionKey: component.definitionKey.trim() };
  }
  // serviceModelTable/serviceButton khai key trần: suy datasource service.
  if (component.serviceKey?.trim() && component.operationKey?.trim()) {
    return {
      type: 'serviceRegistry',
      serviceKey: component.serviceKey.trim(),
      operationKey: component.operationKey.trim(),
      parameters: component.parameters,
    };
  }
  return undefined;
}

/** Datasource đã cấu hình đủ key để gọi backend chưa (static luôn đủ);
 *  chưa đủ thì renderer hiện rỗng thay vì gọi API với key rỗng. */
export function isDatasourceComplete(ds: Datasource | undefined): boolean {
  if (!ds) return false;
  if (ds.type === 'static') return true;
  if (ds.type === 'masterData') return Boolean(ds.collectionKey?.trim());
  if (ds.type === 'dataObject') return Boolean(ds.definitionKey?.trim());
  if (ds.type === 'dictionary') {
    return Boolean(ds.dictionaryKey?.trim() && ds.typeName?.trim());
  }
  if (ds.type === 'record') return Boolean(ds.typeKey?.trim());
  if (ds.type === 'registry') return Boolean(ds.sourceId?.trim());
  return Boolean(ds.serviceKey?.trim() && ds.operationKey?.trim());
}

/** iframe an toàn: https hoặc đường dẫn tương đối nội bộ (/x, ./x, ../x,
 *  x/y). Chặn http (mixed-content), //evil, javascript:/data: và backslash. */
export function safeIframeSrc(src: string | undefined): string | null {
  if (!src || !src.trim()) return null;
  const target = src.trim();
  if (target.includes('\\')) return null;
  if (/^https:\/\//i.test(target)) return target;
  if (/^(\/(?!\/)|\.\/|\.\.\/)/.test(target)) return target;
  // Tương đối trần "embed/x": không scheme, không bắt đầu bằng //.
  if (!/^[A-Za-z][A-Za-z0-9+.-]*:/.test(target) && !target.startsWith('//')) {
    return target;
  }
  return null;
}

/** Trần/sàn cấu hình runtime: polling tối thiểu 5s (chống hammer),
 *  height/maxRows có trần để layout/danh sách không vỡ. */
export function clampPollingSeconds(
  value: number | undefined,
): number | undefined {
  // Một nguồn giới hạn với panel/normalize (listViewPanel): 5..3600.
  return canonicalPollingSeconds(value);
}

export function clampHeight(
  value: number | undefined, fallback: number,
): number {
  if (typeof value !== 'number' || !Number.isFinite(value) || value <= 0) {
    return fallback;
  }
  return Math.max(40, Math.min(1200, Math.round(value)));
}

export function clampMaxRows(
  value: number | undefined, fallback: number,
): number {
  if (typeof value !== 'number' || !Number.isFinite(value) || value <= 0) {
    return fallback;
  }
  return Math.max(1, Math.min(200, Math.round(value)));
}

/** Giá trị hiển thị dạng text: object/array không thành [object Object]. */
export function formatDisplayValue(value: unknown): string {
  if (value === null || value === undefined) return '';
  if (typeof value === 'boolean') return value ? '✓' : '—';
  if (Array.isArray(value)) {
    return value.map((item) => formatDisplayValue(item))
      .filter(Boolean).join(', ');
  }
  if (typeof value === 'object') {
    const entries = Object.entries(value as Record<string, unknown>)
      .filter(([, v]) => v !== null && v !== undefined && v !== '');
    if (entries.length === 0) return '';
    return entries.map(([key, v]) => (typeof v === 'object'
      ? `${key}: ${JSON.stringify(v)}`
      : `${key}: ${formatDisplayValue(v)}`)).join(' · ');
  }
  return String(value);
}

/** Resolve {{expr}} trong text hiển thị; kết quả object format an toàn. */
export function resolveDisplayText(
  text: string, scope: Values, options?: ExpressionOptions,
): string {
  return text.replace(/\{\{([\s\S]+?)\}\}/g, (_match, expr: string) =>
    formatDisplayValue(tryEvaluateExpression(expr.trim(), scope, '', options)));
}

/** Lỗi tải dữ liệu hiện cho người dùng: trung tính, không raw status/id. */
export function neutralLoadError(): string {
  return tr('common.somethingWentWrongTryAgainLater');
}

/** Tên file hiển thị: không bao giờ lộ fileId thô. */
export function fileDisplayName(
  name: string | undefined, index?: number,
): string {
  if (name && name.trim()) return name;
  return index === undefined
    ? tr('documents.file') : `${tr('documents.file')} ${index + 1}`;
}

/** URL ảnh tĩnh an toàn cho gallery/image: http(s), data:image, tương đối. */
export function safeImageSrc(src: string | undefined): string | null {
  if (!src || !src.trim()) return null;
  const target = src.trim();
  if (/^(https?:\/\/|data:image\/)/i.test(target)) return target;
  if (/^(\/(?!\/)|\.\/|\.\.\/)/.test(target)) return target;
  if (!/^[A-Za-z][A-Za-z0-9+.-]*:/.test(target) && !target.startsWith('//')
    && !target.includes('\\')) {
    return target;
  }
  return null;
}
