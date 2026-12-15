import { describe, expect, it } from 'vitest';
import { conditionToSurvey, formToSurvey } from './adapter';
import { FormSchema } from '../formspike/schema';

describe('survey adapter', () => {
  it('dịch condition tree sang DSL', () => {
    expect(conditionToSurvey({ op: 'gt', variable: 'amount', value: 100000 }))
      .toBe('{amount} > 100000');
    expect(conditionToSurvey({ op: 'and', conditions: [
      { op: 'eq', variable: 'hasDebt', value: true },
      { op: 'notEmpty', variable: 'applicant' }] }))
      .toBe('({hasDebt} = true and {applicant} notempty)');
    expect(conditionToSurvey({ op: 'in', variable: 'channel', values: ['a', 'b'] }))
      .toBe("{channel} anyof ['a', 'b']");
  });
  it('span -> width + startWithNewLine, subform -> paneldynamic', () => {
    const schema: FormSchema = { key: 'k', name: 'K', outcomes: [], components: [
      { id: 'a', type: 'text', variable: 'a', label: 'A', span: 6 },
      { id: 'b', type: 'number', variable: 'b', label: 'B', span: 6 },
      { id: 'g', type: 'subform', variable: 'guarantors', label: 'G', repeat: true,
        components: [{ id: 'n', type: 'text', variable: 'name', label: 'N' }] },
    ] };
    const json = formToSurvey(schema, 'vi') as { pages: { elements: Record<string, unknown>[] }[] };
    const els = json.pages[0].elements;
    expect(els[0]).toMatchObject({ width: '50%', startWithNewLine: true });
    expect(els[1]).toMatchObject({ width: '50%', startWithNewLine: false });
    expect(els[2].type).toBe('paneldynamic');
  });
});
