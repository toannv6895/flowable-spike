import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';
import { PALETTE, PALETTE_GROUPS } from '../formspike/builder';
import {
  CONTAINER_COMPONENT_TYPES, DISPLAY_COMPONENT_TYPES,
  PAGE_ONLY_COMPONENT_TYPES, STYLE_CLASSES,
} from '../formspike/schema';
import { parseUnionTypes } from '../uiGateElementCatalog';
import {
  COMMON_FIELD_PROPS, ELEMENT_REGISTRY, REGISTRY_CONTAINER_TYPES,
  REGISTRY_DISPLAY_TYPES, REGISTRY_PAGE_ONLY_TYPES, REGISTRY_PALETTE,
  STYLE_CLASS_VALUES, getElementMeta, planMigration,
  validateElementDefinition, validateItemParent, validateRegistry,
} from './index';
import { formatRegistryMessage, REGISTRY_MESSAGES } from './i18n';
import { renderCatalogJson, renderCatalogMarkdown } from './generate-catalog';

const sorted = (values: readonly string[]) => [...values].sort();

describe('element registry — một nguồn, đối chiếu hai chiều', () => {
  it('tập type registry = đúng union ComponentType (palette + hidden)', () => {
    const union = parseUnionTypes(readFileSync('src/formspike/schema.ts', 'utf8'));
    expect(sorted(ELEMENT_REGISTRY.map((m) => m.type))).toEqual(sorted(union));
    expect(ELEMENT_REGISTRY).toHaveLength(PALETTE.length + 1);
    expect(getElementMeta('hidden')?.paletteOrder).toBeUndefined();
  });

  it('DISPLAY/CONTAINER/PAGE_ONLY suy ra khớp schema.ts', () => {
    expect(sorted(REGISTRY_DISPLAY_TYPES)).toEqual(sorted(DISPLAY_COMPONENT_TYPES));
    expect(sorted(REGISTRY_CONTAINER_TYPES)).toEqual(sorted(CONTAINER_COMPONENT_TYPES));
    expect(sorted(REGISTRY_PAGE_ONLY_TYPES)).toEqual(sorted(PAGE_ONLY_COMPONENT_TYPES));
  });

  it('PALETTE suy ra khớp thứ tự, pageOnly, variableBase, nhóm và nhãn VI/EN', () => {
    expect(REGISTRY_PALETTE.map((p) => p.type)).toEqual(PALETTE.map((p) => p.type));
    for (const [index, item] of PALETTE.entries()) {
      const derived = REGISTRY_PALETTE[index];
      expect(derived.pageOnly).toBe(item.pageOnly === true);
      expect(derived.variableBase).toBe(item.variableBase);
      expect(REGISTRY_MESSAGES.vi[derived.labelKey as keyof typeof REGISTRY_MESSAGES.vi])
        .toBe(item.label.vi);
      expect(REGISTRY_MESSAGES.en[derived.labelKey as keyof typeof REGISTRY_MESSAGES.en])
        .toBe(item.label.en);
      const group = PALETTE_GROUPS.find((g) => g.types.includes(item.type));
      expect(derived.category).toBe(group?.id);
    }
  });

  it('style class định sẵn khớp STYLE_CLASSES, không class tùy ý', () => {
    expect(sorted(STYLE_CLASS_VALUES)).toEqual(sorted(STYLE_CLASSES));
  });

  it('registry tự kiểm: không trùng type, version semver, states/a11y đủ', () => {
    expect(validateRegistry(ELEMENT_REGISTRY)).toEqual([]);
    for (const meta of ELEMENT_REGISTRY) {
      expect(meta.version).toMatch(/^\d+\.\d+\.\d+$/);
      expect(meta.states.length).toBeGreaterThan(0);
      expect(meta.icon).toBe(`domain:form.${meta.type}`);
      expect(meta.props.length).toBeGreaterThan(0);
    }
  });

  it('metadata thuần: file registry không import React/antd/renderer', () => {
    const files = [
      'types.ts', 'enums.ts', 'index.ts', 'validate.ts', 'deprecation.ts',
      'entries/input.ts', 'entries/choice.ts', 'entries/display.ts',
      'entries/container.ts', 'entries/data.ts', 'entries/action.ts',
    ];
    for (const file of files) {
      const source = readFileSync(`src/element-registry/${file}`, 'utf8');
      expect(source, file).not.toMatch(/from '(react|antd|@ant-design)/);
      expect(source, file).not.toMatch(/dangerouslySetInnerHTML/);
    }
  });
});

describe('Item + Field và enum ngữ nghĩa', () => {
  it('item con khai trong cha, không thành type top-level', () => {
    expect(getElementMeta('tabs')?.items?.itemKind).toBe('tab');
    expect(getElementMeta('select')?.items?.itemKind).toBe('option');
    expect(getElementMeta('tab')).toBeUndefined();
    expect(getElementMeta('option')).toBeUndefined();
  });

  it('COMMON_FIELD_PROPS có label/instructions/accessibility cấp một', () => {
    const keys = COMMON_FIELD_PROPS.map((p) => p.key);
    expect(keys).toContain('label');
    expect(keys).toContain('description');
    expect(keys).toContain('accessibilityText');
    expect(keys).toContain('labelPosition');
  });

  it('hex tự do bị đánh dấu deprecated hướng về tone', () => {
    const text = getElementMeta('text');
    const hex = text?.props.find((p) => p.key === 'style.background');
    expect(hex?.deprecated?.replacedBy).toBe('tone');
    expect(hex?.deprecated?.migrationId).toBe('style-hex-to-tone');
  });
});

describe('validator — fail-closed, definition cũ không vỡ', () => {
  it('definition hợp lệ không issue', () => {
    expect(validateElementDefinition(
      { type: 'text', label: 'Tên', labelPosition: 'top', tone: 'accent' },
      ELEMENT_REGISTRY,
    )).toEqual([]);
  });

  it('enum lạ và class/CSS tùy ý là error (seeded S4)', () => {
    const issues = validateElementDefinition(
      { type: 'text', label: 'Tên', tone: 'hot-pink', className: 'bg-red-500' },
      ELEMENT_REGISTRY,
    );
    expect(issues.map((i) => i.code).sort()).toEqual(['forbidden-style-key', 'invalid-enum']);
    expect(issues.every((i) => i.severity === 'error')).toBe(true);
  });

  it('type lạ là error; prop chưa khai và hex cũ chỉ warning', () => {
    expect(validateElementDefinition({ type: 'nope' }, ELEMENT_REGISTRY)[0].severity)
      .toBe('error');
    const legacy = validateElementDefinition(
      { type: 'text', label: 'Tên', style: { background: '#fff' }, legacyProp: 1 },
      ELEMENT_REGISTRY,
    );
    expect(legacy.length).toBeGreaterThan(0);
    expect(legacy.every((i) => i.severity === 'warning')).toBe(true);
    expect(legacy.map((i) => i.code)).toContain('deprecated-prop');
  });

  it('item ngoài cha hợp lệ là error (seeded S11)', () => {
    expect(validateItemParent('tabs', 'tab', ELEMENT_REGISTRY)).toEqual([]);
    expect(validateItemParent('text', 'tab', ELEMENT_REGISTRY)[0].code)
      .toBe('item-outside-parent');
  });
});

describe('i18n — khóa VI/EN đủ cặp, một câu một khóa', () => {
  it('parity khóa và placeholder hai locale (seeded S3)', () => {
    const viKeys = sorted(Object.keys(REGISTRY_MESSAGES.vi));
    const enKeys = sorted(Object.keys(REGISTRY_MESSAGES.en));
    expect(viKeys).toEqual(enKeys);
    for (const key of viKeys) {
      const placeholders = (text: string) =>
        sorted([...text.matchAll(/\{(\w+)\}/g)].map((m) => m[1]));
      expect(placeholders(REGISTRY_MESSAGES.vi[key as keyof typeof REGISTRY_MESSAGES.vi]))
        .toEqual(placeholders(REGISTRY_MESSAGES.en[key as keyof typeof REGISTRY_MESSAGES.en]));
    }
  });

  it('mọi labelKey/descriptionKey/prop labelKey có trong catalog', () => {
    for (const meta of ELEMENT_REGISTRY) {
      for (const key of [meta.labelKey, meta.descriptionKey, meta.a11y.notesKey,
        ...meta.props.map((p) => p.labelKey),
        ...(meta.items?.props.map((p) => p.labelKey) ?? [])]) {
        expect(REGISTRY_MESSAGES.vi, key).toHaveProperty(key);
        expect(REGISTRY_MESSAGES.en, key).toHaveProperty(key);
      }
    }
  });

  it('format placeholder trong một câu nguyên vẹn, không nối mảnh', () => {
    expect(formatRegistryMessage('vi', 'elementRegistry.summary.count', { count: 98 }))
      .toBe('Danh mục có 98 phần tử.');
    expect(formatRegistryMessage('en', 'elementRegistry.error.invalidEnum',
      { type: 'text', prop: 'tone', value: 'x' }))
      .toContain('tone');
  });
});

describe('generated docs và migration metadata', () => {
  it('catalog sinh lại khớp file đã commit (chống drift)', () => {
    expect(readFileSync('docs/element-catalog.json', 'utf8')).toBe(renderCatalogJson());
    expect(readFileSync('docs/element-catalog.md', 'utf8')).toBe(renderCatalogMarkdown());
  });

  it('planMigration chỉ trả migration trong khoảng version', () => {
    expect(planMigration('1.0.0', '1.0.0')).toEqual([]);
    expect(planMigration('1.0.0', '2.0.0').map((m) => m.id)).toEqual(['style-hex-to-tone']);
    expect(() => planMigration('x', '2.0.0')).toThrow();
  });
});
