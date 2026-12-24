import { describe, expect, it } from 'vitest';
import {
  actionScope, applyFieldChoice, computedExpression,
  conditionToExpression, conditionsToPredicate, definitionDiff,
  draftHash, emptyField, grantWarnings, legacyGrants,
  lifecycleStatuses, predicateToConditions, slugifyCode,
  starterDefinition,
} from './builderLogic';
import type { PolicyGrant } from '../../api/recordBuilder';

describe('builderLogic GĐ6 đội A', () => {
  it('mã tự sinh bỏ dấu tiếng Việt', () => {
    expect(slugifyCode('Đơn nghỉ phép')).toBe('don_nghi_phep');
    expect(slugifyCode('123 abc')).toBe('x_123_abc');
    expect(slugifyCode('!!!')).toBe('');
  });

  it('mẫu chứng từ có dòng con + tổng tính tự động + duyệt', () => {
    const definition = starterDefinition('document', 'invoice', { vi: 'Hoá đơn' });
    expect(definition.fields.map((f) => f.kind)).toEqual(
      ['SCALAR', 'CHILD_COLLECTION', 'SCALAR']);
    expect(definition.fields[2].computedExpression?.source)
      .toBe('sum(lines.amount)');
    expect(definition.transitions[0].toStatus).toBe('approved');
    expect(lifecycleStatuses(definition)).toContainEqual(
      { status: 'approved', initial: false, locked: true });
  });

  it('mẫu biến động có trường movement biên dưới 0', () => {
    const definition = starterDefinition('movement', 'stock', { vi: 'Kho' });
    const balance = definition.fields.find((f) => f.name === 'balance');
    expect(balance?.movement?.minBalance).toBe('0');
  });

  it('kiểu trường chọn từ danh mục ánh xạ kind/typeRef', () => {
    const field = emptyField('customer', 0);
    const reference = applyFieldChoice(field, 'reference');
    expect(reference.kind).toBe('REFERENCE');
    expect(reference.typeRef).toBeNull();
    const decimal = applyFieldChoice(reference, 'decimal');
    expect(decimal.kind).toBe('SCALAR');
    expect(decimal.typeRef).toBe('decimal');
    expect(decimal.reference).toBeNull();
  });

  it('biểu thức tính tự động từ chọn nguồn + phép', () => {
    expect(computedExpression('sum', 'lines.amount'))
      .toBe('sum(lines.amount)');
    expect(computedExpression('multiply', 'quantity', 'price'))
      .toBe('quantity * price');
  });

  it('điều kiện picker sinh biểu thức guard, thoát nháy đơn', () => {
    const fields = [{ ...emptyField('code', 0) }];
    expect(conditionToExpression(
      { field: 'code', operator: 'eq', valueSource: 'constant', value: "a'b" },
      fields)).toBe("$record.code == 'a\\'b'");
    expect(conditionToExpression(
      { field: 'code', operator: 'eq', valueSource: 'subjectAttr', value: 'userId' },
      fields)).toBe('$record.code == $currentUser');
    // Thuộc tính ngoài biến biểu thức: không sinh biểu thức giả.
    expect(conditionToExpression(
      { field: 'code', operator: 'eq', valueSource: 'subjectAttr', value: 'region' },
      fields)).toBeNull();
  });

  it('predicate AST GĐ5: hằng, thuộc tính chủ thể, VÀ + phủ định, đọc lại được', () => {
    const fields = [
      { ...emptyField('region', 0) },
      { ...emptyField('ownerId', 1) },
    ];
    const json = conditionsToPredicate([
      { negate: false, condition: {
        field: 'region', operator: 'eq',
        valueSource: 'subjectAttr', value: 'region' } },
      { negate: true, condition: {
        field: 'ownerId', operator: 'isNull',
        valueSource: 'constant', value: '' } },
    ], 'and', fields);
    expect(JSON.parse(json!)).toEqual({
      op: 'and',
      args: [
        { op: 'cmp', field: 'region', cmp: 'eq', subjectAttr: 'region' },
        { op: 'not', args: [{ op: 'cmp', field: 'ownerId', cmp: 'isNull' }] },
      ],
    });
    const back = predicateToConditions(json);
    expect(back.joiner).toBe('and');
    expect(back.rows).toHaveLength(2);
    expect(back.rows[1].negate).toBe(true);
    // Thuộc tính ngoài allowlist bị loại, không sinh predicate.
    expect(conditionsToPredicate([
      { negate: false, condition: {
        field: 'region', operator: 'eq',
        valueSource: 'subjectAttr', value: 'salary' } },
    ], 'and', fields)).toBeNull();
  });

  it('cảnh báo predicate luôn đúng + export trên loại sensitive', () => {
    const definition = starterDefinition('catalog', 'asset', { vi: 'Tài sản' });
    definition.fields[0].sensitive = true;
    const grant: PolicyGrant = {
      subject: { kind: 'group', key: 'sales' },
      typeKey: 'asset',
      operations: ['read', 'export'],
      rowPredicate: null,
      fields: { default: 'read', overrides: {} },
      actions: [],
    };
    expect(grantWarnings(grant, definition, null))
      .toEqual(['alwaysTrueExport']);
    expect(grantWarnings(
      { ...grant, operations: ['read'] }, definition, null)).toEqual([]);
    expect(grantWarnings(grant, definition, new Set(['other'])))
      .toContain('orphanGrant');
  });

  it('grant legacy suy từ allowedGroups', () => {
    const definition = starterDefinition('catalog', 'asset', { vi: 'Tài sản' });
    definition.allowedGroups = ['sales'];
    const grants = legacyGrants([definition]);
    expect(grants).toHaveLength(1);
    expect(grants[0].subject).toEqual({ kind: 'group', key: 'sales' });
    expect(grants[0].operations).not.toContain('export');
  });

  it('hash draft đổi khi sửa sau mô phỏng (khoá publish lại)', () => {
    const before = draftHash({ key: 'p', grants: [] });
    const after = draftHash({
      key: 'p',
      grants: [{ subject: { kind: 'group', key: 'sales' } }],
    });
    expect(before).not.toBe(after);
    expect(draftHash({ key: 'p', grants: [] })).toBe(before);
  });

  it('phạm vi dữ liệu hành động tự suy từ bước', () => {
    const scope = actionScope({
      actionKey: 'approve', version: 1, status: 'DRAFT', labels: {},
      callerGroups: [], targetTypeKey: 'invoice', inputs: [],
      contentHash: null, sod: null,
      steps: [
        { kind: 'transition', stepId: 's1', typeKey: 'invoice',
          transitionName: 'approve' },
        { kind: 'create', stepId: 's2', typeKey: 'note',
          fieldValues: { text: { kind: 'literal', value: 'x' } } },
        { kind: 'forEach', stepId: 's3',
          source: { kind: 'inputArray', inputName: 'lines' },
          inner: { kind: 'update', stepId: 's3', typeKey: 'invoice_line',
            fieldValues: { amount: { kind: 'item', fieldName: 'amount' } } } },
      ],
    });
    expect(scope).toContainEqual(
      { typeKey: 'invoice', operation: 'transition', fields: ['approve'] });
    expect(scope).toContainEqual(
      { typeKey: 'note', operation: 'create', fields: ['text'] });
    expect(scope).toContainEqual(
      { typeKey: 'invoice_line', operation: 'update', fields: ['amount'] });
  });

  it('diff phiên bản dạng bảng trường thay đổi', () => {
    const before = starterDefinition('catalog', 'asset', { vi: 'Tài sản' });
    const after = starterDefinition('catalog', 'asset', { vi: 'Tài sản' });
    after.fields = after.fields.filter((f) => f.name !== 'name');
    after.fields.push({ ...emptyField('cost', 2), typeRef: 'decimal' });
    const diff = definitionDiff(before, after);
    expect(diff).toContainEqual(
      { name: 'cost', change: 'added', detail: 'SCALAR' });
    expect(diff).toContainEqual(
      { name: 'name', change: 'removed', detail: '' });
  });
});
