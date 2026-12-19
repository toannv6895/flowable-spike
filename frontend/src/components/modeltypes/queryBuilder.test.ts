import { describe, expect, it } from 'vitest';
import {
  builderToTemplateFilter, templateFilterToBuilder,
} from './queryBuilder';

describe('query builder round-trip', () => {
  it('conditions -> templateFilter -> conditions', () => {
    const builder = {
      match: 'all' as const,
      conditions: [
        { field: 'businessStatus', operator: 'eq' as const, value: 'OPEN' },
        { field: 'variables.amount', operator: 'gte' as const, value: '100' },
        { field: 'name', operator: 'contains' as const, value: 'loan' },
        { field: 'endTime', operator: 'notExists' as const },
        { field: 'state', operator: 'in' as const, value: 'a, b' },
      ],
    };
    const template = builderToTemplateFilter(builder);
    expect(JSON.parse(template).bool.must).toHaveLength(5);
    expect(templateFilterToBuilder(template)).toEqual(builder);
  });

  it('parameter condition renders a guarded clause', () => {
    const template = builderToTemplateFilter({
      match: 'all',
      conditions: [{
        field: 'businessStatus', operator: 'eq', parameter: 'status',
      }],
    });
    expect(template).toContain('<#if status?has_content>');
    expect(template).toContain('${status?json_string}');
    // Guarded templates are custom for the parser (builder state in
    // content.builder is the round-trip source).
    expect(templateFilterToBuilder(template)).toBeNull();
  });

  it('any-match and negate survive', () => {
    const template = builderToTemplateFilter({
      match: 'any',
      conditions: [
        { field: 'assignee', operator: 'eq', value: 'olivia' },
        { field: 'owner', operator: 'eq', value: 'bob', negate: true },
      ],
    });
    const parsed = templateFilterToBuilder(template);
    expect(parsed?.match).toBe('any');
    // Negated eq parses back as neq (same semantics).
    expect(parsed?.conditions[1].operator).toBe('neq');
  });

  it('empty builder is match_all; garbage is custom', () => {
    expect(builderToTemplateFilter({ match: 'all', conditions: [] }))
      .toContain('match_all');
    expect(templateFilterToBuilder('not json')).toBeNull();
    expect(templateFilterToBuilder('{"bool":{"must":[{"nested":{}}]}}'))
      .toBeNull();
  });
});
