import { describe, expect, it } from 'vitest';
import type {
  RecordFieldDef,
  RecordTypeDef,
  RecordView,
} from '../../api/recordReports';
import {
  barRatios,
  columnValueFilters,
  detailFields,
  displayValue,
  formFields,
  listColumns,
  recordLabel,
  searchFilter,
  searchFilterForFields,
  slugKey,
  validateRecordFormValues,
  visibleConfiguredColumns,
} from './reportLogic';

function field(partial: Partial<RecordFieldDef>): RecordFieldDef {
  return {
    name: 'name', typeRef: 'string', kind: 'SCALAR', required: false,
    unique: false, indexed: false, searchable: false,
    aggregatable: false, computedExpression: null, reference: null,
    child: null, labels: { vi: 'Tên', en: 'Name' }, order: null,
    sensitive: false, movement: null, rollup: null, ...partial,
  };
}

const definition: RecordTypeDef = {
  typeKey: 'document', version: 1, status: 'PUBLISHED',
  allowedGroups: ['staff'], initialStatus: 'draft',
  labels: { vi: 'Chứng từ', en: 'Document' }, transitions: [],
  fields: [
    field({ name: 'title', searchable: true, order: 1 }),
    field({ name: 'amount', typeRef: 'decimal', aggregatable: true,
      order: 2 }),
    field({ name: 'salary', typeRef: 'decimal', sensitive: true,
      searchable: true, order: 3 }),
    field({ name: 'phone', typeRef: 'string', sensitive: true,
      searchable: true, order: 6 }),
    field({ name: 'total', typeRef: 'decimal', order: 4,
      computedExpression: { source: 'amount * 2' } }),
    field({ name: 'fromDate', typeRef: 'date', order: 6 }),
    field({ name: 'lines', kind: 'CHILD_COLLECTION', order: 5,
      child: { childTypeKey: 'line' } }),
  ],
};

function record(data: Record<string, unknown>): RecordView {
  return {
    id: '11111111-1111-1111-1111-111111111111', typeKey: 'document',
    typeVersion: 1, parentId: null, businessKey: 'CT-001',
    status: 'draft', data, rowVersion: 1,
    createdAt: '2026-12-24T00:00:00Z', createdBy: 'viewer-1',
    updatedAt: '2026-12-24T00:00:00Z', updatedBy: 'viewer-1',
  };
}

describe('reportLogic', () => {
  it('list columns hide sensitive and absent fields', () => {
    const columns = listColumns(definition,
      [record({ title: 'A', amount: '10' })]);
    expect(columns.map((c) => c.name)).toEqual(['title', 'amount']);
  });

  it('detail and edit form only show fields present in masked data', () => {
    const masked = record({ title: 'A' });
    expect(detailFields(definition, masked).map((f) => f.name))
      .toEqual(['title']);
    expect(formFields(definition, masked).map((f) => f.name))
      .toEqual(['title']);
    expect(formFields(definition, null).map((f) => f.name))
      .toEqual(['title', 'amount', 'salary', 'phone', 'fromDate']);
  });

  it('search filter includes sensitive searchable, retry can skip', () => {
    // CRM lát B: phone nhạy cảm searchable đi kèm tìm kiếm, cổng
    // server quyết quyền; thử lại thiếu quyền bỏ trường nhạy cảm.
    expect(searchFilter(definition, '0901')).toEqual({
      or: [
        { field: 'title', op: 'contains', value: '0901' },
        { field: 'phone', op: 'contains', value: '0901' },
      ],
    });
    expect(searchFilter(definition, '0901', false)).toEqual({
      field: 'title', op: 'contains', value: '0901',
    });
    expect(searchFilter(definition, '  ')).toBeNull();
  });

  it('display value never shows raw uuid and formats numbers', () => {
    expect(displayValue(
      '11111111-1111-1111-1111-111111111111', 'vi')).toBe('—');
    expect(displayValue('1500.50', 'vi')).toBe('1.500,5');
    expect(displayValue(true, 'vi')).toBe('Có');
    expect(displayValue(null, 'en')).toBe('—');
  });

  it('record label prefers business key', () => {
    expect(recordLabel(record({ title: 'A' }))).toBe('CT-001');
  });

  it('bar ratios scale to max', () => {
    expect(barRatios([10, 5, null])).toEqual([1, 0.5, 0]);
    expect(barRatios([0, 0])).toEqual([0, 0]);
  });

  it('slug key strips Vietnamese diacritics', () => {
    expect(slugKey('Báo cáo theo vùng')).toBe('bao_cao_theo_vung');
    expect(slugKey('123')).toBe('r_123');
  });
});

describe('cột/tìm kiếm cấu hình từ recordBinding', () => {
  it('cột cấu hình bỏ trường nhạy cảm/ẩn/không tồn tại, giữ status', () => {
    const columns = visibleConfiguredColumns(definition, [
      { name: 'title' },
      { name: 'salary' },
      { name: 'amount', hidden: true },
      { name: 'ghost' },
      { name: 'lines' },
      { name: 'status', cellType: 'badge' },
    ]);
    expect(columns.map((c) => c.name)).toEqual(['title', 'status']);
  });

  it('tìm kiếm theo searchFields gồm nhạy cảm searchable', () => {
    expect(searchFilterForFields(definition, ['title', 'phone'], 'A'))
      .toEqual({
        or: [
          { field: 'title', op: 'contains', value: 'A' },
          { field: 'phone', op: 'contains', value: 'A' },
        ],
      });
    expect(searchFilterForFields(definition, ['phone'], 'A', false))
      .toBeNull();
    expect(searchFilterForFields(definition, undefined, 'A'))
      .toEqual(searchFilter(definition, 'A'));
  });

  it('lọc theo cột VÀ giữa các cột, bỏ cột rỗng', () => {
    expect(columnValueFilters(definition,
      { title: 'CT', phone: '0901', amount: ' ' }))
      .toEqual({
        and: [
          { field: 'title', op: 'contains', value: 'CT' },
          { field: 'phone', op: 'contains', value: '0901' },
        ],
      });
    expect(columnValueFilters(definition,
      { title: 'CT', phone: '0901' }, false))
      .toEqual({ field: 'title', op: 'contains', value: 'CT' });
    expect(columnValueFilters(definition, {})).toBeNull();
  });

  it('R132 operator mã hoá: gt/between/in/startsWith', () => {
    expect(columnValueFilters(definition, { amount: 'gt:100' }))
      .toEqual({ field: 'amount', op: 'gt', value: '100' });
    expect(columnValueFilters(definition,
      { amount: 'between:100..200' })).toEqual({ and: [
      { field: 'amount', op: 'gte', value: '100' },
      { field: 'amount', op: 'lte', value: '200' },
    ] });
    expect(columnValueFilters(definition,
      { title: 'in:["A","B"]' }))
      .toEqual({ field: 'title', op: 'in', value: ['A', 'B'] });
    expect(columnValueFilters(definition,
      { title: 'startsWith:CT' }))
      .toEqual({ field: 'title', op: 'startswith', value: 'CT' });
    expect(columnValueFilters(definition,
      { fromDate: 'between:2027-01-01..2027-01-31' }))
      .toEqual({ and: [
        { field: 'fromDate', op: 'gte', value: '2027-01-01' },
        { field: 'fromDate', op: 'lte', value: '2027-01-31' },
      ] });
  });

  it('lọc cột số/ngày dùng eq, chữ dùng contains', () => {
    expect(columnValueFilters(definition, {
      title: 'CT', amount: '2', fromDate: '2027-01-04',
    })).toEqual({ and: [
      { field: 'title', op: 'contains', value: 'CT' },
      { field: 'amount', op: 'eq', value: '2' },
      { field: 'fromDate', op: 'eq', value: '2027-01-04' },
    ] });
  });
});

describe('R112 validateRecordFormValues', () => {
  const fields = [
    field({ name: 'code', required: true }),
    field({ name: 'phone', pattern: '^0\\d{9}$' }),
    field({ name: 'amount', typeRef: 'decimal',
      minValue: '0', maxValue: '1000' }),
  ];
  it('required/pattern/number/min/max theo trường', () => {
    expect(validateRecordFormValues(fields,
      { code: '', phone: '123', amount: '-5' })).toEqual([
      { field: 'code', kind: 'required' },
      { field: 'phone', kind: 'pattern' },
      { field: 'amount', kind: 'min' }]);
    expect(validateRecordFormValues(fields,
      { code: 'KH-1', phone: '0901234567', amount: 'abc' }))
      .toEqual([{ field: 'amount', kind: 'number' }]);
    expect(validateRecordFormValues(fields,
      { code: 'KH-1', phone: '0901234567', amount: '2000' }))
      .toEqual([{ field: 'amount', kind: 'max' }]);
    expect(validateRecordFormValues(fields,
      { code: 'KH-1', phone: '0901234567', amount: '500' }))
      .toEqual([]);
    // readOnly bỏ qua, trống không required thì qua.
    expect(validateRecordFormValues(fields,
      { code: '', phone: '', amount: '' },
      (name) => name === 'code')).toEqual([]);
  });
});

describe('R114 displayValue giữ số 0 đầu', () => {
  it('điện thoại/mã không bị định dạng số', () => {
    expect(displayValue('0901234567', 'vi')).toBe('0901234567');
    expect(displayValue('00123', 'vi')).toBe('00123');
    expect(displayValue('5000000', 'vi')).toBe('5.000.000');
    expect(displayValue(5000000, 'vi')).toBe('5.000.000');
  });
});
