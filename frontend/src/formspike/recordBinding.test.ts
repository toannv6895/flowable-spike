import { describe, expect, it } from 'vitest';
import { FormComponent } from './schema';
import {
  effectiveComputed, effectiveDefaultValue, inferValueSource,
  isRecordBindingComplete, isValueSourceReadOnly, recordTypeDesignHash,
  resolveRecordId, supportsRecordBinding, valueSourcePatch,
} from './recordBinding';

const base: FormComponent = { id: 'c1', type: 'text', label: 'Tên' };

describe('recordBinding field-first', () => {
  it('chỉ element bảng/chi tiết/nút/link/record nhận binding', () => {
    expect(supportsRecordBinding('record')).toBe(true);
    expect(supportsRecordBinding('datatable')).toBe(true);
    expect(supportsRecordBinding('masterDetail')).toBe(true);
    expect(supportsRecordBinding('button')).toBe(true);
    expect(supportsRecordBinding('link')).toBe(true);
    expect(supportsRecordBinding('text')).toBe(false);
    expect(supportsRecordBinding('heading')).toBe(false);
  });

  it('binding hoàn chỉnh theo view', () => {
    expect(isRecordBindingComplete(undefined)).toBe(false);
    expect(isRecordBindingComplete({ view: 'list', typeKey: 'order' }))
      .toBe(true);
    expect(isRecordBindingComplete({ view: 'list' })).toBe(false);
    expect(isRecordBindingComplete({ view: 'report', reportKey: 'sales' }))
      .toBe(true);
    expect(isRecordBindingComplete({ view: 'detail', typeKey: 'order' }))
      .toBe(false);
    expect(isRecordBindingComplete({
      view: 'balances', typeKey: 'stock',
      recordIdVariable: 'stockId',
    })).toBe(true);
  });

  it('resolveRecordId: biến thắng, template, tĩnh, rỗng', () => {
    const binding = {
      view: 'detail' as const, typeKey: 'order',
      recordIdVariable: 'orderId', recordId: '{{fallbackId}}',
    };
    expect(resolveRecordId(binding, { orderId: ' a ', fallbackId: 'b' }))
      .toBe('a');
    expect(resolveRecordId(binding, { fallbackId: 'b' })).toBe('b');
    expect(resolveRecordId(
      { view: 'detail', typeKey: 'order', recordId: 'fixed' }, {}))
      .toBe('fixed');
    expect(resolveRecordId(binding, {})).toBe('');
    expect(resolveRecordId(undefined, { orderId: 'a' })).toBe('');
  });

  it('lối mở nhanh loại bản ghi mã hoá key', () => {
    expect(recordTypeDesignHash('don hang/1'))
      .toBe('#/design/recordType/don%20hang%2F1');
  });
});

describe('valueSource', () => {
  it('suy ra từ definition cũ computed/defaultValue', () => {
    expect(inferValueSource({ ...base, computed: 'a + b' }))
      .toEqual({ kind: 'expression', expression: 'a + b' });
    expect(inferValueSource({ ...base, defaultValue: 5 }))
      .toEqual({ kind: 'static', value: 5 });
    expect(inferValueSource(base)).toBeUndefined();
  });

  it('patch đồng bộ defaultValue/computed theo nguồn', () => {
    expect(valueSourcePatch({ kind: 'static', value: 'x' }))
      .toEqual({ valueSource: { kind: 'static', value: 'x' },
        defaultValue: 'x', computed: undefined });
    expect(valueSourcePatch({ kind: 'variable', variable: 'total' }))
      .toMatchObject({ computed: 'total', defaultValue: undefined });
    expect(valueSourcePatch({
      kind: 'recordField', typeKey: 'order',
      recordIdVariable: 'orderId', field: 'total',
    })).toMatchObject({ computed: undefined, defaultValue: undefined });
    expect(valueSourcePatch(undefined)).toEqual({
      valueSource: undefined, defaultValue: undefined,
      computed: undefined,
    });
  });

  it('computed/default hiệu dụng và chỉ đọc', () => {
    expect(effectiveComputed({
      ...base, valueSource: { kind: 'variable', variable: 'total' },
    })).toBe('total');
    expect(effectiveDefaultValue({
      ...base, valueSource: { kind: 'static', value: 7 },
    })).toBe(7);
    expect(isValueSourceReadOnly({
      ...base, valueSource: { kind: 'record', typeKey: 'order',
        recordIdVariable: 'orderId' },
    })).toBe(true);
    expect(isValueSourceReadOnly({ ...base, defaultValue: 1 }))
      .toBe(false);
  });
});
