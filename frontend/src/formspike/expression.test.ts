import { describe, expect, it } from 'vitest';
import {
  applyResponseMapping, evaluateCondition, evaluateExpression,
  expressionVariables, isValidExpression, parseAssignments,
  readResponsePath, resolveTemplateValue,
} from './expression';

describe('evaluateExpression', () => {
  const scope = {
    amount: 100, qty: 3, name: 'Loan', channel: 'web', hasDebt: true,
    $temp: { type: 'sla', amount: 5 },
    $currentUser: { id: 'alice', groups: ['admin'] },
    $route: { appUrl: 'loan', pageUrl: 'list' },
  };

  it('arithmetic, precedence, parentheses', () => {
    expect(evaluateExpression('amount * qty + 10', scope)).toBe(310);
    expect(evaluateExpression('(amount + 10) * qty', scope)).toBe(330);
    expect(evaluateExpression('-amount / 4', scope)).toBe(-25);
    expect(evaluateExpression('amount % 30', scope)).toBe(10);
    expect(evaluateExpression('amount / 0', scope)).toBeNull();
  });

  it('string concat and literals', () => {
    expect(evaluateExpression("name + '-' + channel", scope)).toBe('Loan-web');
    expect(evaluateExpression("'a' + 1", scope)).toBe('a1');
    expect(evaluateExpression('true', scope)).toBe(true);
    expect(evaluateExpression('null', scope)).toBeNull();
  });

  it('comparison, logic, ternary', () => {
    expect(evaluateExpression('amount > 50 && hasDebt', scope)).toBe(true);
    expect(evaluateExpression("channel == 'web' || amount < 1", scope)).toBe(true);
    expect(evaluateExpression('!hasDebt', scope)).toBe(false);
    expect(evaluateExpression("amount >= 100 ? 'big' : 'small'", scope)).toBe('big');
    expect(evaluateExpression("channel === 'web'", scope)).toBe(true);
    expect(evaluateExpression("channel !== 'branch'", scope)).toBe(true);
    expect(evaluateExpression('missing == null', scope)).toBe(true);
  });

  it('scoped paths $temp/$currentUser/$route', () => {
    expect(evaluateExpression('$temp.type', scope)).toBe('sla');
    expect(evaluateExpression('$currentUser.id', scope)).toBe('alice');
    expect(evaluateExpression('$route.pageUrl', scope)).toBe('list');
    expect(evaluateExpression('$temp.missing.deep', scope)).toBeUndefined();
  });

  it('functions', () => {
    expect(evaluateExpression('len(name)', scope)).toBe(4);
    expect(evaluateExpression('upper(name)', scope)).toBe('LOAN');
    expect(evaluateExpression("lower('ABC')", scope)).toBe('abc');
    expect(evaluateExpression("coalesce(missing, '', 'x')", scope)).toBe('x');
    expect(evaluateExpression('round(1.2345, 2)', scope)).toBe(1.23);
    expect(evaluateExpression('abs(-5)', scope)).toBe(5);
    expect(evaluateExpression('min(amount, 50, qty)', scope)).toBe(3);
    expect(evaluateExpression('max(amount, 50)', scope)).toBe(100);
  });

  it('blocks hostile expressions', () => {
    const hostile = [
      'amount.constructor', 'x.__proto__', 'a.prototype.polluted',
      'alert(1)', 'eval("1")', 'amount; qty', 'amount = 1',
      'amount[0]', 'amount()', '`x`', 'amount => amount',
      'new Date()', 'this.amount', 'amount?.qty', 'a,b',
      'amount +', '((amount)', "'unterminated", '',
      '('.repeat(60) + '1' + ')'.repeat(60),
      '1' + '+1'.repeat(600),
    ];
    for (const expr of hostile) {
      expect(isValidExpression(expr), expr).toBe(false);
      expect(() => evaluateExpression(expr, scope), expr).toThrow();
    }
  });

  it('does not read inherited properties', () => {
    expect(evaluateExpression('toString', scope)).toBeUndefined();
    expect(evaluateExpression('$currentUser.toString', scope)).toBeUndefined();
  });

  it('expressionVariables', () => {
    expect(expressionVariables('amount * qty + $temp.rate').sort())
      .toEqual(['amount', 'qty', 'temp']);
    expect(expressionVariables('alert(1)')).toEqual([]);
  });
});

describe('resolveTemplateValue', () => {
  const scope = { amount: 100, name: 'Loan', ok: true };
  it('single {{expr}} keeps type', () => {
    expect(resolveTemplateValue('{{amount * 2}}', scope)).toBe(200);
    expect(resolveTemplateValue('{{ok}}', scope)).toBe(true);
    expect(resolveTemplateValue('{{name}}', scope)).toBe('Loan');
  });
  it('mixed text becomes string', () => {
    expect(resolveTemplateValue('Hi {{name}} {{amount + 1}}', scope))
      .toBe('Hi Loan 101');
  });
  it('non-string and plain string unchanged', () => {
    expect(resolveTemplateValue(42, scope)).toBe(42);
    expect(resolveTemplateValue('plain', scope)).toBe('plain');
    expect(resolveTemplateValue(true, scope)).toBe(true);
  });
});

describe('parseAssignments', () => {
  it('literal assignments (legacy)', () => {
    expect(parseAssignments("status = 'done'; amount = 100; ok = true", {}))
      .toEqual({ status: 'done', amount: 100, ok: true });
  });
  it('expression assignments reading other variables', () => {
    expect(parseAssignments('total = amount * qty; label = name + total',
      { amount: 10, qty: 2, name: 'x' }))
      .toEqual({ total: 20, label: 'x20' });
    expect(parseAssignments('$temp.total = amount + 1', { amount: 1 }))
      .toEqual({ total: 2 });
  });
  it('rejects hostile / invalid scripts', () => {
    expect(parseAssignments('alert(1)', {})).toBeNull();
    expect(parseAssignments('x = y.constructor', { y: {} })).toBeNull();
    expect(parseAssignments('__proto__ = 1', {})).toBeNull();
    expect(parseAssignments('x == 1', {})).toBeNull();
    expect(parseAssignments('', {})).toBeNull();
    expect(parseAssignments(undefined, {})).toBeNull();
  });
});

describe('response path / mapping', () => {
  const response = { id: 'i1', data: { items: [{ name: 'first' }] } };
  it('reads safe paths', () => {
    expect(readResponsePath(response, 'id')).toBe('i1');
    expect(readResponsePath(response, 'data.items[0].name')).toBe('first');
    expect(readResponsePath(response, 'data.missing')).toBeUndefined();
    expect(readResponsePath(response, '__proto__.x')).toBeUndefined();
    expect(readResponsePath(response, 'data..items')).toBeUndefined();
    expect(readResponsePath(response, 'data.items[x]')).toBeUndefined();
  });
  it('applies mapping, skips invalid targets', () => {
    expect(applyResponseMapping(
      { createdId: 'id', firstName: 'data.items[0].name', bad: 'nope.x' },
      response))
      .toEqual({ createdId: 'i1', firstName: 'first' });
    expect(applyResponseMapping({ '$temp.createdId': 'id' }, response))
      .toEqual({ createdId: 'i1' });
    expect(applyResponseMapping(undefined, response)).toEqual({});
  });
});

describe('evaluateCondition', () => {
  it('condition tree and legacy strings still work', () => {
    expect(evaluateCondition(
      { op: 'gt', variable: 'amount', value: 50 }, { amount: 100 })).toBe(true);
    expect(evaluateCondition("$temp.slaType === 'x'", { slaType: 'y' }))
      .toBe(false);
    expect(evaluateCondition('flw.isNotEmpty(applicant)', { applicant: 'A' }))
      .toBe(true);
    expect(evaluateCondition('hasDebt', { hasDebt: true })).toBe(true);
  });
  it('R100 nested AND/OR/NOT/in/empty and wrong-type edges', () => {
    const nested = { op: 'and' as const, conditions: [
      { op: 'or' as const, conditions: [
        { op: 'eq' as const, variable: 'channel', value: 'web' },
        { op: 'in' as const, variable: 'branch', values: ['HN', 'DN'] },
      ] },
      { op: 'not' as const, condition:
        { op: 'empty' as const, variable: 'applicant' } },
      { op: 'gte' as const, variable: 'amount', value: 100 },
    ] };
    expect(evaluateCondition(nested,
      { channel: 'phone', branch: 'DN', applicant: 'A', amount: 100 }))
      .toBe(true);
    expect(evaluateCondition(nested,
      { channel: 'phone', branch: 'SG', applicant: 'A', amount: 100 }))
      .toBe(false);
    expect(evaluateCondition(nested,
      { channel: 'web', applicant: '', amount: 100 })).toBe(false);
    // Rỗng/thiếu biến: empty đúng, so sánh số sai kiểu không đoán true.
    expect(evaluateCondition(
      { op: 'empty', variable: 'missing' }, {})).toBe(true);
    expect(evaluateCondition(
      { op: 'gt', variable: 'amount', value: 50 },
      { amount: 'không-phải-số' })).toBe(false);
    expect(evaluateCondition(
      { op: 'eq', variable: 'amount', value: 50 },
      { amount: null })).toBe(false);
    expect(evaluateCondition(undefined, {}, true)).toBe(true);
    expect(evaluateCondition('', {}, false)).toBe(false);
  });
  it('full safe expression strings', () => {
    expect(evaluateCondition("amount > 50 && channel == 'web'",
      { amount: 100, channel: 'web' })).toBe(true);
    expect(evaluateCondition('alert(1)', {}, true)).toBe(true);
    expect(evaluateCondition('alert(1)', {}, false)).toBe(false);
  });
});
