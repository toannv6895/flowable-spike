import { describe, expect, it } from 'vitest';
import {
  ALL_COMPONENT_TYPES, collectPayload, fieldNames, formVariables,
  isDisabled, isRequired, isVisible, normalizeDatasource, pageSortsParam,
  parseFormDefinition, parseScriptAction,
} from './antdAdapter';
import { FormSchema, loanForm } from './schema';
import { classifySubmitUrl } from './env';

describe('antd adapter: payload', () => {
  it('collects bound visible variables, drops display/ignored/hidden-by-condition', () => {
    const payload = collectPayload(loanForm, {
      applicant: 'An', amount: 50000, loanType: 'retail',
      collateral: 'should drop (hidden)', confirmed: true,
      guarantors: [{ name: 'Bình', guaranteedAmount: 1000, extra: 'x' }],
      unknown: 'drop',
    });
    expect(payload.applicant).toBe('An');
    expect(payload.collateral).toBeUndefined();
    expect(payload.unknown).toBeUndefined();
    expect(payload.guarantors).toEqual([
      { name: 'Bình', guaranteedAmount: 1000 },
    ]);
  });

  it('keeps collateral when amount > 100000 (condition tree)', () => {
    const payload = collectPayload(loanForm, {
      applicant: 'An', amount: 200000, collateral: 'Nhà',
    });
    expect(payload.collateral).toBe('Nhà');
  });

  it('flat containers (tabs/wizard/accordion/modal/panel) contribute variables', () => {
    const form: FormSchema = {
      key: 'x', name: 'X', outcomes: [],
      components: [
        { id: 't', type: 'tabs', label: 'T', tabs: [
          { label: 'A', components: [
            { id: 'a', type: 'text', label: 'A', variable: 'a' }] }] },
        { id: 'w', type: 'wizard', label: 'W', steps: [
          { label: 'S', components: [
            { id: 'b', type: 'text', label: 'B', variable: 'b' }] }] },
        { id: 'm', type: 'modal', label: 'M', components: [
          { id: 'c', type: 'text', label: 'C', variable: 'c',
            ignored: true }] },
      ],
    };
    expect(formVariables(form)).toEqual(['a', 'b']);
    expect(collectPayload(form, { a: 1, b: 2, c: 3 })).toEqual({ a: 1, b: 2 });
    expect(fieldNames(form.components, {})).toEqual(['a', 'b', 'c']);
  });
});

describe('antd adapter: condition semantics', () => {
  const collateral = loanForm.components.find((c) => c.variable === 'collateral')!;
  it('visibleWhen/requiredWhen follow amount', () => {
    expect(isVisible(collateral, { amount: 10 })).toBe(false);
    expect(isVisible(collateral, { amount: 200000 })).toBe(true);
    expect(isRequired(collateral, { amount: 200000 })).toBe(true);
    expect(isRequired(collateral, { amount: 10 })).toBe(false);
  });
  it('enabledWhen/disabled/ignored', () => {
    const c = {
      id: 'x', type: 'text' as const, label: 'X', variable: 'x',
      enabledWhen: { op: 'eq' as const, variable: 'flag', value: true },
    };
    expect(isDisabled(c, { flag: false })).toBe(true);
    expect(isDisabled(c, { flag: true })).toBe(false);
    expect(isRequired({ ...c, required: true, ignored: true }, {})).toBe(false);
  });
});

describe('antd adapter: misc', () => {
  it('covers 45 component types (44 palette + hidden)', () => {
    expect(ALL_COMPONENT_TYPES).toHaveLength(45);
    expect(new Set(ALL_COMPONENT_TYPES).size).toBe(45);
  });
  it('parseScriptAction only literal assignments', () => {
    expect(parseScriptAction("status = 'done'; amount = 100; ok = true"))
      .toEqual({ status: 'done', amount: 100, ok: true });
    expect(parseScriptAction('alert(1)')).toBeNull();
    expect(parseScriptAction('x = y + 1')).toBeNull();
  });
  it('normalizeDatasource legacy kind', () => {
    expect(normalizeDatasource({ kind: 'masterData', collectionKey: 'k' }))
      .toEqual({ type: 'masterData', collectionKey: 'k' });
  });
  it('pageSortsParam drops bad fields', () => {
    expect(pageSortsParam([
      { field: 'name', direction: 'asc' },
      { field: 'bad-field', direction: 'desc' },
    ])).toBe('name:asc');
    expect(pageSortsParam(undefined)).toBe('');
  });
  it('parseFormDefinition validates shape', () => {
    expect(parseFormDefinition('{"key":"a","components":[]}').schema?.key).toBe('a');
    expect(parseFormDefinition('{"components":[]}').error).toBeTruthy();
  });
  it('classifySubmitUrl', () => {
    expect(classifySubmitUrl('/api/forms/loan/submit')).toBe('form');
    expect(classifySubmitUrl('/api/forms/tasks/t1/submit')).toBe('task');
    expect(classifySubmitUrl('/api/forms/start/p/submit')).toBe('start');
    expect(classifySubmitUrl('/api/forms/case-instances/c1/submit')).toBe('caseScope');
    expect(classifySubmitUrl('/api/pages/x/data')).toBeNull();
  });
});
