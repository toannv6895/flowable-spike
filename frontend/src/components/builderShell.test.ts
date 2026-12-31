import { describe, expect, it } from 'vitest';
import { paletteFor } from '../formspike/builder';
import type { FormSchema } from '../formspike/schema';
import {
  ADVANCED_BOUNDARY, clampPanelWidth, findAdvancedConfig,
  isSimplePaletteType, PALETTE_BLOCKS, readComplexity, readPanelWidths,
  SHELL_GEOMETRY, SIMPLE_PALETTE_TYPES, simplePaletteItems, switchModelHash,
} from './builderShell';

// P1-A seeded: shell geometry đóng băng, palette Đơn giản 12 mục,
// khối dựng sẵn hợp lệ, ranh giới Nâng cao và badge cấu hình nâng cao
// không giấu lặng biểu thức đã cấu hình.

describe('P1-A shell geometry', () => {
  it('panel mặc định 252/320, dock 32, hàng palette 40', () => {
    expect(SHELL_GEOMETRY.leftPanel).toBe(252);
    expect(SHELL_GEOMETRY.rightPanel).toBe(320);
    expect(SHELL_GEOMETRY.dockHeight).toBe(32);
    expect(SHELL_GEOMETRY.paletteRowHeight).toBe(40);
  });

  it('resize kẹp trong khoảng và nhớ qua storage, hỏng thì mặc định', () => {
    expect(clampPanelWidth('left', 100)).toBe(SHELL_GEOMETRY.leftPanelMin);
    expect(clampPanelWidth('right', 9999)).toBe(SHELL_GEOMETRY.rightPanelMax);
    const store = {
      getItem: () => JSON.stringify({ left: 280, right: 9999 }),
    };
    expect(readPanelWidths(store)).toEqual({
      left: 280, right: SHELL_GEOMETRY.rightPanelMax,
    });
    expect(readPanelWidths({ getItem: () => '{hong' })).toEqual({
      left: 252, right: 320,
    });
    expect(readPanelWidths(null)).toEqual({ left: 252, right: 320 });
  });
});

describe('P1-A palette Đơn giản 12 mục', () => {
  it.each(['form', 'page'] as const)(
    '%s có đúng 12 mục, đều thuộc palette của chế độ, không trùng',
    (modelType) => {
      const types = SIMPLE_PALETTE_TYPES[modelType];
      expect(types).toHaveLength(12);
      expect(new Set(types).size).toBe(12);
      const eligible = new Set(paletteFor(modelType).map((i) => i.type));
      for (const type of types) expect(eligible.has(type)).toBe(true);
      expect(simplePaletteItems(modelType)).toHaveLength(12);
    },
  );

  it('mục ngoài 12 là Nâng cao (search xuyên phải ghi nhãn)', () => {
    expect(isSimplePaletteType('text', 'form')).toBe(true);
    expect(isSimplePaletteType('kanban', 'form')).toBe(false);
    expect(isSimplePaletteType('datatable', 'page')).toBe(true);
    expect(isSimplePaletteType('text', 'page')).toBe(false);
  });

  it('khối dựng sẵn: mọi phần thuộc palette chế độ, nhãn đủ hai thứ tiếng', () => {
    for (const modelType of ['form', 'page'] as const) {
      const eligible = new Set(paletteFor(modelType).map((i) => i.type));
      expect(PALETTE_BLOCKS[modelType].length).toBeGreaterThanOrEqual(3);
      for (const block of PALETTE_BLOCKS[modelType]) {
        expect(block.label.vi).not.toBe('');
        expect(block.label.en).not.toBe('');
        expect(block.parts.length).toBeGreaterThanOrEqual(2);
        for (const part of block.parts) {
          expect(eligible.has(part.type)).toBe(true);
          expect(part.label.vi).not.toBe('');
        }
      }
    }
  });
});

describe('P1-A ranh giới Đơn giản/Nâng cao', () => {
  it('ranh giới công khai nêu biểu thức, sự kiện, JSON, danh mục đầy đủ', () => {
    const text = ADVANCED_BOUNDARY.map((row) => row.vi).join(' ');
    expect(text).toContain('Biểu thức');
    expect(text).toContain('Sự kiện');
    expect(text).toContain('JSON');
    expect(text).toContain('12 mục');
    expect(text).toContain('nguồn dữ liệu');
  });

  it('toggle mặc định Đơn giản, nhớ Nâng cao khi đã chọn', () => {
    expect(readComplexity(null)).toBe('simple');
    expect(readComplexity({ getItem: () => null })).toBe('simple');
    expect(readComplexity({ getItem: () => 'advanced' })).toBe('advanced');
    expect(readComplexity({ getItem: () => 'linh-tinh' })).toBe('simple');
  });

  it('biểu thức/điều kiện/sự kiện đã cấu hình được phát hiện kèm đường dẫn', () => {
    const schema = {
      key: 'demo', name: 'Demo',
      components: [{
        id: 'a', type: 'text', label: 'A', variable: 'a',
        visibleWhen: { variable: 'x', op: 'eq', value: '1' },
        datasource: { type: 'static', options: [] },
      }, {
        id: 'b', type: 'select', label: 'B', variable: 'b',
        pageDatasource: { type: 'tasks', parameters: { q: '{{a}}' } },
      }],
      outcomes: [{
        value: 'ok', label: 'OK', permissionGroups: ['ke-toan'],
        navigationUrl: '/work',
      }],
    } as unknown as FormSchema;
    const entries = findAdvancedConfig(schema);
    const paths = entries.map((entry) => entry.path);
    expect(paths).toContain('components[0].visibleWhen');
    expect(paths).toContain('components[1].pageDatasource.parameters.q');
    expect(paths).toContain('outcomes[0].permissionGroups');
    expect(paths).toContain('outcomes[0].navigationUrl');
    // Nguồn dữ liệu cơ bản (lựa chọn tĩnh) không bị gắn nhãn nâng cao.
    expect(paths.some((path) => path.includes('datasource'))).toBe(false);
  });

  it('schema thường không có cấu hình nâng cao thì không badge', () => {
    const schema = {
      key: 'demo', name: 'Demo',
      components: [{ id: 'a', type: 'text', label: 'A', variable: 'a' }],
      outcomes: [{ value: 'ok', label: 'OK', primary: true }],
    } as unknown as FormSchema;
    expect(findAdvancedConfig(schema)).toEqual([]);
  });

  it('chuyển Trang/Biểu mẫu là điều hướng loại kia cùng mã', () => {
    expect(switchModelHash('form', 'don-xin')).toBe('#/design/page/don-xin');
    expect(switchModelHash('page', 'don xin')).toBe('#/design/form/don%20xin');
  });
});
