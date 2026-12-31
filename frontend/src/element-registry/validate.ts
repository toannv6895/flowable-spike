// Validator metadata thuần: fail-closed với enum lạ và class/CSS tùy ý,
// cảnh báo (không phá definition cũ) với prop chưa khai/deprecated.
// Trả messageKey + params để caller format theo locale (một câu một khóa).
import type { ElementMeta } from './types';

export type RegistryIssueSeverity = 'error' | 'warning';

export type RegistryIssueCode =
  | 'unknown-type' | 'invalid-enum' | 'forbidden-style-key'
  | 'item-outside-parent' | 'unknown-prop' | 'deprecated-prop'
  | 'duplicate-type' | 'scope-mismatch' | 'duplicate-id'
  | 'missing-id' | 'invalid-component';

export interface RegistryIssue {
  severity: RegistryIssueSeverity;
  code: RegistryIssueCode;
  messageKey: string;
  /** Gợi ý sửa (khóa i18n); UI hiện câu gợi ý, không hiện code/path thô. */
  suggestionKey: string;
  /** Đường dẫn element trong definition khi validate cả cây. */
  path?: string;
  params: Readonly<Record<string, string>>;
}

const SUGGESTION_KEYS: Readonly<Record<RegistryIssueCode, string>> = {
  'unknown-type': 'elementRegistry.suggestion.unknownType',
  'invalid-enum': 'elementRegistry.suggestion.invalidEnum',
  'forbidden-style-key': 'elementRegistry.suggestion.forbiddenStyleKey',
  'item-outside-parent': 'elementRegistry.suggestion.itemOutsideParent',
  'unknown-prop': 'elementRegistry.suggestion.unknownProp',
  'deprecated-prop': 'elementRegistry.suggestion.deprecatedProp',
  'duplicate-type': 'elementRegistry.suggestion.duplicateType',
  'scope-mismatch': 'elementRegistry.suggestion.scopeMismatch',
  'duplicate-id': 'elementRegistry.suggestion.duplicateId',
  'missing-id': 'elementRegistry.suggestion.missingId',
  'invalid-component': 'elementRegistry.suggestion.invalidComponent',
};

const FORBIDDEN_KEYS = new Set(['class', 'className', 'css', 'styleText', 'tailwindClass']);
const STRUCTURAL_KEYS = new Set([
  'id', 'type', 'variable', 'components', 'tabs', 'steps', 'sections',
  'detailComponents', 'span', 'offset', 'ignored', 'tabIndex',
  'requiredWhen', 'enabledWhen', 'valueSource', 'recordBinding', 'events',
  'style', 'onClick', 'datasource', 'options', 'items',
]);

function issue(
  severity: RegistryIssueSeverity,
  code: RegistryIssue['code'],
  messageKey: string,
  params: Record<string, string>,
): RegistryIssue {
  return {
    severity, code, messageKey,
    suggestionKey: SUGGESTION_KEYS[code],
    params: Object.freeze(params),
  };
}

export function validateRegistry(registry: readonly ElementMeta[]): RegistryIssue[] {
  const issues: RegistryIssue[] = [];
  const seen = new Set<string>();
  for (const meta of registry) {
    if (seen.has(meta.type)) {
      issues.push(issue('error', 'duplicate-type',
        'elementRegistry.error.unknownType', { type: meta.type }));
    }
    seen.add(meta.type);
    for (const itemProp of meta.items?.props ?? []) {
      void itemProp;
    }
  }
  return issues;
}

export function validateItemParent(
  parentType: string,
  itemKind: string,
  registry: readonly ElementMeta[],
): RegistryIssue[] {
  const parent = registry.find((m) => m.type === parentType);
  if (parent?.items?.itemKind === itemKind) return [];
  return [issue('error', 'item-outside-parent',
    'elementRegistry.error.itemOutsideParent', { type: parentType, itemKind })];
}

/**
 * Kiểm một definition component (object đã parse) theo meta.
 * - type lạ / enum lạ / class-CSS tùy ý: error (fail-closed).
 * - prop chưa khai / prop deprecated (hex cũ): warning, definition cũ vẫn chạy.
 */
export function validateElementDefinition(
  definition: Readonly<Record<string, unknown>>,
  registry: readonly ElementMeta[],
): RegistryIssue[] {
  const type = typeof definition.type === 'string' ? definition.type : '';
  const meta = registry.find((m) => m.type === type);
  if (!meta) {
    return [issue('error', 'unknown-type',
      'elementRegistry.error.unknownType', { type: type || '(missing)' })];
  }
  const issues: RegistryIssue[] = [];
  const known = new Map(meta.props.map((p) => [p.key, p]));

  for (const key of Object.keys(definition)) {
    if (FORBIDDEN_KEYS.has(key)) {
      issues.push(issue('error', 'forbidden-style-key',
        'elementRegistry.error.forbiddenStyleKey', { prop: key }));
      continue;
    }
    if (STRUCTURAL_KEYS.has(key)) continue;
    const propMeta = known.get(key);
    if (!propMeta) {
      issues.push(issue('warning', 'unknown-prop',
        'elementRegistry.warning.unknownProp', { type, prop: key }));
      continue;
    }
    if (propMeta.deprecated) {
      issues.push(issue('warning', 'deprecated-prop',
        'elementRegistry.warning.deprecatedProp',
        { prop: key, replacedBy: propMeta.deprecated.replacedBy ?? '' }));
    }
    if (propMeta.enumValues && definition[key] !== undefined
      && !propMeta.enumValues.includes(definition[key] as string)) {
      issues.push(issue('error', 'invalid-enum',
        'elementRegistry.error.invalidEnum',
        { type, prop: key, value: String(definition[key]) }));
    }
  }

  // style.background/borderColor/textColor (hex cũ) -> warning deprecated.
  const style = definition.style;
  if (style && typeof style === 'object') {
    for (const sub of Object.keys(style as Record<string, unknown>)) {
      const propMeta = known.get(`style.${sub}`);
      if (propMeta?.deprecated) {
        issues.push(issue('warning', 'deprecated-prop',
          'elementRegistry.warning.deprecatedProp',
          { prop: `style.${sub}`, replacedBy: propMeta.deprecated.replacedBy ?? '' }));
      }
      if (FORBIDDEN_KEYS.has(sub)) {
        issues.push(issue('error', 'forbidden-style-key',
          'elementRegistry.error.forbiddenStyleKey', { prop: `style.${sub}` }));
      }
    }
  }

  // Item con: validate enum/prop của từng item theo ItemMeta của cha.
  if (meta.items) {
    const rawItems = definition[meta.items.containerKey];
    if (Array.isArray(rawItems)) {
      const itemKnown = new Map(meta.items.props.map((p) => [p.key, p]));
      for (const raw of rawItems) {
        if (!raw || typeof raw !== 'object') continue;
        for (const key of Object.keys(raw as Record<string, unknown>)) {
          if (FORBIDDEN_KEYS.has(key)) {
            issues.push(issue('error', 'forbidden-style-key',
              'elementRegistry.error.forbiddenStyleKey', { prop: key }));
          } else if (!itemKnown.has(key) && key !== 'components') {
            issues.push(issue('warning', 'unknown-prop',
              'elementRegistry.warning.unknownProp',
              { type: `${type}.${meta.items.itemKind}`, prop: key }));
          }
        }
      }
    }
  }
  return issues;
}

/**
 * Validator cây definition dùng chung Page/Form (một nguồn): duyệt đệ quy
 * components/detailComponents/tabs/steps/sections, áp
 * validateElementDefinition cho từng element, thêm kiểm tra trùng id,
 * thiếu id và scope (phần tử chỉ dành cho Trang không vào Biểu mẫu và
 * ngược lại). Mọi issue có code/path/messageKey/suggestionKey; caller
 * format message+suggestion theo locale, không hiện code/path thô.
 */
export function validateDefinitionTree(
  components: readonly unknown[],
  registry: readonly ElementMeta[],
  modelType: 'form' | 'page',
): RegistryIssue[] {
  const issues: RegistryIssue[] = [];
  const ids = new Set<string>();
  const walk = (list: readonly unknown[], pathPrefix: string, depth: number): void => {
    if (depth > 10) {
      issues.push({
        ...issue('error', 'invalid-component',
          'elementRegistry.error.invalidComponent', {}),
        path: pathPrefix,
      });
      return;
    }
    list.forEach((raw, index) => {
      const path = `${pathPrefix}[${index}]`;
      if (!raw || typeof raw !== 'object' || Array.isArray(raw)) {
        issues.push({
          ...issue('error', 'invalid-component',
            'elementRegistry.error.invalidComponent', {}),
          path,
        });
        return;
      }
      const definition = raw as Readonly<Record<string, unknown>>;
      const type = typeof definition.type === 'string' ? definition.type : '';
      const id = typeof definition.id === 'string' ? definition.id : '';
      if (!id.trim()) {
        issues.push({
          ...issue('error', 'missing-id',
            'elementRegistry.error.missingId', { type: type || '(missing)' }),
          path,
        });
      } else if (ids.has(id)) {
        issues.push({
          ...issue('error', 'duplicate-id',
            'elementRegistry.error.duplicateId', { id }),
          path,
        });
      } else {
        ids.add(id);
      }
      const meta = registry.find((m) => m.type === type);
      if (meta && meta.scope !== 'both' && meta.scope !== modelType) {
        issues.push({
          ...issue('error', 'scope-mismatch',
            'elementRegistry.error.scopeMismatch',
            { type, scope: meta.scope }),
          path,
        });
      }
      for (const found of validateElementDefinition(definition, registry)) {
        issues.push({ ...found, path });
      }
      const nested = definition.components;
      if (Array.isArray(nested)) walk(nested, `${path}.components`, depth + 1);
      const detail = definition.detailComponents;
      if (Array.isArray(detail)) {
        walk(detail, `${path}.detailComponents`, depth + 1);
      }
      for (const key of ['tabs', 'steps', 'sections'] as const) {
        const groups = definition[key];
        if (!Array.isArray(groups)) continue;
        groups.forEach((group, groupIndex) => {
          if (!group || typeof group !== 'object') return;
          const children = (group as Record<string, unknown>).components;
          if (Array.isArray(children)) {
            walk(children, `${path}.${key}[${groupIndex}].components`,
              depth + 1);
          }
        });
      }
    });
  };
  walk(components, 'components', 0);
  return issues;
}
