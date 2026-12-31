// Cửa công khai duy nhất của Element Registry (cùng types.ts).
// entries/* không bị import trực tiếp từ ngoài module.
import { ACTION_ELEMENTS } from './entries/action';
import { CHOICE_ELEMENTS } from './entries/choice';
import { CONTAINER_ELEMENTS } from './entries/container';
import { DATA_ELEMENTS } from './entries/data';
import { DISPLAY_ELEMENTS } from './entries/display';
import { INPUT_ELEMENTS } from './entries/input';
import type { ElementMeta } from './types';

export * from './types';
export * from './enums';
export {
  validateDefinitionTree, validateElementDefinition, validateItemParent,
  validateRegistry,
} from './validate';
export type {
  RegistryIssue, RegistryIssueCode, RegistryIssueSeverity,
} from './validate';
export { MIGRATIONS, planMigration } from './deprecation';
export type { MigrationMeta } from './deprecation';

const ALL: readonly ElementMeta[] = Object.freeze([
  ...INPUT_ELEMENTS, ...CHOICE_ELEMENTS, ...DISPLAY_ELEMENTS,
  ...CONTAINER_ELEMENTS, ...DATA_ELEMENTS, ...ACTION_ELEMENTS,
]);

/** Registry theo thứ tự palette; phần tử không palette (hidden) ở cuối. */
export const ELEMENT_REGISTRY: readonly ElementMeta[] = Object.freeze(
  [...ALL].sort((a, b) =>
    (a.paletteOrder ?? Number.MAX_SAFE_INTEGER) - (b.paletteOrder ?? Number.MAX_SAFE_INTEGER)),
);

const BY_TYPE: ReadonlyMap<string, ElementMeta> = new Map(
  ELEMENT_REGISTRY.map((meta) => [meta.type, meta]),
);

export function getElementMeta(type: string): ElementMeta | undefined {
  return BY_TYPE.get(type);
}

export function requireElementMeta(type: string): ElementMeta {
  const meta = BY_TYPE.get(type);
  if (!meta) throw new Error(`elementRegistry.error.unknownType:${type}`);
  return meta;
}

// Danh sách suy ra từ registry — test đối chiếu hai chiều với
// schema.ts/builder.ts cho tới khi integrator chuyển hẳn sang suy ra.
export const REGISTRY_DISPLAY_TYPES: readonly string[] = Object.freeze(
  ELEMENT_REGISTRY.filter((m) => m.binding === 'display-only').map((m) => m.type));
export const REGISTRY_CONTAINER_TYPES: readonly string[] = Object.freeze(
  ELEMENT_REGISTRY.filter((m) => m.kind === 'container').map((m) => m.type));
export const REGISTRY_PAGE_ONLY_TYPES: readonly string[] = Object.freeze(
  ELEMENT_REGISTRY.filter((m) => m.pageOnly).map((m) => m.type));

export interface DerivedPaletteItem {
  type: string;
  labelKey: string;
  descriptionKey: string;
  category: ElementMeta['category'];
  pageOnly: boolean;
  variableBase?: string;
}

export const REGISTRY_PALETTE: readonly DerivedPaletteItem[] = Object.freeze(
  ELEMENT_REGISTRY
    .filter((m) => m.paletteOrder !== undefined)
    .map((m) => ({
      type: m.type,
      labelKey: m.labelKey,
      descriptionKey: m.descriptionKey,
      category: m.category,
      pageOnly: m.pageOnly === true,
      variableBase: m.variableBase,
    })),
);
