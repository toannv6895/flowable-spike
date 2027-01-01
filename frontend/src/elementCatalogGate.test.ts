import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';
import { PALETTE, PALETTE_GROUPS } from './formspike/builder';
import { ALL_COMPONENT_TYPES } from './formspike/antdAdapter';
import {
  CONTAINER_COMPONENT_TYPES, DISPLAY_COMPONENT_TYPES,
  PAGE_ONLY_COMPONENT_TYPES,
} from './formspike/schema';
import {
  auditElementCatalog, parseMockCases, parseUnionTypes,
  type CatalogInput,
} from './uiGateElementCatalog';

const read = (path: string) => readFileSync(path, 'utf8');

function realInput(): CatalogInput {
  return {
    palette: PALETTE,
    paletteGroupTypes: PALETTE_GROUPS.flatMap((g) => g.types),
    allTypes: ALL_COMPONENT_TYPES,
    displayTypes: DISPLAY_COMPONENT_TYPES,
    pageOnlyTypes: PAGE_ONLY_COMPONENT_TYPES,
    containerTypes: CONTAINER_COMPONENT_TYPES,
    sources: {
      schema: read('src/formspike/schema.ts'),
      builder: read('src/formspike/builder.ts'),
      paletteIcons: read('src/components/PaletteIcons.tsx'),
      formBuilder: read('src/components/FormBuilder.tsx'),
      antdFormView: read('src/components/AntdFormView.tsx'),
      componentTypesJava: read(
        '../modules/platform/form/src/main/java/com/example/spike'
        + '/form/api/ComponentTypes.java'),
      pageComponentTypesJava: read(
        '../modules/platform/page/src/main/java/com/example/spike'
        + '/page/domain/PageComponentTypes.java'),
    },
  };
}

/**
 * Catalog coverage: palette hiện tại đủ mock/property/runtime/
 * validator/icon/nhãn/nhóm. Type P1 mới thiếu mặt nào đỏ ở đây.
 */
describe('element catalog coverage gate', () => {
  it('catalog thật không finding', () => {
    expect(auditElementCatalog(realInput())).toEqual([]);
  });

  it('mọi palette type có mock tường minh, không default generic', () => {
    const mock = parseMockCases(realInput().sources.formBuilder);
    for (const item of PALETTE) expect(mock).toContain(item.type);
  });

  it('union = palette + hidden', () => {
    const union = parseUnionTypes(realInput().sources.schema);
    expect(union).toHaveLength(PALETTE.length + 1);
    expect(union).toContain('hidden');
  });

  it('dương: type mới thiếu mock/runtime/backend bị bắt đủ mặt', () => {
    const input = realInput();
    input.palette = [...input.palette, {
      type: 'p1SeededProbe',
      label: { vi: 'Type gieo kiểm tra', en: 'Seeded probe type' },
    }];
    const rules = auditElementCatalog(input)
      .filter((f) => f.type === 'p1SeededProbe').map((f) => f.rule);
    expect(rules).toContain('catalog-canvas-mock');
    expect(rules).toContain('catalog-runtime');
    expect(rules).toContain('catalog-backend-validator');
    expect(rules).toContain('catalog-palette-icon');
    expect(rules).toContain('catalog-palette-group');
    expect(rules).toContain('catalog-short-label');
    expect(rules).toContain('catalog-property-editor');
  });

  it('dương: display lệch phương trình backend bị bắt', () => {
    const input = realInput();
    input.displayTypes = input.displayTypes.filter((t) => t !== 'badge');
    const rules = auditElementCatalog(input).map((f) => f.rule);
    expect(rules).toContain('catalog-display-equation');
  });
});
