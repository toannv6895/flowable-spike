import { describe, expect, it } from 'vitest';
import { isValidCondition, isValidExpression } from './expression';

describe('sentry condition syntax', () => {
  it('rejects malformed expressions that used to pass validate', () => {
    expect(isValidCondition('${approved &&}')).toBe(false);
    expect(isValidCondition('${amount >>> }')).toBe(false);
    expect(isValidCondition('${approved & amount}')).toBe(false);
    expect(isValidCondition('${approved')).toBe(false);
    expect(isValidCondition('${}')).toBe(false);
    expect(isValidCondition('${amount >}')).toBe(false);
    // Text outside the wrapper is not part of the expression.
    expect(isValidCondition('${approved} xyz')).toBe(false);
    expect(isValidCondition('xyz ${approved}')).toBe(false);
    expect(isValidCondition('${approved} ${amount}')).toBe(false);
  });

  it('accepts ternary branches and strings containing }', () => {
    expect(isValidCondition('${approved ? true : false}')).toBe(true);
    expect(isValidCondition('${a ? b : c}')).toBe(true);
    expect(isValidCondition('${a ? b:c}')).toBe(true);
    expect(isValidCondition("${status == '}'}")).toBe(true);
    expect(isValidCondition('${status == "}"}')).toBe(true);
  });

  it('accepts valid EL', () => {
    expect(isValidCondition('${approved}')).toBe(true);
    expect(isValidCondition('${approved && amount > 1000}')).toBe(true);
    expect(isValidCondition("${status == 'open' || not empty items}"))
      .toBe(true);
    expect(isValidCondition('${cmmn:isStageCompletable()}')).toBe(true);
    expect(isValidCondition('${order.total >= 100 ? true : false}'))
      .toBe(true);
    expect(isValidCondition('approved')).toBe(true);
    expect(isValidExpression('a.b.c() == 1')).toBe(true);
  });
});
