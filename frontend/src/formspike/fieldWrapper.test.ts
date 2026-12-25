import { describe, expect, it } from 'vitest';
import {
  FIELD_WRAPPER_ALIASES,
  fieldPropsOf,
  headingLevelOf,
  normalizeLabelPosition,
  resolveFieldWrapper,
  statusToneOf,
} from './fieldWrapper';
import type { FormComponent } from './schema';

const base: FormComponent = {
  id: 'c1',
  type: 'text',
  label: { vi: 'Số tiền', en: 'Amount' },
  variable: 'amount',
  description: { vi: 'Đơn vị triệu đồng', en: 'In millions' },
  tooltip: { vi: 'Số tiền trước thuế', en: 'Pre-tax amount' },
  accessibilityText: { vi: 'Nhập số tiền vay', en: 'Enter loan amount' },
  labelPosition: 'hidden',
  required: true,
  visibleWhen: { op: 'eq', variable: 'kind', value: 'loan' },
};

describe('resolveFieldWrapper', () => {
  it('dịch alias lưu trữ sang contract, VI và EN', () => {
    const vi = resolveFieldWrapper(base, 'vi');
    expect(vi.label).toBe('Số tiền');
    expect(vi.instructions).toBe('Đơn vị triệu đồng');
    expect(vi.help).toBe('Số tiền trước thuế');
    expect(vi.accessibilityText).toBe('Nhập số tiền vay');
    expect(vi.labelPosition).toBe('hidden');
    expect(vi.required).toBe(true);
    expect(vi.showWhen).toEqual(base.visibleWhen);
    const en = resolveFieldWrapper(base, 'en');
    expect(en.label).toBe('Amount');
    expect(en.instructions).toBe('In millions');
    expect(en.accessibilityText).toBe('Enter loan amount');
  });

  it('definition cũ thiếu trường mới: mặc định cũ, không vỡ', () => {
    const legacy: FormComponent = {
      id: 'old', type: 'text', label: 'Tên', variable: 'name',
    };
    const resolved = resolveFieldWrapper(legacy, 'vi');
    expect(resolved.labelPosition).toBe('top');
    expect(resolved.instructions).toBeUndefined();
    expect(resolved.help).toBeUndefined();
    expect(resolved.accessibilityText).toBeUndefined();
    expect(resolved.required).toBe(false);
    expect(resolved.disabled).toBe(false);
    expect(resolved.readOnly).toBe(false);
  });

  it('trạng thái runtime ghi đè required/disabled/readOnly/error', () => {
    const resolved = resolveFieldWrapper(base, 'vi', {
      required: false, disabled: true, readOnly: true, error: 'Lỗi',
    });
    expect(resolved.required).toBe(false);
    expect(resolved.disabled).toBe(true);
    expect(resolved.readOnly).toBe(true);
    expect(resolved.error).toBe('Lỗi');
  });

  it('fieldPropsOf sẵn sàng cho <Field>', () => {
    const props = fieldPropsOf(resolveFieldWrapper(base, 'vi'), {
      requiredText: 'bắt buộc', helpLabel: 'Trợ giúp',
    });
    expect(props.label).toBe('Số tiền');
    expect(props.instructions).toBe('Đơn vị triệu đồng');
    expect(props.requiredText).toBe('bắt buộc');
    expect(props.helpLabel).toBe('Trợ giúp');
  });
});

describe('enum ngữ nghĩa', () => {
  it('normalizeLabelPosition: lạ fallback top, hidden hợp lệ', () => {
    expect(normalizeLabelPosition('hidden')).toBe('hidden');
    expect(normalizeLabelPosition('left')).toBe('left');
    expect(normalizeLabelPosition('middle')).toBe('top');
    expect(normalizeLabelPosition(undefined)).toBe('top');
  });

  it('headingLevelOf: mặc định 4, lạ về 4', () => {
    expect(headingLevelOf({ ...base, type: 'heading' })).toBe(4);
    expect(headingLevelOf({ ...base, type: 'heading', headingLevel: 2 }))
      .toBe(2);
    expect(headingLevelOf({ ...base, type: 'heading', headingLevel: 99 }))
      .toBe(4);
  });

  it('statusToneOf map level badge/alert', () => {
    expect(statusToneOf('success')).toBe('success');
    expect(statusToneOf('warning')).toBe('warning');
    expect(statusToneOf('danger')).toBe('danger');
    expect(statusToneOf('info')).toBe('info');
    expect(statusToneOf(undefined)).toBe('info');
  });
});

describe('FIELD_WRAPPER_ALIASES khớp COMMON_FIELD_PROPS của registry', () => {
  it('alias canonical -> storageKey, không trùng', () => {
    expect(FIELD_WRAPPER_ALIASES.map((alias) => alias.key)).toEqual([
      'label', 'instructions', 'help', 'accessibilityText',
      'labelPosition', 'required', 'disabled', 'showWhen',
    ]);
    const storage = FIELD_WRAPPER_ALIASES.map((alias) => alias.storageKey);
    expect(storage).toEqual([
      'label', 'description', 'tooltip', 'accessibilityText',
      'labelPosition', 'required', 'disabled', 'visibleWhen',
    ]);
    expect(new Set(storage).size).toBe(storage.length);
  });
});
