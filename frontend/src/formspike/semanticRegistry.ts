import { ELEMENT_REGISTRY } from '../element-registry';
import type { ElementMeta } from '../element-registry';
import {
  VALIDATION_RULE_CATALOG, type ValidationErrorCode,
  type ValidationRuleMeta,
} from './validation';

// Semantic registry sinh từ validator: catalog rule (validation.ts) +
// element registry là hai nguồn; manifest docs/validation-semantic-
// registry.json được sinh từ đây và drift test chặn sửa tay/lệch nguồn.
// Sửa catalog/registry thì phải regen manifest (renderSemanticRegistryJson).

export interface SemanticRegistryElement {
  type: string;
  scope: ElementMeta['scope'];
  kind: ElementMeta['kind'];
  binding: ElementMeta['binding'];
  valueType: ElementMeta['valueType'];
  pageOnly: boolean;
  applicableRuleCodes: ValidationErrorCode[];
}

export interface SemanticRegistry {
  version: 1;
  generatedFrom: string;
  rules: Array<{
    code: ValidationErrorCode;
    severity: ValidationRuleMeta['severity'];
    scope: ValidationRuleMeta['scope'];
    suggestion: { vi: string; en: string };
  }>;
  elements: SemanticRegistryElement[];
}

function applicableRuleCodes(
  meta: ElementMeta,
  catalogCodes: ReadonlySet<ValidationErrorCode>,
): ValidationErrorCode[] {
  if (meta.binding !== 'variable') return [];
  const byValueType: Record<ElementMeta['valueType'], ValidationErrorCode[]> = {
    string: ['required', 'pattern', 'minLength', 'maxLength', 'email',
      'url', 'custom', 'invalidValue'],
    number: ['required', 'min', 'max', 'custom', 'invalidValue'],
    boolean: ['required', 'custom', 'invalidValue'],
    date: ['required', 'custom', 'invalidValue'],
    'date-range': ['required', 'custom', 'invalidValue'],
    'string[]': ['required', 'minLength', 'maxLength', 'custom',
      'invalidValue'],
    object: ['required', 'custom', 'invalidValue'],
    'object[]': ['required', 'gridMinRows', 'gridMaxRows', 'custom',
      'invalidValue'],
    file: ['required', 'custom', 'invalidValue'],
    none: [],
  };
  return byValueType[meta.valueType]
    .filter((code) => catalogCodes.has(code));
}

export function buildSemanticRegistry(
  catalog: readonly ValidationRuleMeta[] = VALIDATION_RULE_CATALOG,
  registry: readonly ElementMeta[] = ELEMENT_REGISTRY,
): SemanticRegistry {
  const catalogCodes = new Set(catalog.map((rule) => rule.code));
  return {
    version: 1,
    generatedFrom: 'frontend/src/formspike/validation.ts '
      + 'VALIDATION_RULE_CATALOG + frontend/src/element-registry',
    rules: catalog.map((rule) => ({
      code: rule.code,
      severity: rule.severity,
      scope: rule.scope,
      suggestion: { vi: rule.suggestion.vi, en: rule.suggestion.en },
    })),
    elements: registry.map((meta) => ({
      type: meta.type,
      scope: meta.scope,
      kind: meta.kind,
      binding: meta.binding,
      valueType: meta.valueType,
      pageOnly: meta.pageOnly === true,
      applicableRuleCodes: applicableRuleCodes(meta, catalogCodes),
    })),
  };
}

export function renderSemanticRegistryJson(
  catalog: readonly ValidationRuleMeta[] = VALIDATION_RULE_CATALOG,
  registry: readonly ElementMeta[] = ELEMENT_REGISTRY,
): string {
  return `${JSON.stringify(buildSemanticRegistry(catalog, registry), null, 2)}\n`;
}
