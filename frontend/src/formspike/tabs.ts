import type { FormComponent, FormTab } from './schema';

// Logic thuần cho tab container doanh nghiệp: khóa ổn định, badge,
// đếm lỗi validation theo tab, chọn tab mặc định. Runtime antd chỉ
// render theo kết quả ở đây để unit test được không cần DOM.

export function tabKey(tab: FormTab, index: number): string {
  const key = tab.key?.trim();
  return key ? key : `tab-${index + 1}`;
}

/** Tab hiện với user: không khai permissionGroups = mọi người;
 *  khai thì user phải thuộc ít nhất một nhóm (như nút permissionGroups). */
export function tabPermitted(tab: FormTab, userGroups: string[]): boolean {
  const groups = tab.permissionGroups?.filter(Boolean) ?? [];
  if (groups.length === 0) return true;
  return groups.some((group) => userGroups.includes(group));
}

/** Badge số/chữ từ biến form: mảng = độ dài, số/chuỗi hiện nguyên,
 *  rỗng/0/false = không badge. badgeText tĩnh ưu tiên hơn biến. */
export function tabBadge(
  tab: FormTab, values: Record<string, unknown>,
): string | undefined {
  if (tab.badgeText?.trim()) return tab.badgeText.trim();
  if (!tab.badgeVariable) return undefined;
  const value = values[tab.badgeVariable];
  if (Array.isArray(value)) return value.length > 0 ? String(value.length) : undefined;
  if (typeof value === 'number') return value !== 0 ? String(value) : undefined;
  if (typeof value === 'string' && value.trim()) return value.trim();
  return undefined;
}

/** Tên biến mọi field con (kể cả container lồng) của một tab. */
export function tabFieldNames(components: FormComponent[]): string[] {
  const names: string[] = [];
  const walk = (list: FormComponent[]): void => {
    for (const component of list) {
      if (component.variable) names.push(component.variable);
      if (component.components) walk(component.components);
      for (const section of [
        ...(component.tabs ?? []), ...(component.steps ?? []),
        ...(component.sections ?? []),
      ]) walk(section.components);
      if (component.detailComponents) walk(component.detailComponents);
    }
  };
  walk(components);
  return names;
}

/** Số lỗi validation thuộc tab (khớp tên biến hoặc tiền tố subform). */
export function tabErrorCount(
  tab: FormTab, errors: { name: string; errors: string[] }[],
): number {
  const fields = tabFieldNames(tab.components);
  return errors.filter((error) => fields.some(
    (field) => error.name === field || error.name.startsWith(`${field}.`),
  )).reduce((sum, error) => sum + Math.max(1, error.errors.length), 0);
}

/** Tab đang mở: biến active > defaultTabKey > tab đầu không disabled. */
export function resolveActiveTabKey(
  tabs: { key: string; disabled?: boolean }[],
  activeVariableValue: unknown,
  defaultTabKey?: string,
): string | undefined {
  const keys = tabs.map((tab) => tab.key);
  if (typeof activeVariableValue === 'string'
    && keys.includes(activeVariableValue)) return activeVariableValue;
  if (defaultTabKey && keys.includes(defaultTabKey)) return defaultTabKey;
  return tabs.find((tab) => !tab.disabled)?.key ?? keys[0];
}
