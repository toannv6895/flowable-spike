import { describe, expect, it } from 'vitest';
import {
  accessFromLegacy, formatCmpValue, legacyFromAccess, normalizeAccess,
  serializeAccess, validateAccess, withCmpOp, withCmpValue,
} from './accessLogic';
import type { AccessPolicy } from './api';

const sample: AccessPolicy = {
  mode: 'restricted',
  subjects: [
    { type: 'group', id: 'managers' },
    { type: 'user', id: 'user1' },
    { type: 'role', id: 'approver' },
  ],
  scopes: [{ type: 'org', key: 'A1' }, { type: 'menu', key: 'sales' }],
  rowAccess: [{
    typeKey: 'donHang',
    operations: ['read', 'search'],
    predicate: {
      op: 'and',
      args: [
        { op: 'cmp', field: 'id', cmp: 'startsWith', value: 'OUC-' },
        {
          op: 'or',
          args: [
            { op: 'cmp', field: 'donVi', cmp: 'eq', value: 'A1' },
            { op: 'cmp', field: 'donVi', cmp: 'in', value: ['A2', 'A3'] },
            { op: 'cmp', field: 'ghiChu', cmp: 'isNull', value: null },
          ],
        },
      ],
    },
  }],
};

describe('accessLogic', () => {
  it('serialize giữ đúng hợp đồng, trim + dedupe + tách in', () => {
    const messy: AccessPolicy = {
      ...sample,
      subjects: [...sample.subjects, { type: 'group', id: ' managers ' }],
      rowAccess: [{
        ...sample.rowAccess[0],
        typeKey: ' donHang ',
        predicate: {
          op: 'and',
          args: [
            { op: 'cmp', field: ' donVi ', cmp: 'in', value: 'A1, A2,' },
            { op: 'cmp', field: 'ghiChu', cmp: 'isNotNull', value: 'x' },
          ],
        },
      }],
    };
    const out = serializeAccess(messy);
    expect(out.subjects).toHaveLength(3);
    expect(out.rowAccess[0].typeKey).toBe('donHang');
    expect(out.rowAccess[0].predicate.args[0]).toEqual({
      op: 'cmp', field: 'donVi', cmp: 'in', value: ['A1', 'A2'],
    });
    expect(out.rowAccess[0].predicate.args[1]).toEqual({
      op: 'cmp', field: 'ghiChu', cmp: 'isNotNull', value: null,
    });
    // Round-trip ổn định.
    expect(serializeAccess(out)).toEqual(out);
    expect(normalizeAccess(JSON.parse(JSON.stringify(sample))))
      .toEqual(sample);
  });

  it('normalize dữ liệu lạ/rỗng về inherit an toàn', () => {
    expect(normalizeAccess(undefined).mode).toBe('inherit');
    expect(normalizeAccess({ mode: 'x', subjects: [{ type: 'x', id: 'a' }] }))
      .toEqual({ mode: 'inherit', subjects: [], scopes: [], rowAccess: [] });
    expect(normalizeAccess({
      mode: 'restricted',
      rowAccess: [{ typeKey: 't', operations: ['read', 'delete'],
        predicate: { op: 'cmp', field: 'f', cmp: 'eq', value: '1' } }],
    }).rowAccess[0]).toEqual({
      typeKey: 't', operations: ['read'],
      predicate: { op: 'and', args: [] },
    });
  });

  it('legacy users/groups <-> access', () => {
    expect(accessFromLegacy([], []).mode).toBe('inherit');
    const policy = accessFromLegacy(['user1'], ['managers']);
    expect(policy.mode).toBe('restricted');
    expect(legacyFromAccess(policy))
      .toEqual({ users: ['user1'], groups: ['managers'] });
    expect(legacyFromAccess({ ...policy, mode: 'inherit' }))
      .toEqual({ users: [], groups: [] });
    // Role ghi xuống groupsAccess cũ để backend cũ vẫn chặn được.
    expect(legacyFromAccess(sample).groups)
      .toEqual(['managers', 'approver']);
  });

  it('validate: field/value rỗng, regex sai, typeKey/operations', () => {
    expect(validateAccess(sample)).toEqual([]);
    const bad: AccessPolicy = {
      mode: 'restricted', subjects: [], scopes: [],
      rowAccess: [{
        typeKey: '', operations: [],
        predicate: {
          op: 'and',
          args: [
            { op: 'cmp', field: '', cmp: 'eq', value: '' },
            { op: 'cmp', field: 'id', cmp: 'matches', value: '([' },
            { op: 'or', args: [] },
          ],
        },
      }],
    };
    expect(validateAccess(bad).map((e) => e.code)).toEqual([
      'emptyTypeKey', 'noOperations', 'emptyField', 'emptyValue',
      'invalidRegex', 'emptyPredicate',
    ]);
    // Kế thừa không xét nội dung giữ lại.
    expect(validateAccess({ ...bad, mode: 'inherit' })).toEqual([]);
    // like dùng % không phải regex.
    expect(validateAccess({
      ...sample,
      rowAccess: [{
        typeKey: 't', operations: ['export'],
        predicate: { op: 'and', args: [
          { op: 'cmp', field: 'id', cmp: 'like', value: 'OUC-%' }] },
      }],
    })).toEqual([]);
  });

  it('đổi operator giữ giá trị đang gõ', () => {
    const cmp = { op: 'cmp' as const, field: 'donVi', cmp: 'eq' as const,
      value: 'A1' };
    const asIn = withCmpValue(withCmpOp(cmp, 'in'), 'A1, ');
    expect(formatCmpValue(asIn)).toBe('A1, ');
    expect(withCmpOp(asIn, 'isNull').value).toBeNull();
    expect(formatCmpValue({ ...cmp, cmp: 'in', value: ['A1', 'A2'] }))
      .toBe('A1, A2');
  });
});

import {
  accessWarnings, countConditions, foldSearchText, humanizeKey,
  matchesSearch, predicateText,
} from './accessLogic';

describe('accessLogic UI tóm tắt/picker', () => {
  it('tìm không dấu, humanize khoá kỹ thuật', () => {
    expect(foldSearchText('Đơn hàng')).toBe('don hang');
    expect(matchesSearch('don hang', 'Đơn hàng', 'donHang')).toBe(true);
    expect(matchesSearch('khach', 'Đơn hàng')).toBe(false);
    expect(humanizeKey('donHang')).toBe('Don Hang');
    expect(humanizeKey('don_hang-page')).toBe('Don Hang Page');
    expect(humanizeKey('id')).toBe('Id');
  });

  it('cảnh báo widening: rỗng, direct-user, export', () => {
    expect(accessWarnings(sample)).toEqual(['directUser']);
    expect(accessWarnings({
      mode: 'restricted', subjects: [], scopes: [],
      rowAccess: [{ typeKey: 't', operations: ['export'],
        predicate: { op: 'and', args: [] } }],
    })).toEqual(['noSubjects', 'exportEnabled']);
    expect(accessWarnings({ ...sample, mode: 'inherit' })).toEqual([]);
  });

  it('câu điều kiện + đếm điều kiện lồng nhóm', () => {
    const predicate = sample.rowAccess[0].predicate;
    expect(countConditions(predicate)).toBe(4);
    const text = predicateText(
      predicate,
      (field) => ({ id: 'Mã', donVi: 'Đơn vị', ghiChu: 'Ghi chú' })[field]
        ?? field,
      (op) => ({ startsWith: 'Bắt đầu bằng', eq: 'Bằng', in: 'Trong danh sách',
        isNull: 'Trống' } as Record<string, string>)[op] ?? op,
      (op) => (op === 'and' ? 'Và' : 'Hoặc'),
    );
    expect(text).toBe(
      'Mã bắt đầu bằng OUC- và (Đơn vị bằng A1 hoặc '
      + 'Đơn vị trong danh sách A2, A3 hoặc Ghi chú trống)');
  });
});
