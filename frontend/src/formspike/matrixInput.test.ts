import { describe, expect, it } from 'vitest';
import { basicPaletteItems, createComponent } from './builder';
import { collectPayload } from './antdAdapter';
import {
  effectiveComponentType, serializeComponentsForBackend,
  type FormComponent, type FormSchema,
} from './schema';
import { validateValue } from './validation';
import {
  mergeScanReports, migrateLegacyComponents, scanLegacyTypes,
} from './legacyMigration';

const L = (vi: string) => ({ vi, en: vi });

describe('R61 matrix nhập liệu', () => {
  it('palette Cơ bản có matrix, mặc định hàng×cột radio+ghi chú', () => {
    expect(basicPaletteItems('form').some((i) => i.type === 'matrix'))
      .toBe(true);
    const c = createComponent('matrix', []);
    expect(c.matrixConfig?.rows).toHaveLength(3);
    expect(c.matrixConfig?.columns.map((col) => col.cellType))
      .toEqual(['radio', 'text']);
    expect(c.variable).toBeTruthy();
  });

  it('serialize deploy sang subform repeat + con theo cột, suy ngược matrix', () => {
    const c = createComponent('matrix', []);
    const [sent] = serializeComponentsForBackend([c]);
    expect(sent.type).toBe('subform');
    expect(sent.repeat).toBe(true);
    expect(sent.matrixConfig?.rows).toHaveLength(3);
    expect(sent.components?.map((child) => child.variable))
      .toEqual(['row', 'score', 'note']);
    expect(sent.components?.[1].required).toBe(true);
    expect(effectiveComponentType(sent)).toBe('matrix');
  });

  it('validation: thiếu hàng bắt buộc lỗi, đủ thì qua, mức lạ lỗi', () => {
    const c = createComponent('matrix', []);
    const full = [
      { row: 'speed', score: 'good', note: 'nhanh' },
      { row: 'quality', score: 'fair' },
      { row: 'support', score: 'excellent' },
    ];
    expect(validateValue(c, full, {})).toEqual([]);
    expect(validateValue(c, full.slice(0, 2), {}).length).toBeGreaterThan(0);
    expect(validateValue(c,
      [{ row: 'speed', score: 'super' }, ...full.slice(1)], {})
      .length).toBeGreaterThan(0);
  });

  it('collectPayload giữ mảng dòng matrix', () => {
    const c = createComponent('matrix', []);
    const schema: FormSchema = {
      key: 'f', name: L('F'), components: [c], outcomes: [],
    };
    const value = [{ row: 'speed', score: 'good', note: 'x' }];
    const payload = collectPayload(schema, { [c.variable!]: value });
    expect(payload[c.variable!]).toEqual(value);
  });
});

describe('R61 quét/migrate type cũ', () => {
  const tree: FormComponent[] = [
    { id: '1', type: 'lookup', label: L('Chi nhánh'), variable: 'branch' },
    { id: '2', type: 'panel', label: L('Nhóm'), components: [
      { id: '3', type: 'masked', label: L('CCCD'), variable: 'cccd',
        masked: { mask: '0000 0000 0000' } },
      { id: '4', type: 'taskList', label: L('Việc') },
      { id: '5', type: 'text', label: L('Tên'), variable: 'name' },
    ] },
  ];

  it('scan đếm variant cũ + nghiệp vụ, không sửa cây', () => {
    const report = scanLegacyTypes(tree);
    expect(report.totalComponents).toBe(5);
    expect(report.legacyVariant).toEqual({ lookup: 1, masked: 1 });
    expect(report.business).toEqual({ taskList: 1 });
    expect(report.migratable).toBe(2);
    expect(tree[0].type).toBe('lookup');
  });

  it('migrate sang gốc giữ nhãn/biến, idempotent, nghiệp vụ giữ nguyên', () => {
    const migrated = migrateLegacyComponents(tree);
    expect(migrated[0].type).toBe('select');
    expect(migrated[0].variable).toBe('branch');
    const children = migrated[1].components!;
    expect(children[0].type).toBe('text');
    expect(children[0].dataPreset).toBe('cccd');
    expect(children[1].type).toBe('taskList');
    expect(migrateLegacyComponents(migrated)).toEqual(migrated);
    expect(scanLegacyTypes(migrated).migratable).toBe(0);
  });

  it('merge nhiều báo cáo quét', () => {
    const merged = mergeScanReports([scanLegacyTypes(tree),
      scanLegacyTypes(tree)]);
    expect(merged.migratable).toBe(4);
    expect(merged.businessTotal).toBe(2);
  });
});
