import {
  FormAction, FormComponent, isDisplayComponent,
} from './schema';
import {
  ExprScope, resolveTemplateValue, tryEvaluateExpression,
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
      return [];
    }
    default:
      return component.action ? [component.action] : [];
  }
}

export interface ActionChainResult {
  /** Số action đã chạy xong. */
  completed: number;
  /** Lỗi làm dừng chuỗi (action sau không chạy). */
  error?: string;
  results: unknown[];
}

/** Chạy actions tuần tự; lỗi ở đâu dừng ở đó. */
export async function runActionChain(
  actions: FormAction[],
  execute: (action: FormAction, index: number) => Promise<unknown>,
): Promise<ActionChainResult> {
  const results: unknown[] = [];
  for (let index = 0; index < actions.length; index += 1) {
    try {
      results.push(await execute(actions[index], index));
    } catch (error) {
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
          : component.type === 'accordion' ? component.sections
            : undefined;
      if (sections) {
        for (const section of sections) walk(section.components);
      } else if ((component.type === 'panel' || component.type === 'modal')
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

/**
 * Áp defaultValue cho field chưa có giá trị (undefined) lúc khởi tạo.
 * Chuỗi {{expr}} resolve theo scope (giá trị hiện có + $temp/$currentUser/
 * $route do caller đưa vào extraScope). Không ghi đè giá trị đã có.
 */
export function applyDefaultValues(
  components: FormComponent[],
  values: Record<string, unknown>,
  extraScope: ExprScope = {},
): Record<string, unknown> {
  const result = { ...values };
  for (const component of flatFormComponents(components)) {
    if (!component.variable || component.defaultValue === undefined) continue;
    if (isDisplayComponent(component.type)) continue;
    if (result[component.variable] !== undefined) continue;
    const scope: ExprScope = {
      ...extraScope, ...result, $temp: result,
    };
    const resolved = resolveTemplateValue(component.defaultValue, scope);
    if (resolved !== undefined) result[component.variable] = resolved;
  }
  return result;
}

/**
 * Tính lại mọi field computed theo giá trị hiện tại. Lặp tối đa
 * (số field computed + 1) vòng để chuỗi computed phụ thuộc nhau hội tụ;
 * vòng lặp phụ thuộc vòng tròn dừng ở giới hạn, không treo. Chỉ trả
 * biến thực sự đổi so với values.
 */
export function computeComputedValues(
  components: FormComponent[],
  values: Record<string, unknown>,
  extraScope: ExprScope = {},
): Record<string, unknown> {
  const computed = flatFormComponents(components).filter(
    (c) => c.variable && c.computed && !isDisplayComponent(c.type));
  if (computed.length === 0) return {};
  const working = { ...values };
  for (let pass = 0; pass <= computed.length; pass += 1) {
    let changed = false;
    for (const component of computed) {
      const variable = component.variable as string;
      const scope: ExprScope = { ...extraScope, ...working, $temp: working };
      const next = tryEvaluateExpression(
        component.computed as string, scope, undefined);
      if (next !== undefined && !Object.is(working[variable], next)) {
        working[variable] = next;
        changed = true;
      }
    }
    if (!changed) break;
  }
  const diff: Record<string, unknown> = {};
  for (const component of computed) {
    const variable = component.variable as string;
    if (!Object.is(values[variable], working[variable])
      && working[variable] !== undefined) {
      diff[variable] = working[variable];
    }
  }
  return diff;
}
