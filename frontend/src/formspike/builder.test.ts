import { describe, expect, it } from 'vitest';
import { formToAmis, formVariables, submitData } from './adapter';
import {
  buildSimpleCondition,
  createComponent,
  createOutcome,
  duplicateComponent,
  insertComponent,
  isComplexCondition,
  localizedValue,
  moveComponent,
  PALETTE,
  parseSimpleCondition,
  removeComponent,
  removeOutcome,
  updateComponent,
  updateOutcome,
  withLocalizedValue,
} from './builder';
import { FormComponent, FormSchema } from './schema';

const text = (id: string, variable: string): FormComponent => ({
  id, type: 'text', label: variable, variable,
});

describe('builder: createComponent', () => {
  it('palette covers the required types including display types', () => {
    expect(PALETTE.map((item) => item.type)).toEqual([
      'text', 'textarea', 'number', 'date', 'select', 'radio', 'checkbox',
      'switch', 'file', 'userPicker', 'subform', 'heading', 'label', 'divider',
    ]);
  });

  it('creates unique id/variable and type defaults', () => {
    const existing = [text('c2', 'text'), text('c3', 'select')];
    const created = createComponent('text', existing);
    expect(created.variable).toBe('text2');
    expect(existing.map((c) => c.id)).not.toContain(created.id);

    const select = createComponent('select', existing);
    expect(select.variable).toBe('select2');
    expect(select.datasource).toMatchObject({ type: 'static' });

    const picker = createComponent('userPicker', []);
    expect(picker.pickerKind).toBe('userGroup');

    const subform = createComponent('subform', []);
    expect(subform.repeat).toBe(true);
    expect(subform.components).toHaveLength(1);
    expect(subform.components?.[0].id).not.toBe(subform.id);
  });

  it('display components have no variable', () => {
    for (const type of ['heading', 'label', 'divider'] as const) {
      const created = createComponent(type, []);
      expect(created.variable).toBeUndefined();
      expect('variable' in created).toBe(false);
    }
  });
});

describe('builder: tree operations', () => {
  const base = [text('c1', 'a'), text('c2', 'b'), text('c3', 'c')];

  it('insertComponent inserts at position and clamps out-of-range index', () => {
    const inserted = insertComponent(base, text('c9', 'x'), 1);
    expect(inserted.map((c) => c.variable)).toEqual(['a', 'x', 'b', 'c']);
    expect(insertComponent(base, text('c9', 'x'), 99).at(-1)?.variable).toBe('x');
    expect(insertComponent(base, text('c9', 'x'), -5)[0].variable).toBe('x');
    expect(base).toHaveLength(3); // không mutate input
  });

  it('moveComponent moves to final position in both directions', () => {
    expect(moveComponent(base, 0, 2).map((c) => c.variable)).toEqual(['b', 'c', 'a']);
    expect(moveComponent(base, 2, 0).map((c) => c.variable)).toEqual(['c', 'a', 'b']);
    expect(moveComponent(base, 1, 1)).toBe(base);
    expect(moveComponent(base, 9, 0)).toBe(base);
    expect(moveComponent(base, 0, 99).map((c) => c.variable)).toEqual(['b', 'c', 'a']);
  });

  it('removeComponent and updateComponent (undefined deletes field)', () => {
    expect(removeComponent(base, 'c2').map((c) => c.variable)).toEqual(['a', 'c']);
    const withRequired = updateComponent(base, 'c1', { required: true });
    expect(withRequired[0].required).toBe(true);
    const cleared = updateComponent(withRequired, 'c1', { required: undefined });
    expect('required' in cleared[0]).toBe(false);
    expect(base[0].required).toBeUndefined();
  });

  it('duplicateComponent inserts copy after original with new id/variable', () => {
    const { components, duplicateId } = duplicateComponent(base, 'c2');
    expect(components.map((c) => c.variable)).toEqual(['a', 'b', 'bCopy', 'c']);
    expect(duplicateId).not.toBe('c2');
    expect(components[2].id).toBe(duplicateId);
    expect(duplicateComponent(base, 'missing').duplicateId).toBeNull();
  });

  it('duplicate subform reassigns child ids but keeps child variables', () => {
    const subform = createComponent('subform', base);
    const withSubform = [...base, subform];
    const { components } = duplicateComponent(withSubform, subform.id);
    const copy = components.at(-1);
    expect(copy?.variable).toBe('itemsCopy');
    expect(copy?.components?.[0].variable).toBe('name');
    expect(copy?.components?.[0].id).not.toBe(subform.components?.[0].id);
    const ids = components.flatMap((c) => [c.id, ...(c.components ?? []).map((k) => k.id)]);
    expect(new Set(ids).size).toBe(ids.length);
  });
});

describe('builder: localized text and simple conditions', () => {
  it('localizedValue/withLocalizedValue keep the other locale', () => {
    expect(localizedValue({ vi: 'Tên', en: 'Name' }, 'en')).toBe('Name');
    expect(localizedValue('Tên', 'en')).toBe('Tên');
    expect(withLocalizedValue({ vi: 'Tên', en: 'Name' }, 'vi', 'Họ tên'))
      .toEqual({ vi: 'Họ tên', en: 'Name' });
    expect(withLocalizedValue('Tên', 'en', 'Name')).toEqual({ vi: 'Tên', en: 'Name' });
  });

  it('parse/build simple condition round-trips with value coercion', () => {
    expect(parseSimpleCondition({ op: 'eq', variable: 'hasDebt', value: true }))
      .toEqual({ variable: 'hasDebt', op: 'eq', value: 'true' });
    expect(buildSimpleCondition({ variable: 'hasDebt', op: 'eq', value: 'true' }))
      .toEqual({ op: 'eq', variable: 'hasDebt', value: true });
    expect(buildSimpleCondition({ variable: 'amount', op: 'gt', value: '100000' }))
      .toEqual({ op: 'gt', variable: 'amount', value: 100000 });
    expect(buildSimpleCondition({ variable: 'channel', op: 'ne', value: 'online' }))
      .toEqual({ op: 'ne', variable: 'channel', value: 'online' });
    expect(buildSimpleCondition({ variable: 'applicant', op: 'notEmpty', value: 'x' }))
      .toEqual({ op: 'notEmpty', variable: 'applicant' });
  });

  it('complex conditions are not simple and stay detectable for preservation', () => {
    const complex = {
      op: 'and' as const,
      conditions: [{ op: 'eq' as const, variable: 'hasDebt', value: true }],
    };
    expect(parseSimpleCondition(complex)).toBeNull();
    expect(isComplexCondition(complex)).toBe(true);
    expect(isComplexCondition('amount > 1')).toBe(true);
    expect(isComplexCondition({ op: 'gte', variable: 'amount', value: 1 })).toBe(true);
    expect(isComplexCondition({ op: 'empty', variable: 'applicant' })).toBe(false);
    expect(isComplexCondition(undefined)).toBe(false);
  });
});

describe('builder: outcomes', () => {
  it('create/update/remove outcome, single primary', () => {
    const outcomes = [
      { value: 'approve', label: 'Approve', primary: true },
      { value: 'reject', label: 'Reject', ignoreValidation: true },
    ];
    const added = createOutcome(outcomes);
    expect(added.value).toBe('outcome3');
    const switched = updateOutcome(outcomes, 1, { primary: true });
    expect(switched[0].primary).toBeUndefined();
    expect(switched[1].primary).toBe(true);
    expect(removeOutcome(outcomes, 0)).toHaveLength(1);
  });
});

describe('adapter: display components', () => {
  const form: FormSchema = {
    key: 'demo',
    name: { vi: 'Demo', en: 'Demo' },
    components: [
      { id: 'c1', type: 'heading', label: { vi: 'Thông tin <b>chung</b>', en: 'General' } },
      { id: 'c2', type: 'label', label: { vi: 'Điền đầy đủ', en: 'Fill in all fields' } },
      { id: 'c3', type: 'divider', label: { vi: 'Chi tiết', en: 'Details' } },
      { id: 'c4', type: 'divider', label: '' },
      text('c5', 'applicant'),
    ],
    outcomes: [{ value: 'submit', label: 'Submit', primary: true }],
  };

  it('renders heading/label as tpl (escaped) and divider as amis divider', () => {
    const amis = formToAmis(form, 'vi') as {
      body: { body: Record<string, unknown>[] };
    };
    const [heading, label, divider, bareDivider, input] = amis.body.body;
    expect(heading).toMatchObject({
      type: 'tpl', tpl: '<h3>Thông tin &lt;b&gt;chung&lt;/b&gt;</h3>',
    });
    expect(label).toMatchObject({ type: 'tpl', tpl: '<p>Điền đầy đủ</p>' });
    expect(divider).toMatchObject({ type: 'divider', title: 'Chi tiết' });
    expect(bareDivider.type).toBe('divider');
    expect(bareDivider.title).toBeUndefined();
    for (const display of [heading, label, divider]) {
      expect(display.name).toBeUndefined();
      expect(display.required).toBeUndefined();
    }
    expect(input).toMatchObject({ type: 'input-text', name: 'applicant' });
  });

  it('display components do not enter submit variables', () => {
    expect(formVariables(form)).toEqual(['applicant']);
    expect(submitData(form, 'submit')).toEqual({
      outcome: 'submit',
      variables: { applicant: '${applicant}' },
    });
  });
});
