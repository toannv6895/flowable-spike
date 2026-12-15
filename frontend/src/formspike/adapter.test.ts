import { describe, expect, it } from 'vitest';
import { formToAmis } from './adapter';
import { conditionNodeToExpression, conditionToAmis } from './condition';
import { loanForm } from './schema';

describe('condition translator', () => {
  it('keeps raw string conditions', () => {
    expect(conditionToAmis('amount > 100000')).toBe('${amount > 100000}');
    expect(conditionToAmis(undefined)).toBeUndefined();
    expect(conditionToAmis('')).toBeUndefined();
  });

  it('translates comparison and empty checks', () => {
    expect(conditionNodeToExpression({ op: 'gt', variable: 'amount', value: 100000 }))
      .toBe('amount > 100000');
    expect(conditionNodeToExpression({ op: 'eq', variable: 'channel', value: 'online' }))
      .toBe("channel === 'online'");
    expect(conditionNodeToExpression({ op: 'empty', variable: 'applicant' }))
      .toBe("(applicant == null || applicant === '')");
    expect(conditionNodeToExpression({ op: 'notEmpty', variable: 'applicant' }))
      .toBe("(applicant != null && applicant !== '')");
  });

  it('translates nested and/or/not trees', () => {
    const expression = conditionNodeToExpression({
      op: 'and',
      conditions: [
        { op: 'eq', variable: 'hasDebt', value: true },
        {
          op: 'or',
          conditions: [
            { op: 'gt', variable: 'amount', value: 50000 },
            { op: 'not', condition: { op: 'empty', variable: 'collateral' } },
          ],
        },
      ],
    });
    expect(expression).toBe(
      "(hasDebt === true && (amount > 50000 || !(collateral == null || collateral === '')))",
    );
  });

  it('translates in and escapes string literals', () => {
    expect(conditionNodeToExpression({ op: 'in', variable: 'channel', values: ['branch', 'online'] }))
      .toBe("['branch', 'online'].includes(channel)");
    expect(conditionNodeToExpression({ op: 'eq', variable: 'name', value: "O'Brien" }))
      .toBe("name === 'O\\'Brien'");
  });

  it('rejects invalid variable names', () => {
    expect(() => conditionNodeToExpression({ op: 'eq', variable: 'a;evil()', value: 1 }))
      .toThrow(/Invalid variable name/);
  });
});

describe('form adapter', () => {
  const amis = formToAmis(loanForm) as {
    body: { body: Record<string, unknown>[]; actions: Record<string, unknown>[] };
  };

  it('maps core components and condition trees', () => {
    const byName = Object.fromEntries(amis.body.body.map((c) => [c.name, c]));
    expect(byName.applicant.type).toBe('input-text');
    expect(byName.disbursementDate.type).toBe('input-date');
    expect(byName.channel.type).toBe('radios');
    expect(byName.hasDebt.type).toBe('switch');
    expect(byName.confirmed.type).toBe('checkbox');
    expect(byName.document.type).toBe('input-file');
    expect(byName.approver.type).toBe('flw-user-picker');
    expect(byName.collateral.visibleOn).toBe('${amount > 100000}');
    expect(byName.debtDetails.visibleOn)
      .toBe('${(hasDebt === true && (applicant != null && applicant !== \'\'))}');
  });

  it('maps subform repeat to combo', () => {
    const guarantors = amis.body.body.find((c) => c.name === 'guarantors');
    expect(guarantors?.type).toBe('combo');
    expect(guarantors?.multiple).toBe(true);
    expect((guarantors?.items as unknown[]).length).toBe(2);
  });

  it('approve submits with validation, reject bypasses via ajax', () => {
    const [approve, reject] = amis.body.actions as {
      label: string;
      onEvent: { click: { actions: Record<string, unknown>[] } };
    }[];
    expect(approve.label).toBe('Approve');
    expect(approve.onEvent.click.actions.map((a) => a.actionType))
      .toEqual(['setValue', 'submit']);

    expect(reject.label).toBe('Reject');
    const rejectActions = reject.onEvent.click.actions;
    expect(rejectActions).toHaveLength(1);
    expect(rejectActions[0].actionType).toBe('ajax');
    const api = (rejectActions[0].args as { api: { data: Record<string, string> } }).api;
    expect(api.data.outcome).toBe('reject');
    expect(api.data.applicant).toBe('${applicant}');
    expect(api.data.amount).toBe('${amount}');
  });
});
