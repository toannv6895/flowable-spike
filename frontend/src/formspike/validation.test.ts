import { describe, expect, it } from 'vitest';
import { FormComponent } from './schema';
import {
  checkValidationRule, numericBounds, validateComponents, validateValue,
} from './validation';
import { validateWizardStep } from './wizard';

const text = (patch: Partial<FormComponent> = {}): FormComponent => ({
  id: 'c1', type: 'text', label: { vi: 'Mã', en: 'Code' },
  variable: 'code', ...patch,
});

describe('validateValue', () => {
  it('required + empty skips rules when not required', () => {
    expect(validateValue(text({ required: true }), '', {}, 'vi'))
      .toEqual(['Mã là bắt buộc.']);
    expect(validateValue(text({
      validations: [{ type: 'pattern', pattern: 'A[0-9]' }],
    }), '', {}, 'vi')).toEqual([]);
  });

  it('pattern / minLength / maxLength with locale + custom message', () => {
    const c = text({
      validations: [
        { type: 'pattern', pattern: '^[A-Z]{2}-\\d+$' },
        { type: 'minLength', value: 5 },
        { type: 'maxLength', value: 6, message: { vi: 'Quá dài', en: 'Too long' } },
      ],
    });
    expect(validateValue(c, 'AB-12', {}, 'vi')).toEqual([]);
    expect(validateValue(c, 'ab', {}, 'en')).toEqual([
      'Code has an invalid format.',
      'Code must be at least 5 characters.',
    ]);
    expect(validateValue(c, 'AB-12345', {}, 'vi')).toEqual(['Quá dài']);
  });

  it('invalid regex is ignored, not crashing', () => {
    expect(checkValidationRule(
      { type: 'pattern', pattern: '([' }, 'x', {})).toBe(true);
  });

  it('min/max numeric', () => {
    const c = text({
      type: 'number', variable: 'amount',
      validations: [{ type: 'min', value: 10 }, { type: 'max', value: 100 }],
    });
    expect(validateValue(c, 5, {}, 'vi')).toEqual(['Mã phải >= 10.']);
    expect(validateValue(c, 500, {}, 'en')).toEqual(['Code must be <= 100.']);
    expect(validateValue(c, 50, {}, 'vi')).toEqual([]);
  });

  it('email / url', () => {
    expect(checkValidationRule({ type: 'email' }, 'a@b.co', {})).toBe(true);
    expect(checkValidationRule({ type: 'email' }, 'a@b', {})).toBe(false);
    expect(checkValidationRule({ type: 'url' }, 'https://x.co/a', {})).toBe(true);
    expect(checkValidationRule({ type: 'url' }, 'javascript:alert(1)', {}))
      .toBe(false);
    expect(checkValidationRule({ type: 'url' }, 'not a url', {})).toBe(false);
  });

  it('custom condition node and expression string', () => {
    const node = text({
      validations: [{
        type: 'custom',
        condition: { op: 'gt', variable: 'amount', value: 0 },
      }],
    });
    expect(validateValue(node, 'x', { amount: 5 }, 'vi')).toEqual([]);
    expect(validateValue(node, 'x', { amount: 0 }, 'vi'))
      .toEqual(['Mã không hợp lệ.']);
    const expr = text({
      validations: [{ type: 'custom', condition: 'len(value) >= 3 && amount > 0' }],
    });
    expect(validateValue(expr, 'abcd', { amount: 1 }, 'vi')).toEqual([]);
    expect(validateValue(expr, 'ab', { amount: 1 }, 'vi')).toHaveLength(1);
    // Biểu thức độc trong custom: bỏ qua rule thay vì vỡ form.
    const hostile = text({
      validations: [{ type: 'custom', condition: 'alert(1)' }],
    });
    expect(validateValue(hostile, 'x', {}, 'vi')).toEqual([]);
  });
});

describe('validateComponents (page pre-action)', () => {
  it('collects required + validations, respects visible/disabled', () => {
    const components: FormComponent[] = [
      text({ required: true }),
      {
        id: 'c2', type: 'number', label: 'Amount', variable: 'amount',
        validations: [{ type: 'min', value: 10 }],
      },
      {
        id: 'c3', type: 'text', label: 'Hidden', variable: 'hiddenField',
        required: true,
        visibleWhen: { op: 'eq', variable: 'channel', value: 'branch' },
      },
      {
        id: 'c4', type: 'text', label: 'Off', variable: 'offField',
        required: true, disabled: true,
      },
      {
        id: 'c5', type: 'panel', label: 'Panel',
        components: [{
          id: 'c6', type: 'text', label: 'Nested', variable: 'nested',
          required: true,
        }],
      },
    ];
    const errors = validateComponents(
      components, { code: '', amount: 5, channel: 'web' }, 'en');
    expect(errors.map((e) => e.variable)).toEqual(['code', 'amount', 'nested']);
    expect(validateComponents(components,
      { code: 'A', amount: 50, channel: 'web', nested: 'x' }, 'en'))
      .toEqual([]);
  });
});

describe('validateWizardStep with validations', () => {
  it('pattern rule blocks Next', () => {
    const step = [text({
      validations: [{ type: 'pattern', pattern: 'A[0-9]' }],
    })];
    expect(validateWizardStep(step, { code: 'B1' }, 'vi'))
      .toEqual([{ variable: 'code', label: 'Mã', message: 'Mã không đúng định dạng.' }]);
    expect(validateWizardStep(step, { code: 'A1' }, 'vi')).toEqual([]);
  });
});

describe('definition round-trip keeps new fields', () => {
  it('normalize + JSON toggle preserve validations/actions/onChange', async () => {
    const { normalizeFormDefinition, normalizeUnifiedPageDefinition } =
      await import('./normalize');
    const { parseFormDefinition } = await import('./antdAdapter');
    const definition = {
      key: 'loanPage', name: 'Loan', modelType: 'page', schemaVersion: 2,
      components: [
        {
          id: 'c1', type: 'text', label: 'Code', variable: 'code',
          validations: [{ type: 'pattern', pattern: '^A' }],
          defaultValue: '{{qty * 2}}', computed: 'qty + 1',
          onChange: [{ kind: 'reload', targetComponentId: 't1' }],
        },
        {
          id: 'b1', type: 'button', label: 'Go',
          confirm: { title: 'Sure?' }, permissionGroups: ['admin'],
          responseMapping: { createdId: 'id' },
          actions: [
            { kind: 'assign', targetVariable: 'x', expression: '1' },
            { kind: 'createInstance', definitionKey: 'loan',
              navigationUrl: '#/work/{{$response.id}}' },
          ],
        },
      ],
      outcomes: [],
    };
    const normalized = normalizeFormDefinition(definition);
    expect(normalized?.modelType).toBe('page');
    expect(normalized?.components[0].validations)
      .toEqual([{ type: 'pattern', pattern: '^A' }]);
    expect(normalized?.components[0].onChange)
      .toEqual([{ kind: 'reload', targetComponentId: 't1' }]);
    expect(normalized?.components[1].actions).toHaveLength(2);
    expect(normalized?.components[1].confirm).toEqual({ title: 'Sure?' });
    const unified = normalizeUnifiedPageDefinition(definition, 'loanPage');
    expect(unified?.components[1].permissionGroups).toEqual(['admin']);
    expect(unified?.components[1].responseMapping)
      .toEqual({ createdId: 'id' });
    const parsed = parseFormDefinition(JSON.stringify(definition));
    expect(parsed.error).toBeNull();
    expect(parsed.schema?.modelType).toBe('page');
    expect(parsed.schema?.components[0].defaultValue).toBe('{{qty * 2}}');
    expect(parsed.schema?.components[0].computed).toBe('qty + 1');
  });
});

describe('numericBounds', () => {
  const number = (patch: Partial<FormComponent> = {}): FormComponent => ({
    id: 'n1', type: 'number', label: { vi: 'Phí', en: 'Fee' },
    variable: 'fee', ...patch,
  });

  it('lấy min/max từ validation rules (fee/amount min 0)', () => {
    expect(numericBounds(number({
      validations: [{ type: 'min', value: 0 }, { type: 'max', value: 100 }],
    }))).toEqual({ min: 0, max: 100 });
    expect(numericBounds(number())).toEqual({ min: undefined, max: undefined });
  });

  it('hợp với min/max trực tiếp, lấy bound chặt nhất, bỏ rule rác', () => {
    expect(numericBounds(number({
      min: -10, max: 50,
      validations: [
        { type: 'min', value: 0 }, { type: 'min', value: 5 },
        { type: 'max', value: 80 }, { type: 'pattern', pattern: 'x' },
        { type: 'min', value: Number.NaN },
      ],
    }))).toEqual({ min: 5, max: 50 });
  });
});

describe('R48 fx min/max', () => {
  it('biểu thức min/max thắng giá trị tĩnh của rule', () => {
    const component = {
      id: 'n1', type: 'number' as const,
      label: { vi: 'Số tiền', en: 'Amount' }, variable: 'amount',
      validations: [{ type: 'min' as const, value: 0 },
        { type: 'max' as const, value: 999999 }],
      propertyExpressions: { min: 'hanMuc * 0.1', max: 'hanMuc' },
    };
    expect(validateValue(component, 50, { hanMuc: 1000 }, 'vi'))
      .toHaveLength(1);
    expect(validateValue(component, 500, { hanMuc: 1000 }, 'vi'))
      .toHaveLength(0);
    expect(validateValue(component, 2000, { hanMuc: 1000 }, 'vi'))
      .toHaveLength(1);
  });
});

describe('R49 rating/dynamicPanel validation', () => {
  it('rating ngoài thang hoặc lẻ khi không nửa sao báo lỗi', () => {
    const rating: FormComponent = { id: 'r1', type: 'rating',
      label: { vi: 'Đánh giá', en: 'Rating' }, variable: 'rating',
      rating: { max: 5 } };
    expect(validateValue(rating, 4, {}, 'vi')).toEqual([]);
    expect(validateValue(rating, 6, {}, 'vi')).toHaveLength(1);
    expect(validateValue(rating, 3.5, {}, 'vi')).toHaveLength(1);
    expect(validateValue({ ...rating,
      rating: { max: 5, allowHalf: true } }, 3.5, {}, 'vi')).toEqual([]);
  });
  it('dynamicPanel min/max dòng + trường con bắt buộc theo dòng', () => {
    const dynamic: FormComponent = { id: 'd1', type: 'dynamicPanel',
      label: { vi: 'Nhóm lặp', en: 'Dynamic' }, variable: 'items',
      repeat: true, repeatConfig: { minRows: 1, maxRows: 2 },
      components: [{ id: 'n1', type: 'text',
        label: { vi: 'Tên', en: 'Name' }, variable: 'name',
        required: true }] };
    expect(validateComponents([dynamic], { items: [] }, 'vi')
      .length).toBeGreaterThan(0);
    expect(validateComponents([dynamic],
      { items: [{ name: '' }] }, 'vi').length).toBeGreaterThan(0);
    expect(validateComponents([dynamic],
      { items: [{ name: 'A' }] }, 'vi')).toEqual([]);
    expect(validateComponents([dynamic],
      { items: [{ name: 'A' }, { name: 'B' }, { name: 'C' }] }, 'vi')
      .length).toBeGreaterThan(0);
  });
  it('R54 lỗi dòng lồng mang đường dẫn items[1].name', () => {
    const dynamic: FormComponent = { id: 'd1', type: 'dynamicPanel',
      label: { vi: 'Nhóm lặp', en: 'Dynamic' }, variable: 'items',
      repeat: true, repeatConfig: { minRows: 1, maxRows: 5 },
      components: [{ id: 'n1', type: 'text',
        label: { vi: 'Tên', en: 'Name' }, variable: 'name',
        required: true }] };
    const errors = validateComponents([dynamic],
      { items: [{ name: 'A' }, { name: '' }] }, 'vi');
    expect(errors.map((e) => e.variable)).toContain('items[1].name');
  });
});
