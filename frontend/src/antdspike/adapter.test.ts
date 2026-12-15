import { describe, expect, it } from 'vitest';
import { conditionVariables, evaluateCondition, normalizeSubmitValues, schemaToColumns } from './adapter';
import { loanForm } from '../formspike/schema';

const ctx = {
  identity: { tenant: 'default', user: 'olivia', groups: 'access-forms' },
  locale: 'vi' as const,
};

describe('antd adapter condition evaluator', () => {
  it('evaluates gt + and/notEmpty như semantics server', () => {
    expect(evaluateCondition({ op: 'gt', variable: 'amount', value: 100000 }, { amount: 150000 })).toBe(true);
    expect(evaluateCondition({ op: 'gt', variable: 'amount', value: 100000 }, { amount: 5 })).toBe(false);
    const cond = { op: 'and' as const, conditions: [
      { op: 'eq' as const, variable: 'hasDebt', value: true },
      { op: 'notEmpty' as const, variable: 'applicant' },
    ] };
    expect(evaluateCondition(cond, { hasDebt: true, applicant: 'A' })).toBe(true);
    expect(evaluateCondition(cond, { hasDebt: true, applicant: '' })).toBe(false);
    expect(conditionVariables(cond).sort()).toEqual(['applicant', 'hasDebt']);
  });

  it('flw.isEmpty / currentUser', () => {
    expect(evaluateCondition('flw.isEmpty(collateral)', {})).toBe(true);
    expect(evaluateCondition('flw.isNotEmpty(collateral)', { collateral: 'x' })).toBe(true);
  });
});

describe('antd adapter columns', () => {
  it('loan form: span 6 -> colProps, collateral dependency, subform formList', () => {
    const columns = schemaToColumns(loanForm, ctx);
    const applicant = columns.find((c) => c.dataIndex === 'applicant');
    expect(applicant?.colProps?.span).toBe(6);
    const dependency = columns.filter((c) => c.valueType === 'dependency');
    expect(dependency.length).toBeGreaterThanOrEqual(2); // debtDetails + collateral
    const collateralCols = (dependency[dependency.length - 1].columns as (v: object) => unknown[])({ amount: 200000 });
    expect(collateralCols).toHaveLength(1);
    const hiddenCols = (dependency[dependency.length - 1].columns as (v: object) => unknown[])({ amount: 10 });
    expect(hiddenCols).toHaveLength(0);
    const subform = columns.find((c) => c.dataIndex === 'guarantors');
    expect(subform?.valueType).toBe('formList');
  });

  it('normalizeSubmitValues: dayjs-like -> YYYY-MM-DD, file -> metadata', () => {
    const values = normalizeSubmitValues(loanForm, {
      applicant: 'A',
      disbursementDate: { format: (f: string) => (f === 'YYYY-MM-DD' ? '2026-12-20' : f) },
      document: [{ response: { fileId: 'f1', name: 'a.pdf' } }],
    });
    expect(values.disbursementDate).toBe('2026-12-20');
    expect(values.document).toEqual({ fileId: 'f1', name: 'a.pdf' });
  });
});
