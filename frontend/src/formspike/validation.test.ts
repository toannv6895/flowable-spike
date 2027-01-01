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
      .toEqual([{
        variable: 'code', componentId: 'c1', label: 'Mã',
        code: 'pattern', path: 'components[0]',
        message: 'Mã không đúng định dạng.',
        suggestion: 'Kiểm tra định dạng của Mã theo mẫu được yêu cầu.',
      }]);
    expect(validateWizardStep(step, { code: 'A1' }, 'vi')).toEqual([]);
  });

  // Pairwise precedence Hiện/Bật/Bắt buộc x container sections:
  // mục ẩn/tắt không được nuốt lỗi required của mục sau (regression
  // return-thay-continue), splitter cũng validate như accordion.
  it('hidden/disabled first section does not swallow later required', () => {
    const requiredField = (id: string, variable: string): FormComponent => ({
      id, type: 'text', label: variable, variable, required: true,
    });
    for (const type of ['tabs', 'accordion', 'splitter'] as const) {
      const sections = [
        { key: 's1', label: 'S1',
          visibleWhen: { op: 'eq' as const, variable: 'show', value: 'yes' },
          components: [requiredField('a', 'hiddenField')] },
        { key: 's2', label: 'S2',
          components: [requiredField('b', 'laterField')] },
      ];
      const component: FormComponent = type === 'tabs'
        ? { id: 'x', type, label: 'X', tabs: sections }
        : { id: 'x', type, label: 'X', sections };
      const errors = validateWizardStep([component], { show: 'no' }, 'vi');
      expect(errors.map((e) => e.variable), type).toEqual(['laterField']);
      // Mục đầu hiện trở lại thì cả hai cùng bắt required.
      const shown = validateWizardStep([component], { show: 'yes' }, 'vi');
      expect(shown.map((e) => e.variable), type)
        .toEqual(['hiddenField', 'laterField']);
    }
    // Section disabled (enabledWhen sai) + requiredWhen ở mục sau.
    const wizard: FormComponent = {
      id: 'w', type: 'wizard', label: 'W',
      steps: [
        { label: 'Step 1', disabled: true,
          components: [requiredField('a', 'offField')] },
        { label: 'Step 2', components: [{
          id: 'b', type: 'text', label: 'condField', variable: 'condField',
          requiredWhen: { op: 'eq' as const, variable: 'mode', value: 'strict' },
        }] },
      ],
    };
    expect(validateWizardStep([wizard], { mode: 'strict' }, 'vi')
      .map((e) => e.variable)).toEqual(['condField']);
    expect(validateWizardStep([wizard], { mode: 'loose' }, 'vi'))
      .toEqual([]);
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
