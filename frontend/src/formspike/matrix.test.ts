import { describe, expect, it } from 'vitest';
import {
  clampHeight, clampMaxRows, clampPollingSeconds, collectPayload,
  effectiveDatasource, formatDisplayValue, resolveDisplayText,
  safeHref, safeIframeSrc, safeImageSrc, serviceRequestBody,
} from './antdAdapter';
import {
  applyDefaultValues, componentActions, computeComputedValues,
  newSubformRow,
} from './actions';
import { duplicateComponent, collectVariables } from './builder';
import {
  errorsTouchFields, modalReopenKey, validateComponents,
  validationDependencies,
} from './validation';
import { normalizeUnifiedPageDefinition } from './normalize';
import { FormComponent, FormSchema } from './schema';

const schema = (components: FormComponent[]): FormSchema => ({
  key: 'm', name: 'M', outcomes: [], components,
});
const text = (id: string, variable: string, extra: Partial<FormComponent> = {}):
FormComponent => ({ id, type: 'text', label: variable, variable, ...extra });

describe('matrix runtime-3: subform container/nested payload', () => {
  const form = schema([
    {
      id: 'rows', type: 'subform', label: 'Rows', variable: 'rows',
      repeat: true,
      components: [
        {
          id: 'p', type: 'panel', label: 'P',
          components: [text('inner', 'inner', { required: true })],
        },
        {
          id: 'lines', type: 'subform', label: 'Lines', variable: 'lines',
          repeat: true,
          components: [
            { id: 'qty', type: 'number', label: 'Qty', variable: 'qty' },
          ],
        },
      ],
    },
  ]);

  it('payload keeps panel child and nested subform rows per row', () => {
    const payload = collectPayload(form, {
      rows: [
        { inner: 'HELLO', lines: [{ qty: 2 }, { qty: 3 }], junk: 1 },
        { inner: 'B', lines: [{ qty: 5 }] },
      ],
      inner: 'outer must not leak',
    });
    expect(payload.rows).toEqual([
      { inner: 'HELLO', lines: [{ qty: 2 }, { qty: 3 }] },
      { inner: 'B', lines: [{ qty: 5 }] },
    ]);
  });

  it('default/computed of subform children apply per row', () => {
    const components: FormComponent[] = [{
      id: 'rows', type: 'subform', label: 'Rows', variable: 'rows',
      repeat: true,
      components: [
        { id: 'qty', type: 'number', label: 'Qty', variable: 'qty', defaultValue: 1 },
        { id: 'price', type: 'number', label: 'Price', variable: 'price', defaultValue: 10 },
        {
          id: 'total', type: 'number', label: 'Total', variable: 'total',
          computed: 'qty * price',
        },
        {
          id: 'p', type: 'panel', label: 'P',
          components: [text('note', 'note', { defaultValue: 'n/a' })],
        },
      ],
    }];
    const withDefaults = applyDefaultValues(components, { rows: [{}, { qty: 3 }] });
    expect(withDefaults.rows).toEqual([
      { qty: 1, price: 10, note: 'n/a' },
      { qty: 3, price: 10, note: 'n/a' },
    ]);
    const diff = computeComputedValues(components, withDefaults);
    expect(diff.rows).toEqual([
      { qty: 1, price: 10, note: 'n/a', total: 10 },
      { qty: 3, price: 10, note: 'n/a', total: 30 },
    ]);
    expect(newSubformRow(components[0], {})).toEqual({
      qty: 1, price: 10, note: 'n/a', total: 10,
    });
  });
});

describe('matrix runtime-5: computed division by zero / empty is null', () => {
  const components: FormComponent[] = [
    { id: 'a', type: 'number', label: 'A', variable: 'a' },
    { id: 'b', type: 'number', label: 'B', variable: 'b' },
    { id: 'ratio', type: 'number', label: 'Ratio', variable: 'ratio', computed: 'a / b' },
    { id: 'total', type: 'number', label: 'Total', variable: 'total', computed: 'a + b' },
  ];
  it('a/b with b=0 -> null, total still computed', () => {
    expect(computeComputedValues(components, { a: 2, b: 0 }))
      .toEqual({ ratio: null, total: 2 });
  });
  it('empty inputs -> ratio null (not an error), total 0', () => {
    expect(computeComputedValues(components, {}))
      .toEqual({ ratio: null, total: 0 });
  });
  it('previous value is cleared to null when divisor becomes 0', () => {
    expect(computeComputedValues(components, { a: 2, b: 0, ratio: 5, total: 2 }))
      .toEqual({ ratio: null });
  });
});

describe('matrix runtime-8/13 + ui-2/ui-3: validation', () => {
  it('required subform empty is blocked client-side', () => {
    const components: FormComponent[] = [{
      id: 'rows', type: 'subform', label: 'Rows', variable: 'rows',
      repeat: true, required: true, components: [text('n', 'name')],
    }];
    expect(validateComponents(components, { rows: [] }, 'en')).toHaveLength(1);
    expect(validateComponents(components, {}, 'en')).toHaveLength(1);
    expect(validateComponents(components, { rows: [{ name: 'x' }] }, 'en'))
      .toHaveLength(0);
  });

  it('disabled container suppresses required inside; payload keeps value', () => {
    const components: FormComponent[] = [{
      id: 'p', type: 'panel', label: 'P', disabled: true,
      components: [text('a', 'a', { required: true })],
    }];
    expect(validateComponents(components, {}, 'en')).toHaveLength(0);
    expect(collectPayload(schema(components), { a: 'x' })).toEqual({ a: 'x' });
  });

  it('hidden section: no validation, no payload; disabled section: no required', () => {
    const components: FormComponent[] = [{
      id: 't', type: 'tabs', label: 'T',
      tabs: [
        {
          label: 'Hidden', visibleWhen: 'flag == true',
          components: [text('a', 'a', { required: true })],
        },
        {
          label: 'Off', enabledWhen: 'flag == true',
          components: [text('b', 'b', { required: true })],
        },
      ],
    }];
    expect(validateComponents(components, { flag: false }, 'en')).toHaveLength(0);
    expect(collectPayload(schema(components), { flag: false, a: 'x', b: 'y' }))
      .toEqual({ b: 'y' });
    expect(validateComponents(components, { flag: true }, 'en')).toHaveLength(2);
  });

  it('cross-field validation dependencies are extracted', () => {
    const end = text('end', 'end', {
      validations: [{ type: 'custom', condition: 'value >= start' }],
    });
    expect(validationDependencies(end)).toEqual(['start']);
    const dep = text('x', 'x', {
      requiredWhen: { op: 'eq', variable: 'kind', value: 'a' },
    });
    expect(validationDependencies(dep)).toEqual(['kind']);
  });
});

describe('matrix ui-1: duplicate container renames child variables', () => {
  it.each(['panel', 'modal'] as const)('%s duplicate is unique', (type) => {
    const components: FormComponent[] = [{
      id: 'c1', type, label: 'C',
      components: [text('f1', 'panelField')],
    }];
    const { components: next } = duplicateComponent(components, 'c1');
    const vars = collectVariables(next);
    expect(new Set(vars).size).toBe(vars.length);
    expect(vars).toContain('panelFieldCopy');
  });

  it('tabs/wizard/accordion duplicate renames section children', () => {
    const tabs: FormComponent[] = [{
      id: 't', type: 'tabs', label: 'T',
      tabs: [{ label: 'A', components: [text('f', 'tabField')] }],
    }];
    const { components: next } = duplicateComponent(tabs, 't');
    expect(collectVariables(next)).toEqual(['tabField', 'tabFieldCopy']);
  });

  it('duplicated subform renames itself but keeps row child names', () => {
    const components: FormComponent[] = [{
      id: 's', type: 'subform', label: 'S', variable: 'rows', repeat: true,
      components: [text('f', 'name')],
    }];
    const { components: next } = duplicateComponent(components, 's');
    expect(collectVariables(next)).toEqual(['rows', 'rowsCopy']);
    expect(next[1].components?.[0].variable).toBe('name');
  });
});

describe('matrix ui-3: normalize keeps section conditions', () => {
  it('unified page sections keep visibleWhen/enabledWhen/disabled', () => {
    const page = normalizeUnifiedPageDefinition({
      key: 'p', name: 'P', modelType: 'page',
      components: [{
        id: 't', type: 'tabs', label: 'T',
        tabs: [{
          label: 'A', visibleWhen: 'flag == true',
          enabledWhen: 'flag == true', disabled: true,
          components: [{ id: 'a', type: 'text', label: 'A', variable: 'a' }],
        }],
      }],
    }, 'p');
    const tab = page?.components[0].tabs?.[0];
    expect(tab?.visibleWhen).toBe('flag == true');
    expect(tab?.enabledWhen).toBe('flag == true');
    expect(tab?.disabled).toBe(true);
  });
});

describe('matrix adv-2/3/7/12/15 + ui-11/12 helpers', () => {
  it('linkTemplate hrefs go through safeHref', () => {
    expect(safeHref('data:text/html,<script>1</script>', {})).toBeNull();
    expect(safeHref('//evil.example/{id}', { id: 1 })).toBeNull();
    expect(safeHref('javascript:alert(1)', {})).toBeNull();
    expect(safeHref('#/work/{id}', { id: 'a b' })).toBe('#/work/a%20b');
    expect(safeHref('https://example.com/{id}', { id: 2 }))
      .toBe('https://example.com/2');
  });

  it('iframe: https + safe relative only', () => {
    expect(safeIframeSrc('https://example.com/embed')).toBeTruthy();
    expect(safeIframeSrc('/embed/x')).toBe('/embed/x');
    expect(safeIframeSrc('embed/x')).toBe('embed/x');
    expect(safeIframeSrc('http://example.com/embed')).toBeNull();
    expect(safeIframeSrc('//evil.example/x')).toBeNull();
    expect(safeIframeSrc('javascript:alert(1)')).toBeNull();
    expect(safeIframeSrc('data:text/html,x')).toBeNull();
  });

  it('bare service keys run (button action + table datasource)', () => {
    const button: FormComponent = {
      id: 'b', type: 'serviceButton', label: 'B',
      serviceKey: 'svc', operationKey: 'op',
    };
    expect(componentActions(button)).toEqual([{
      kind: 'service', serviceKey: 'svc', operationKey: 'op',
      parameters: undefined, responseMapping: undefined,
    }]);
    expect(serviceRequestBody(button)?.serviceKey).toBe('svc');
    const table: FormComponent = {
      id: 't', type: 'serviceModelTable', label: 'T',
      serviceKey: 'svc', operationKey: 'op',
    };
    expect(effectiveDatasource(table)).toMatchObject({
      type: 'serviceRegistry', serviceKey: 'svc', operationKey: 'op',
    });
  });

  it('polling/height/maxRows are clamped', () => {
    expect(clampPollingSeconds(0.001)).toBe(5);
    expect(clampPollingSeconds(0)).toBeUndefined();
    expect(clampPollingSeconds(99999)).toBe(3600);
    expect(clampHeight(1e9, 400)).toBe(1200);
    expect(clampHeight(undefined, 400)).toBe(400);
    expect(clampMaxRows(100000, 10)).toBe(200);
    expect(clampMaxRows(0, 10)).toBe(10);
  });

  it('display values never render [object Object]; {{}} resolves', () => {
    expect(formatDisplayValue({ a: 1, b: 'x' })).toBe('a: 1 · b: x');
    expect(formatDisplayValue([1, 'x'])).toBe('1, x');
    expect(resolveDisplayText('Hi {{name}} {{obj}}', {
      name: 'An', obj: { a: 1 },
    })).toBe('Hi An a: 1');
  });

  it('gallery image srcs: relative allowed, dangerous rejected', () => {
    expect(safeImageSrc('/img/a.png')).toBe('/img/a.png');
    expect(safeImageSrc('img/a.png')).toBe('img/a.png');
    expect(safeImageSrc('data:image/png;base64,xx')).toBeTruthy();
    expect(safeImageSrc('javascript:alert(1)')).toBeNull();
    expect(safeImageSrc('//evil.example/a.png')).toBeNull();
  });
});

describe('matrix ui-4 carry-over: modal reopen on repeated submit error', () => {
  it('same error on a new submit attempt changes the reopen key', () => {
    const errors = [{ name: 'modalNote' }];
    // Lần nộp 1 mở modal; người dùng đóng; nộp lại cùng lỗi (attempt 2)
    // phải cho chữ ký khác để effect mở lại — lỗi cũ chỉ theo tên trường
    // giữ nguyên chữ ký nên modal không mở lại (live FAIL 2026-12-22).
    expect(modalReopenKey(errors, 1)).not.toBe(modalReopenKey(errors, 2));
    expect(modalReopenKey(errors, 2)).toBe(modalReopenKey(errors, 2));
  });

  it('errors touch modal fields incl. nested subform paths only', () => {
    expect(errorsTouchFields([{ name: 'modalNote' }], ['modalNote'])).toBe(true);
    expect(errorsTouchFields([{ name: 'rows.0.note' }], ['rows'])).toBe(true);
    expect(errorsTouchFields([{ name: 'other' }], ['modalNote'])).toBe(false);
    expect(errorsTouchFields([], ['modalNote'])).toBe(false);
  });
});
