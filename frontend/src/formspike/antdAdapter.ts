import { t as tr } from '../i18n';
import {
  Datasource, FormComponent, FormSchema, isDisplayComponent, LegacyDatasource,
  Locale, PageSort, resolveLabel,
} from './schema';
import { evaluateCondition, isEmptyValue } from './wizard';
import { attachmentPayload } from './attachment';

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
    // Giữ nguyên components (field mới không bị strip) + metadata schema
    // để JSON toggle round-trip không mất modelType/scope/favorite.
    return {
      schema: {
        key: record.key,
        name: (record.name as FormSchema['name']) ?? record.key,
        components: record.components as FormComponent[],
        outcomes: Array.isArray(record.outcomes)
          ? (record.outcomes as FormSchema['outcomes']) : [],
        ...(record.modelType === 'page' || record.modelType === 'form'
          ? { modelType: record.modelType } : {}),
        ...(typeof record.schemaVersion === 'number'
          ? { schemaVersion: record.schemaVersion } : {}),
        ...(record.favorite === true ? { favorite: true } : {}),
        ...(['case', 'process', 'none'].includes(String(record.scopeType))
          ? { scopeType: record.scopeType as 'case' | 'process' | 'none' }
          : {}),
        ...(typeof record.scopeFormKey === 'string' && record.scopeFormKey
          ? { scopeFormKey: record.scopeFormKey } : {}),
      },
      error: null,
    };
  } catch (error) {
    return {
      schema: null,
      error: error instanceof Error ? error.message : String(error),
    };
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

export function isVisible(c: FormComponent, values: Values, currentUser = ''): boolean {
  const scoped = { ...values, __flwCurrentUser: currentUser };
  return evaluateCondition(c.visibleWhen, scoped, true);
}

export function isRequired(c: FormComponent, values: Values): boolean {
  if (c.ignored || c.disabled) return false;
  if (c.required) return true;
  return c.requiredWhen ? evaluateCondition(c.requiredWhen, values, false) : false;
}

export function isDisabled(c: FormComponent, values: Values): boolean {
  if (c.disabled) return true;
  return c.enabledWhen ? !evaluateCondition(c.enabledWhen, values, true) : false;
}

function collectFrom(
  components: FormComponent[], source: Values, out: Values, currentUser: string,
): void {
  for (const c of components) {
    if (!isVisible(c, source, currentUser)) continue;
    if (c.type === 'panel' || c.type === 'modal') {
      collectFrom(c.components ?? [], source, out, currentUser);
      continue;
    }
    const sections = c.type === 'tabs' ? c.tabs
      : c.type === 'wizard' ? c.steps
        : c.type === 'accordion' ? c.sections : undefined;
    if (sections) {
      for (const s of sections) collectFrom(s.components, source, out, currentUser);
      continue;
    }
    if (c.type === 'subform' && c.variable && !c.ignored) {
      const raw = source[c.variable];
      if (c.repeat) {
        const rows = Array.isArray(raw) ? raw : [];
        out[c.variable] = rows.map((row) => {
          const rowOut: Values = {};
          const rowSource = (row && typeof row === 'object' && !Array.isArray(row))
            ? { ...source, ...(row as Values) } : source;
          collectFrom(c.components ?? [], rowSource, rowOut, currentUser);
          // collectFrom đọc từ rowSource phẳng; chỉ giữ biến con của subform.
          const childVars = new Set((c.components ?? [])
            .map((x) => x.variable).filter(Boolean));
          for (const key of Object.keys(rowOut)) {
            if (!childVars.has(key)) delete rowOut[key];
          }
          return rowOut;
        });
      } else {
        const rowOut: Values = {};
        const rowSource = (raw && typeof raw === 'object' && !Array.isArray(raw))
          ? { ...source, ...(raw as Values) } : source;
        collectFrom(c.components ?? [], rowSource, rowOut, currentUser);
        const childVars = new Set((c.components ?? [])
          .map((x) => x.variable).filter(Boolean));
        for (const key of Object.keys(rowOut)) {
          if (!childVars.has(key)) delete rowOut[key];
        }
        out[c.variable] = rowOut;
      }
      continue;
    }
    if (!c.variable || c.ignored || isDisplayComponent(c.type)) continue;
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
  collectFrom(schema.components, values, out, currentUser);
  return out;
}

/** Mọi name path cần validate cho một nhóm component (wizard step). */
export function fieldNames(components: FormComponent[], values: Values): string[] {
  const names: string[] = [];
  const walk = (list: FormComponent[]) => {
    for (const c of list) {
      if (!isVisible(c, values)) continue;
      if (c.type === 'panel' || c.type === 'modal') walk(c.components ?? []);
      else if (c.type === 'tabs') c.tabs?.forEach((t) => walk(t.components));
      else if (c.type === 'accordion') c.sections?.forEach((s) => walk(s.components));
      else if (c.type === 'wizard') c.steps?.forEach((s) => walk(s.components));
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
  'checkbox', 'switch', 'file', 'userPicker', 'subform', 'richText',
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
  'datatable', 'kpi', 'scopeDetail', 'work-action',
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
      if (c.type === 'panel' || c.type === 'modal') collect(c.components ?? []);
      else if (c.type === 'tabs') c.tabs?.forEach((t) => collect(t.components));
      else if (c.type === 'wizard') c.steps?.forEach((s) => collect(s.components));
      else if (c.type === 'accordion') c.sections?.forEach((s) => collect(s.components));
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
  return undefined;
}

/** Datasource đã cấu hình đủ key để gọi backend chưa (static luôn đủ);
 *  chưa đủ thì renderer hiện rỗng thay vì gọi API với key rỗng. */
export function isDatasourceComplete(ds: Datasource | undefined): boolean {
  if (!ds) return false;
  if (ds.type === 'static') return true;
  if (ds.type === 'masterData') return Boolean(ds.collectionKey?.trim());
  if (ds.type === 'dataObject') return Boolean(ds.definitionKey?.trim());
  return Boolean(ds.serviceKey?.trim() && ds.operationKey?.trim());
}
