import {
  FormAction, FormComponent, FormOutcome, isDisplayComponent,
  LocalizedText,
} from './schema';
import {
  effectiveComputed, effectiveDefaultValue,
} from './recordBinding';
import {
  ExprDate, ExpressionOptions, ExprScope, decimalFromFormValue,
  expressionValueToFormValue, resolveTemplateValue, tryEvaluateExpression,
} from './expression';

// Logic thuần cho chuỗi action / onChange / defaultValue / computed /
// quyền nút. Renderer (AntdFormView) cấp executor gọi API thật; ở đây
// chỉ điều phối tuần tự + chống vòng lặp để unit test được.

/**
 * Hành động hiệu dụng của một nút: actions[] khi có mặt; ngược lại suy
 * từ cấu hình cũ một action (action/expression/definitionKey/datasource
 * service của serviceButton) để tương thích ngược.
 */
export function componentActions(component: FormComponent): FormAction[] {
  if (component.actions && component.actions.length > 0) {
    return component.actions;
  }
  switch (component.type) {
    case 'createInstanceButton':
      return [{
        kind: 'createInstance',
        definitionKey: component.definitionKey,
        instanceKind: component.instanceKind,
        navigationUrl: component.navigationUrl,
        responseMapping: component.responseMapping,
      }];
    case 'expressionButton':
      return component.expression || component.action?.script
        ? [{ kind: 'script', script: component.expression ?? component.action?.script }]
        : [];
    case 'serviceButton': {
      if (component.action?.kind === 'service') return [component.action];
      const ds = component.datasource;
      if (ds && 'type' in ds && ds.type === 'serviceRegistry') {
        return [{
          kind: 'service',
          serviceKey: ds.serviceKey,
          operationKey: ds.operationKey,
          parameters: ds.parameters,
          responseMapping: component.responseMapping,
        }];
      }
      // Key trần trên component (contract backend validate nhận).
      if (component.serviceKey?.trim() && component.operationKey?.trim()) {
        return [{
          kind: 'service',
          serviceKey: component.serviceKey.trim(),
          operationKey: component.operationKey.trim(),
          parameters: component.parameters,
          responseMapping: component.responseMapping,
        }];
      }
      return [];
    }
    case 'button':
      // R47 nút gốc + Hành động ở properties: cấu hình cũ
      // definitionKey/expression/datasource service vẫn chạy.
      if (component.definitionKey !== undefined) {
        return [{
          kind: 'createInstance',
          definitionKey: component.definitionKey,
          instanceKind: component.instanceKind,
          navigationUrl: component.navigationUrl,
          responseMapping: component.responseMapping,
        }];
      }
      if (component.expression) {
        return [{ kind: 'script', script: component.expression }];
      }
      if (component.datasource && 'type' in component.datasource
        && component.datasource.type === 'serviceRegistry') {
        return [{
          kind: 'service',
          serviceKey: component.datasource.serviceKey,
          operationKey: component.datasource.operationKey,
          parameters: component.datasource.parameters,
          responseMapping: component.responseMapping,
        }];
      }
      return component.action ? [component.action] : [];
    default:
      return component.action ? [component.action] : [];
  }
}

/**
 * adv-4: loại component nút được chạy action thật trong detail của
 * masterDetail (cùng tập nút ở cấp form thường). Component còn lại
 * trong detail render chỉ đọc theo dòng đang chọn.
 */
function labelTexts(label: LocalizedText | undefined): string[] {
  if (!label) return [];
  const raw = typeof label === 'string' ? [label] : [label.vi, label.en];
  return raw
    .map((text) => text?.trim().toLocaleLowerCase())
    .filter((text): text is string => Boolean(text));
}

/**
 * R98: nút gốc trên canvas không gắn action nào mà nhãn trùng một
 * outcome của form là nút gửi trùng — outcome ở footer mới là đường
 * submit thật (validation + outcome value), nút canvas bấm không làm
 * gì. Renderer ẩn nút canvas này để chỉ còn một nút gửi; nút có
 * action/onClick/confirm/recordBinding riêng thì giữ nguyên.
 */
export function isDuplicateOutcomeButton(
  component: FormComponent, outcomes: FormOutcome[] | undefined,
): boolean {
  if (component.type !== 'button' || !outcomes?.length) return false;
  if (componentActions(component).length > 0
    || component.onClick?.length
    || component.confirm
    || component.recordBinding
    || component.planItemDefinitionId !== undefined) {
    return false;
  }
  const own = new Set(labelTexts(component.label));
  if (own.size === 0) return false;
  return outcomes.some((outcome) => labelTexts(outcome.label)
    .some((text) => own.has(text)));
}

export function isDetailActionComponent(component: FormComponent): boolean {
  return [
    'button', 'actionButton', 'serviceButton', 'expressionButton',
    'createInstanceButton', 'userEventListenerButton', 'work-action',
  ].includes(component.type);
}

/**
 * adv-4: scope cho action trong detail = biến form phủ bởi field của
 * dòng đang chọn (dòng thắng khi trùng tên), không mutate input.
 */
export function detailActionScope(
  formValues: Record<string, unknown>,
  row: Record<string, unknown> | null | undefined,
): Record<string, unknown> {
  return row ? { ...formValues, ...row } : { ...formValues };
}

export interface ActionChainResult {
  /** Số action đã chạy xong. */
  completed: number;
  /** Lỗi làm dừng chuỗi (action sau không chạy). */
  error?: string;
  results: unknown[];
}

/**
 * Chạy actions tuần tự; lỗi ở đâu dừng ở đó. R54 chaining kiểu
 * Appsmith: action có onSuccess chạy chuỗi con sau khi thành công;
 * có onFailure thì chạy chuỗi con khi lỗi và lỗi coi như đã xử lý
 * (chuỗi chính chạy tiếp), trừ khi chính onFailure cũng lỗi.
 */
export async function runActionChain(
  actions: FormAction[],
  execute: (action: FormAction, index: number) => Promise<unknown>,
  depth = 0,
): Promise<ActionChainResult> {
  const results: unknown[] = [];
  for (let index = 0; index < actions.length; index += 1) {
    const action = actions[index];
    try {
      results.push(await execute(action, index));
      if (action.onSuccess?.length && depth < 3) {
        const sub = await runActionChain(action.onSuccess, execute, depth + 1);
        results.push(...sub.results);
        if (sub.error) {
          return { completed: index, error: sub.error, results };
        }
      }
    } catch (error) {
      if (action.onFailure?.length && depth < 3) {
        const sub = await runActionChain(action.onFailure, execute, depth + 1);
        results.push(...sub.results);
        if (!sub.error) continue;
        return { completed: index, error: sub.error, results };
      }
      return {
        completed: index,
        error: error instanceof Error ? error.message : String(error),
        results,
      };
    }
  }
  return { completed: actions.length, results };
}

export const MAX_ONCHANGE_DEPTH = 5;

/**
 * Chống loop onChange: giới hạn độ sâu chuỗi kích hoạt (mặc định 5) và
 * không cho component tự kích hoạt đệ quy chính nó khi đang chạy.
 */
export class OnChangeGuard {
  private depth = 0;
  private active = new Set<string>();

  constructor(private maxDepth: number = MAX_ONCHANGE_DEPTH) {}

  /** true nếu được chạy onChange của component này lúc này. */
  tryEnter(componentId: string): boolean {
    if (this.active.has(componentId)) return false;
    if (this.depth >= this.maxDepth) return false;
    this.active.add(componentId);
    this.depth += 1;
    return true;
  }

  exit(componentId: string): void {
    if (this.active.delete(componentId)) {
      this.depth = Math.max(0, this.depth - 1);
    }
  }

  get currentDepth(): number {
    return this.depth;
  }
}

/** permissionGroups trống = ai cũng thấy; có khai thì user phải thuộc
 *  ít nhất một group. */
export function hasButtonPermission(
  component: FormComponent, userGroups: string[],
): boolean {
  const groups = component.permissionGroups?.filter(Boolean) ?? [];
  if (groups.length === 0) return true;
  return groups.some((group) => userGroups.includes(group));
}

/** URL điều hướng an toàn: hash nội bộ, đường dẫn tương đối, http/https. */
export function safeNavigationUrl(url: string | undefined): string | null {
  if (!url || !url.trim()) return null;
  const target = url.trim();
  if (target.startsWith('#/')) return target;
  if (/^\/(?!\/)/.test(target)) return target;
  if (/^https?:\/\//i.test(target)) return target;
  return null;
}

export function flatFormComponents(components: FormComponent[]): FormComponent[] {
  const out: FormComponent[] = [];
  const walk = (list: FormComponent[]): void => {
    for (const component of list) {
      const sections = component.type === 'tabs' ? component.tabs
        : component.type === 'wizard' ? component.steps
          : (component.type === 'accordion'
            || component.type === 'splitter')
            ? component.sections : undefined;
      if (sections) {
        for (const section of sections) walk(section.components);
      } else if ((component.type === 'panel' || component.type === 'modal'
        || component.type === 'sidePanel')
        && component.components) {
        walk(component.components);
      } else {
        out.push(component);
      }
    }
  };
  walk(components);
  return out;
}

type Scope = Record<string, unknown>;

function isPlainRecord(value: unknown): value is Scope {
  return Boolean(value) && typeof value === 'object' && !Array.isArray(value);
}

function deepClone<T>(value: T): T {
  if (Array.isArray(value)) return value.map(deepClone) as T;
  if (isPlainRecord(value)) {
    return Object.fromEntries(
      Object.entries(value).map(([k, v]) => [k, deepClone(v)])) as T;
  }
  return value;
}

function childListsOf(component: FormComponent): FormComponent[][] {
  if (component.type === 'panel' || component.type === 'modal'
        || component.type === 'sidePanel') {
    return [component.components ?? []];
  }
  const sections = component.type === 'tabs' ? component.tabs
    : component.type === 'wizard' ? component.steps
      : component.type === 'accordion' ? component.sections : undefined;
  return sections ? sections.map((s) => s.components) : [];
}

/**
 * Áp defaultValue cho field chưa có giá trị (undefined) lúc khởi tạo,
 * kể cả field con trong subform (repeat theo dòng / non-repeat object)
 * và container lồng trong subform. Chuỗi {{expr}} resolve theo scope
 * (biến ngoài + dòng hiện tại + $temp/$currentUser/$route). Không ghi
 * đè giá trị đã có, không mutate input.
 */
/** R120: hôm nay (YYYY-MM-DD) theo timezone của user — không dùng
 *  toISOString (UTC) vì lệch ngày gần nửa đêm. timeZone/now tiêm
 *  được cho test. */
export function todayInUserTimezone(
  now: Date = new Date(),
  timeZone: string = Intl.DateTimeFormat().resolvedOptions().timeZone,
): string {
  return new Intl.DateTimeFormat('en-CA', {
    timeZone, year: 'numeric', month: '2-digit', day: '2-digit',
  }).format(now);
}

export function applyDefaultValues(
  components: FormComponent[],
  values: Record<string, unknown>,
  extraScope: ExprScope = {},
  options?: ExpressionOptions,
): Record<string, unknown> {
  const fieldTypes = options?.semanticsVersion === 2
    ? collectV2FieldTypes(components) : null;
  const result = deepClone(values);
  const applyTo = (
    list: FormComponent[], target: Scope, outer: Scope,
  ): void => {
    for (const component of list) {
      if (component.ignored) continue;
      const flatLists = childListsOf(component);
      if (flatLists.length > 0) {
        flatLists.forEach((childList) => applyTo(childList, target, outer));
        continue;
      }
      if (!component.variable
        || (isDisplayComponent(component.type)
          && component.displayKind !== 'calculated')) continue;
      if (target[component.variable] === undefined
        && component.type === 'date' && component.defaultToday) {
        target[component.variable] = todayInUserTimezone();
      } else if (target[component.variable] === undefined
        && effectiveDefaultValue(component) !== undefined) {
        const scope = scopeForExpression({
          ...extraScope, ...outer, ...target, $temp: target,
        }, fieldTypes);
        const rawResolved = resolveTemplateValue(
          effectiveDefaultValue(component), scope, options);
        const resolved = fieldTypes
          ? expressionValueToFormValue(rawResolved) : rawResolved;
        if (resolved !== undefined) {
          target[component.variable] = deepClone(resolved);
        }
      }
      if (component.type === 'subform'
        || component.type === 'dynamicPanel') {
        const raw = target[component.variable];
        const rowOuter = { ...outer, ...target };
        if (component.repeat && Array.isArray(raw)) {
          raw.forEach((row) => {
            if (isPlainRecord(row)) {
              applyTo(component.components ?? [], row, rowOuter);
            }
          });
        } else if (!component.repeat && isPlainRecord(raw)) {
          applyTo(component.components ?? [], raw, rowOuter);
        }
      }
    }
  };
  applyTo(components, result, {});
  return result;
}

// --- Chuẩn hoá scope cho evaluator v2 theo kiểu trường của form ---
// Evaluator v2 kiểu chặt: chuỗi số không tự thành số, ngày chuỗi
// không tự thành date. Lớp form là nơi duy nhất chuyển đổi theo
// khai báo trường (number/slider -> Decimal, date -> ExprDate),
// subform repeat vắng mặt -> [] và trường dòng con thiếu -> null để
// computed tổng hợp sum(lines.amount) cho 0 thay vì lỗi biến lạ.

interface V2FieldTypes {
  types: Map<string, string>;
  subforms: Map<string, { repeat: boolean; children: FormComponent[] }>;
}

function collectV2FieldTypes(components: FormComponent[]): V2FieldTypes {
  const types = new Map<string, string>();
  const subforms = new Map<string, { repeat: boolean; children: FormComponent[] }>();
  const walk = (list: FormComponent[]): void => {
    for (const component of list) {
      if (component.variable) types.set(component.variable, component.type);
      if ((component.type === 'subform'
        || component.type === 'dynamicPanel') && component.variable) {
        subforms.set(component.variable, {
          repeat: Boolean(component.repeat)
            || component.type === 'dynamicPanel',
          children: component.components ?? [],
        });
      }
      childListsOf(component).forEach(walk);
      if (component.type === 'subform'
        || component.type === 'dynamicPanel') walk(component.components ?? []);
      if (component.detailComponents) walk(component.detailComponents);
    }
  };
  walk(components);
  return { types, subforms };
}

function convertV2Value(type: string | undefined, value: unknown): unknown {
  if (value === undefined || value === null || value === '') {
    return value === '' && (type === 'number' || type === 'slider')
      ? null : value;
  }
  if (type === 'number' || type === 'slider') {
    return decimalFromFormValue(value) ?? value;
  }
  if (type === 'date' && typeof value === 'string') {
    try {
      return ExprDate.parse(value.slice(0, 10));
    } catch {
      return value;
    }
  }
  return value;
}

function prepareV2Scope(
  scope: ExprScope, fieldTypes: V2FieldTypes,
): ExprScope {
  const prepared: ExprScope = { ...scope };
  for (const [variable, subform] of fieldTypes.subforms) {
    if (!subform.repeat) continue;
    const raw = prepared[variable];
    if (raw === undefined || raw === null) {
      prepared[variable] = [];
    } else if (Array.isArray(raw)) {
      prepared[variable] = raw.map((row) => {
        if (!isPlainRecord(row)) return row;
        const preparedRow: Scope = { ...row };
        for (const child of subform.children) {
          if (!child.variable) continue;
          preparedRow[child.variable] = child.variable in row
            ? convertV2Value(child.type, row[child.variable]) : null;
        }
        return preparedRow;
      });
    }
  }
  for (const [key, value] of Object.entries(prepared)) {
    if (key === '$temp' && isPlainRecord(value)) {
      prepared[key] = prepareV2Scope(value, fieldTypes);
    } else if (!fieldTypes.subforms.has(key)) {
      prepared[key] = convertV2Value(fieldTypes.types.get(key), value);
    }
  }
  return prepared;
}

function scopeForExpression(
  scope: ExprScope,
  fieldTypes: V2FieldTypes | null,
): ExprScope {
  return fieldTypes ? prepareV2Scope(scope, fieldTypes) : scope;
}

/** Dòng subform mới: defaultValue + computed của field con áp ngay. */
export function newSubformRow(
  component: FormComponent,
  outerValues: Record<string, unknown> = {},
  extraScope: ExprScope = {},
  options?: ExpressionOptions,
): Record<string, unknown> {
  const wrapped = applyDefaultValues(
    [{ ...component, repeat: true, variable: '__row' }],
    { ...outerValues, __row: [{}] }, extraScope, options);
  const rows = wrapped.__row as Record<string, unknown>[];
  const withComputed = computeComputedValues(
    [{ ...component, repeat: true, variable: '__row' }],
    { ...outerValues, __row: rows }, extraScope, options);
  const finalRows = (withComputed.__row as Record<string, unknown>[]
    | undefined) ?? rows;
  return finalRows[0] ?? {};
}

/**
 * Tính lại mọi field computed theo giá trị hiện tại, kể cả trong dòng
 * subform và container lồng. Lặp tối đa (số field computed + 2) vòng để
 * chuỗi phụ thuộc hội tụ; vòng tròn dừng ở giới hạn. Chia cho 0/rỗng
 * cho null (khớp expression + backend) và null được ghi vào diff.
 * Chỉ trả biến cấp form thực sự đổi so với values.
 */
export function computeComputedValues(
  components: FormComponent[],
  values: Record<string, unknown>,
  extraScope: ExprScope = {},
  options?: ExpressionOptions,
): Record<string, unknown> {
  const fieldTypes = options?.semanticsVersion === 2
    ? collectV2FieldTypes(components) : null;
  let computedCount = 0;
  const countComputed = (list: FormComponent[]): void => {
    for (const component of list) {
      if (component.variable && effectiveComputed(component)
        && (!isDisplayComponent(component.type)
          // R53: calculated serialize thành textDisplay+displayKind.
          || component.displayKind === 'calculated')) computedCount += 1;
      childListsOf(component).forEach(countComputed);
      if (component.type === 'subform'
        || component.type === 'dynamicPanel') {
        countComputed(component.components ?? []);
      }
    }
  };
  countComputed(components);
  if (computedCount === 0) return {};

  const working = deepClone(values);
  const affectedTop = new Set<string>();

  const applyPass = (
    list: FormComponent[], target: Scope, outer: Scope, topVariable?: string,
  ): boolean => {
    let changed = false;
    for (const component of list) {
      if (component.ignored) continue;
      const flatLists = childListsOf(component);
      if (flatLists.length > 0) {
        for (const childList of flatLists) {
          changed = applyPass(childList, target, outer, topVariable) || changed;
        }
        continue;
      }
      if (!component.variable
        || (isDisplayComponent(component.type)
          && component.displayKind !== 'calculated')) continue;
      const top = topVariable ?? component.variable;
      const computedExpr = effectiveComputed(component);
      if (computedExpr) {
        const scope = scopeForExpression({
          ...extraScope, ...outer, ...target, $temp: target,
        }, fieldTypes);
        const rawNext = tryEvaluateExpression(
          computedExpr, scope, undefined, options);
        // Decimal/ngày v2 về giá trị form: number khi chính xác được
        // (payload cũ không đổi), chuỗi decimal khi vượt khoảng đó.
        const next = fieldTypes
          ? expressionValueToFormValue(rawNext) : rawNext;
        if (next !== undefined
          && !Object.is(target[component.variable], next)) {
          target[component.variable] = next;
          affectedTop.add(top);
          changed = true;
        }
      }
      if (component.type === 'subform'
        || component.type === 'dynamicPanel') {
        const raw = target[component.variable];
        const rowOuter = { ...outer, ...target };
        if (component.repeat && Array.isArray(raw)) {
          raw.forEach((row) => {
            if (isPlainRecord(row)) {
              changed = applyPass(
                component.components ?? [], row, rowOuter, top) || changed;
            }
          });
        } else if (!component.repeat && isPlainRecord(raw)) {
          changed = applyPass(
            component.components ?? [], raw, rowOuter, top) || changed;
        }
      }
    }
    return changed;
  };

  for (let pass = 0; pass <= computedCount + 1; pass += 1) {
    if (!applyPass(components, working, {})) break;
  }
  const diff: Record<string, unknown> = {};
  for (const variable of affectedTop) {
    if (JSON.stringify(values[variable]) !== JSON.stringify(working[variable])) {
      diff[variable] = working[variable];
    }
  }
  return diff;
}

/**
 * R107 context của openForm/exportReport: designer nhập dạng
 * "recordId={{recordId}}, branch={{branch}}, status=APPROVED" —
 * lưu vào parameters (executor resolve {{...}} theo biến Page/dòng).
 * Giá trị chứa dấu phẩy trong {{...}} không hỗ trợ (dùng biến trung gian).
 */
export function parseContextParams(
  text: string,
): Record<string, unknown> | undefined {
  const entries = text.split(',').map((part) => part.trim())
    .filter(Boolean).flatMap((part) => {
      const eq = part.indexOf('=');
      if (eq <= 0) return [];
      const key = part.slice(0, eq).trim();
      const value = part.slice(eq + 1).trim();
      return /^[A-Za-z_$][A-Za-z0-9_$]*$/.test(key) && value
        ? [[key, value] as const] : [];
    });
  return entries.length ? Object.fromEntries(entries) : undefined;
}

export function formatContextParams(
  parameters: Record<string, unknown> | undefined,
): string {
  return Object.entries(parameters ?? {})
    .map(([key, value]) => `${key}=${String(value)}`).join(', ');
}

/** R107: Form/Report trong menu là legacy (menu chính là Page). */
export function isLegacyMenuTargetKind(kind: string | null | undefined): boolean {
  return kind === 'form' || kind === 'report';
}
