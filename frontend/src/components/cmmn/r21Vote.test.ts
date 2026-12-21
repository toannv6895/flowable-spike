import { describe, expect, it } from 'vitest';
import { standardEventsFor } from './model';
import { problemText } from './problemText';

describe('cmmn r21 vote fixes', () => {
  it('listener/milestone only offer occur', () => {
    expect(standardEventsFor('userEventListener')).toEqual(['occur']);
    expect(standardEventsFor('timerEvent')).toEqual(['occur']);
    expect(standardEventsFor('milestone')).toEqual(['occur']);
    expect(standardEventsFor('humanTask')).toContain('complete');
    expect(standardEventsFor('humanTask')).not.toContain('occur');
  });

  it('new validate problems render as plain language, no code', () => {
    for (const [id, message] of [
      ['CMMN_SENTRY_EVENT_INVALID',
        "Sentry 'sB' waits for 'complete' from 'evt1'"],
      ['CMMN_APPLICABILITY_RULE_UNSUPPORTED',
        "Node 'extraTask' applicability rule '${checkAmount(amount)}'"],
      ['CMMN_SECURITY_POLICY_NOT_FOUND',
        "Case security policy 'army-no-such-policy' is not defined"],
    ] as const) {
      const text = problemText({ id, severity: 'error', message });
      expect(text).not.toContain(id);
      expect(text.length).toBeGreaterThan(10);
    }
  });
});
