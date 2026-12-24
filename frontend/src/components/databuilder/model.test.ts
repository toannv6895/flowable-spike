import { describe, expect, it } from 'vitest';
import {
  coerceInstanceValue, newDataObject, newDictionary, newMasterData,
  normalizeDictionary, normalizeMasterData, parseJsonDraft, sameDraft,
  validateDataObject, validateDictionary, validateMasterData,
} from './model';
import type { DataDictionaryDefinition } from '../../api/types';

const dict = (patch: Partial<DataDictionaryDefinition> = {}): DataDictionaryDefinition => ({
  key: 'donHang', name: 'Đơn hàng', tenantId: 't', version: 3,
  types: [{
    name: 'DonHang', kind: 'object', itemType: null, enumValues: null, labels: null,
    fields: [
      { name: 'ma', typeRef: 'string', required: true, pattern: '^DH-\\d+$', order: 9 },
      { name: 'tongTien', typeRef: 'decimal', required: false, defaultExpression: '0' },
      { name: 'nhaCungCap', typeRef: 'string', required: false, referenceType: 'NhaCungCap' },
    ],
  }, {
    name: 'NhaCungCap', kind: 'object', fields: [{ name: 'ten', typeRef: 'string', required: true }],
  }, {
    name: 'TrangThai', kind: 'enum', fields: [], enumValues: ['MOI', 'DA_DUYET'],
  }, {
    name: 'DongHangList', kind: 'array', fields: [], itemType: 'DonHang',
  }],
  ...patch,
});

describe('databuilder model', () => {
  it('dictionary hợp lệ: trường/kiểu/bắt buộc/mặc định/quan hệ/enum/array', () => {
    expect(validateDictionary(dict())).toEqual([]);
  });

  it('bắt lỗi trùng trường, kiểu lạ, quan hệ lạ, pattern hỏng, thiếu mã', () => {
    const bad = dict({ key: ' ' });
    bad.types[0].fields.push(
      { name: 'ma', typeRef: 'khongCo', required: false, pattern: '(', referenceType: 'Ma' },
      { name: '', typeRef: 'string', required: false },
    );
    const paths = validateDictionary(bad).map((i) => i.path);
    expect(paths).toContain('key');
    expect(paths).toContain('types[0].fields[3].name');
    expect(paths).toContain('types[0].fields[3].typeRef');
    expect(paths).toContain('types[0].fields[3].referenceType');
    expect(paths).toContain('types[0].fields[3].pattern');
    expect(paths).toContain('types[0].fields[4].name');
  });

  it('enum rỗng và array thiếu kiểu phần tử bị chặn', () => {
    const bad = dict();
    bad.types[2].enumValues = [];
    bad.types[3].itemType = 'KhongTonTai';
    const keys = validateDictionary(bad).map((i) => i.messageKey);
    expect(keys).toContain('dataBuilder.errEnumEmpty');
    expect(keys).toContain('dataBuilder.errItemType');
  });

  it('normalize: version 0, order theo dòng, bỏ mặc định/quan hệ rỗng', () => {
    const n = normalizeDictionary(dict());
    expect(n.version).toBe(0);
    expect(n.types[0].fields.map((f) => f.order)).toEqual([1, 2, 3]);
    expect(n.types[0].fields[0].defaultExpression).toBeNull();
    expect(n.types[0].fields[2].referenceType).toBe('NhaCungCap');
  });

  it('data object: SERVICE thiếu dịch vụ, ánh xạ trùng/thiếu đường dẫn', () => {
    const d = newDataObject('t');
    d.key = 'donHang'; d.storageType = 'SERVICE';
    d.fieldMappings = [{ name: 'ma', path: 'id' }, { name: 'ma', path: '' }];
    const keys = validateDataObject(d).map((i) => i.messageKey);
    expect(keys).toContain('dataBuilder.errServiceRequired');
    expect(keys).toContain('dataBuilder.errFieldDuplicate');
    expect(keys).toContain('dataBuilder.errMappingPath');
    d.serviceKey = 'erp'; d.fieldMappings = [{ name: 'ma', path: 'id' }];
    expect(validateDataObject(d)).toEqual([]);
  });

  it('master data: trùng mã/thiếu nhãn bị chặn, normalize đánh thứ tự', () => {
    const c = newMasterData('t');
    c.key = 'kho';
    c.items = [
      { id: 'HN', label: 'Hà Nội', favorite: true },
      { id: 'HN', label: ' ', favorite: false },
    ];
    const keys = validateMasterData(c).map((i) => i.messageKey);
    expect(keys).toContain('dataBuilder.errItemDuplicate');
    expect(keys).toContain('dataBuilder.errItemLabelRequired');
    expect(normalizeMasterData(c).items.map((i) => i.sortOrder)).toEqual([1, 2]);
  });

  it('JSON nâng cao: object mới nhận, mảng/lỗi cú pháp bị từ chối', () => {
    expect(parseJsonDraft('{"key":"a"}')).toEqual({ value: { key: 'a' } });
    expect(parseJsonDraft('[1]')).toHaveProperty('error');
    expect(parseJsonDraft('{')).toHaveProperty('error');
  });

  it('dirty không phụ thuộc thứ tự key; draft mới có một kiểu một trường', () => {
    expect(sameDraft({ a: 1, b: [2] }, { b: [2], a: 1 })).toBe(true);
    expect(sameDraft({ a: 1 }, { a: 2 })).toBe(false);
    expect(newDictionary('t').types[0].fields).toHaveLength(1);
  });

  it('ép kiểu giá trị bản ghi theo kiểu trường', () => {
    expect(coerceInstanceValue('integer', '12.9')).toBe(12);
    expect(coerceInstanceValue('decimal', '1,5')).toBe(1.5);
    expect(coerceInstanceValue('boolean', 'true')).toBe(true);
    expect(coerceInstanceValue('string', '  x ')).toBe('  x ');
    expect(coerceInstanceValue('string', ' ')).toBeUndefined();
  });
});
