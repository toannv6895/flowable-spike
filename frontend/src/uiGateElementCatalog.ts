/**
 * UI Gate element catalog coverage (desktop, P1 cụm D 2026-12-24).
 *
 * Oracle là catalog, không phải số đếm cứng: mọi type trong palette
 * phải có đủ mock canvas tường minh, property editor, runtime,
 * icon palette, nhãn ngắn VI/EN, nhóm palette và validator backend.
 * Thêm type mới (P1 A/B/C) mà thiếu một mặt thì audit đỏ ngay,
 * không cần sửa test. Logic thuần: nguồn vào là chuỗi source +
 * mảng đã import; test đọc file thật và nuôi vào đây.
 */

export interface CatalogPaletteItem {
  type: string;
  label: { vi: string; en: string };
  pageOnly?: boolean;
  variableBase?: string;
}

export interface CatalogSources {
  schema: string;
  builder: string;
  paletteIcons: string;
  formBuilder: string;
  antdFormView: string;
  componentTypesJava: string;
  pageComponentTypesJava: string;
}

export interface CatalogInput {
  palette: CatalogPaletteItem[];
  /** L15: nhóm palette suy từ registry — audit dùng mảng thật,
   *  không parse danh sách tay trong source nữa. */
  paletteGroupTypes?: readonly string[];
  allTypes: readonly string[];
  displayTypes: readonly string[];
  pageOnlyTypes: readonly string[];
  containerTypes: readonly string[];
  sources: CatalogSources;
}

export interface CatalogFinding {
  rule: string;
  type: string;
  measured: string;
  expected: string;
}

/** Type không ở palette nhưng hợp lệ trong schema/adapter/backend. */
export const CATALOG_NON_PALETTE_TYPES: readonly string[] = ['hidden'];

/**
 * Type chỉ dùng property editor chung (label/variable/required/
 * validation/condition/style), không có config riêng để sửa.
 * Thêm type vào đây phải ghi lý do; type có field config riêng
 * trên FormComponent thì cấm nằm trong danh sách này.
 */
export const CATALOG_GENERIC_PROPERTY_ONLY: Record<string, string> = {
  signature: 'không có field config riêng; editor chung đủ',
};

const quoted = (segment: string): string[] =>
  [...segment.matchAll(/'([A-Za-z][A-Za-z0-9-]*)'/g)].map((m) => m[1]);

export function parseUnionTypes(schema: string): string[] {
  const seg = schema.split('export type ComponentType =')[1]
    ?.split('export const DISPLAY_COMPONENT_TYPES')[0] ?? '';
  return quoted(seg);
}

export function parsePaletteGroups(builder: string): string[] {
  const seg = builder.split('PALETTE_GROUPS')[1]
    ?.split('PALETTE_SHORT_LABELS')[0] ?? '';
  return [...seg.matchAll(/types: \[([^\]]+)\]/g)]
    .flatMap((m) => quoted(m[1]));
}

export function parseShortLabelKeys(builder: string): string[] {
  const seg = builder.split('PALETTE_SHORT_LABELS')[1]
    ?.split('canvasDisplayText')[0] ?? '';
  return [...seg.matchAll(/(?:^|[\s{,])'?([A-Za-z][A-Za-z0-9-]*)'?: \{ vi:/g)]
    .map((m) => m[1]);
}

export function parsePaletteIconKeys(paletteIcons: string): string[] {
  return [...paletteIcons.matchAll(/^\s{2}'?([A-Za-z][A-Za-z0-9-]*)'?: \w+(?:Outlined|Filled)/gm)]
    .map((m) => m[1]);
}

/** Case tường minh trong CanvasMock; default generic không tính. */
export function parseMockCases(formBuilder: string): string[] {
  const seg = formBuilder.split('function CanvasMock')[1] ?? '';
  return [...seg.matchAll(/case '([^']+)':/g)].map((m) => m[1]);
}

/**
 * Runtime tường minh: case trong FieldControl + renderComponent,
 * cộng nhánh `c.type === '<type>'` (record/hidden đi đường riêng).
 * Default <Input> generic không tính là runtime của type nào.
 */
export function parseRuntimeTypes(antdFormView: string): string[] {
  const field = antdFormView.split('function FieldControl')[1]
    ?.split('function DateField')[0] ?? '';
  const render = antdFormView.split('function renderComponent')[1] ?? '';
  const cases = [...field.matchAll(/case '([^']+)':/g),
    ...render.matchAll(/case '([^']+)':/g)].map((m) => m[1]);
  const branches = [...antdFormView
    .matchAll(/c\.type === '([A-Za-z][A-Za-z0-9-]*)'/g)].map((m) => m[1]);
  return [...new Set([...cases, ...branches])];
}

/** Field config riêng trên FormComponent trùng tên type (lookup?...). */
export function parseTypedConfigFields(schema: string): string[] {
  const seg = schema.split('export interface FormComponent')[1]
    ?.split('\n}\n')[0] ?? '';
  return [...seg.matchAll(/^\s{2}([A-Za-z][A-Za-z0-9]*)\?:/gm)]
    .map((m) => m[1]);
}

function javaConstants(java: string): Map<string, string> {
  return new Map([...java.matchAll(/String (\w+) = "([^"]+)";/g)]
    .map((m) => [m[1], m[2]]));
}

export function parseJavaSet(java: string, name: string): string[] {
  const constants = javaConstants(java);
  const seg = java.split(`${name} = Set.of(`)[1]?.split(');')[0] ?? '';
  return seg.replace(/\s+/g, ' ').split(',')
    .map((x) => x.trim()).filter(Boolean)
    .map((x) => constants.get(x) ?? x);
}

const sameSet = (a: readonly string[], b: readonly string[]): boolean =>
  a.length === b.length && a.every((x) => b.includes(x));

export function auditElementCatalog(input: CatalogInput): CatalogFinding[] {
  const findings: CatalogFinding[] = [];
  const push = (rule: string, type: string, measured: string,
    expected: string) => findings.push({ rule, type, measured, expected });
  const { sources } = input;
  const paletteTypes = input.palette.map((i) => i.type);
  const union = parseUnionTypes(sources.schema);
  const groups = input.paletteGroupTypes
    ? [...input.paletteGroupTypes]
    : parsePaletteGroups(sources.builder);
  const shortLabels = parseShortLabelKeys(sources.builder);
  const icons = parsePaletteIconKeys(sources.paletteIcons);
  const mock = parseMockCases(sources.formBuilder);
  const runtime = parseRuntimeTypes(sources.antdFormView);
  const typedConfig = parseTypedConfigFields(sources.schema);
  const javaValues = parseJavaSet(sources.componentTypesJava, 'VALUES');
  const javaDisplay = parseJavaSet(sources.componentTypesJava,
    'DISPLAY_VALUES');
  const javaContainer = parseJavaSet(sources.componentTypesJava,
    'CONTAINER_VALUES');
  const pageOnlyJava = parseJavaSet(sources.pageComponentTypesJava,
    'PAGE_ONLY');
  // Property editor nằm trước CanvasMock trong FormBuilder.
  const propertyRegion = sources.formBuilder
    .split('function CanvasMock')[0] ?? '';

  const dup = (rule: string, list: readonly string[]) => {
    for (const type of new Set(list)) {
      if (list.filter((x) => x === type).length > 1) {
        push(rule, type, 'xuất hiện >1 lần', 'đúng 1 lần');
      }
    }
  };
  dup('catalog-duplicate', paletteTypes);
  dup('catalog-duplicate', [...input.allTypes]);
  dup('catalog-duplicate', groups);

  // Quét union ∪ palette: type mới vào palette trước khi khai
  // union vẫn phải bị bắt thiếu runtime/icon/backend.
  for (const type of new Set([...union, ...paletteTypes])) {
    if (union.includes(type) && !paletteTypes.includes(type)
      && !CATALOG_NON_PALETTE_TYPES.includes(type)) {
      push('catalog-palette', type, 'có trong union, vắng palette',
        'palette hoặc CATALOG_NON_PALETTE_TYPES có lý do');
    }
    if (!input.allTypes.includes(type)) {
      push('catalog-adapter', type, 'vắng ALL_COMPONENT_TYPES',
        'adapter khai đủ mọi type union');
    }
    if (!icons.includes(type)) {
      push('catalog-palette-icon', type, 'rơi fallback BlockOutlined',
        'icon riêng trong PaletteIcons TYPE_ICONS');
    }
    if (!runtime.includes(type)) {
      push('catalog-runtime', type, 'không case/nhánh runtime tường minh',
        'FieldControl/renderComponent case riêng, không default generic');
    }
    if (!javaValues.includes(type) && !pageOnlyJava.includes(type)) {
      push('catalog-backend-validator', type,
        'vắng ComponentTypes.VALUES và PageComponentTypes.PAGE_ONLY',
        'backend nhận type (form hoặc page-only)');
    }
  }
  for (const type of input.allTypes) {
    if (!union.includes(type)) {
      push('catalog-adapter', type, 'adapter thừa so với union',
        'ALL_COMPONENT_TYPES khớp union');
    }
  }
  // Display phía frontend = display backend + container backend
  // + page-only: container/page-only không vào payload nhưng
  // backend xếp lớp khác; lệch ngoài phương trình này là defect.
  const displayExpected = [...javaDisplay, ...javaContainer,
    ...pageOnlyJava];
  if (!sameSet([...input.displayTypes], displayExpected)) {
    const missing = displayExpected
      .filter((t) => !input.displayTypes.includes(t));
    const extra = input.displayTypes
      .filter((t) => !displayExpected.includes(t));
    push('catalog-display-equation', '*',
      `thiếu=${missing.join(',') || '-'} thừa=${extra.join(',') || '-'}`,
      'DISPLAY = backend DISPLAY + CONTAINER + PAGE_ONLY');
  }
  if (!sameSet([...input.pageOnlyTypes], pageOnlyJava)) {
    push('catalog-page-only', '*',
      `frontend=${input.pageOnlyTypes.join(',')} backend=${pageOnlyJava.join(',')}`,
      'PAGE_ONLY khớp hai phía');
  }

  for (const item of input.palette) {
    const type = item.type;
    if (!union.includes(type)) {
      push('catalog-palette', type, 'palette thừa so với union',
        'khai type trong schema trước');
    }
    if (!groups.includes(type)) {
      push('catalog-palette-group', type, 'vắng PALETTE_GROUPS',
        'một nhóm palette');
    }
    if (!shortLabels.includes(type)) {
      push('catalog-short-label', type, 'vắng PALETTE_SHORT_LABELS',
        'nhãn ngắn VI/EN cho ô palette');
    }
    if (!item.label.vi.trim() || !item.label.en.trim()) {
      push('catalog-label-i18n', type,
        `vi="${item.label.vi}" en="${item.label.en}"`,
        'nhãn palette đủ VI và EN');
    }
    if (!mock.includes(type)) {
      push('catalog-canvas-mock', type,
        'mock rơi default generic (label/placeholder)',
        'case CanvasMock tường minh, container trả null cũng tính');
    }
    const genericOnly = type in CATALOG_GENERIC_PROPERTY_ONLY;
    if (!propertyRegion.includes(`'${type}'`) && !genericOnly) {
      push('catalog-property-editor', type,
        'không nhắc trong vùng property editor FormBuilder',
        'editor riêng hoặc CATALOG_GENERIC_PROPERTY_ONLY có lý do');
    }
    if (genericOnly && typedConfig.includes(type)) {
      push('catalog-property-editor', type,
        'có field config riêng nhưng khai generic-only',
        'editor sửa được field config của type');
    }
    const display = input.displayTypes.includes(type);
    if (!display && !item.variableBase) {
      push('catalog-variable-base', type,
        'type bind variable nhưng thiếu variableBase',
        'variableBase cho type nhập liệu');
    }
    if (display && item.variableBase
      && !input.containerTypes.includes(type)) {
      push('catalog-variable-base', type,
        'display type có variableBase',
        'display không bind variable, không variableBase');
    }
    if (Boolean(item.pageOnly) !== input.pageOnlyTypes.includes(type)) {
      push('catalog-page-only', type,
        `palette pageOnly=${Boolean(item.pageOnly)}`,
        'cờ pageOnly khớp PAGE_ONLY_COMPONENT_TYPES');
    }
  }
  return findings;
}
