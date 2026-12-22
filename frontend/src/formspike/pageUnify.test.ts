import { describe, expect, it } from 'vitest';
import { paletteFor, shortPaletteLabel } from './builder';
import { normalizeUnifiedPageDefinition } from './normalize';
import {
  legacyPageToUnified, PageContext, resolveExpression, resolveParameters,
} from './pageUnify';
import { PageSchema } from './schema';
import { evaluateCondition } from './wizard';

const ctx: PageContext = {
  temp: { slaType: 'completion', keyword: 'loan' },
  currentUser: { id: 'olivia', groups: ['managers'] },
  route: { appUrl: 'loan', pageUrl: 'dashboard' },
};

describe('page unify', () => {
  it('palette page = form palette - userEvent + pageOnly', () => {
    const form = paletteFor('form').map((i) => i.type);
    const page = paletteFor('page').map((i) => i.type);
    expect(form).toHaveLength(59);
    expect(page).toHaveLength(61);
    expect(page).not.toContain('userEventListenerButton');
    expect(page).toContain('datatable');
    expect(page).toContain('kpi');
    expect(form).not.toContain('datatable');
    // work-action ở cả hai palette [own-decision placement],
    // chốt nhãn 59/61 (form-page-qa-ui-4).
    expect(form).toContain('work-action');
    expect(page).toContain('work-action');
  });

  it('nhãn ngắn palette không gãy giữa từ (adversarial-4)', () => {
    for (const item of paletteFor('page')) {
      const label = shortPaletteLabel(item, 'vi');
      // Một từ đơn quá dài sẽ gãy giữa từ trong ô palette hẹp.
      for (const word of label.split(/[\s/]+/)) {
        expect(word.length, `${item.type}: ${label}`).toBeLessThanOrEqual(10);
      }
    }
    const rich = paletteFor('form').find((i) => i.type === 'richText');
    expect(rich && shortPaletteLabel(rich, 'vi')).toBe('Định dạng');
  });

  it('resolves $temp/$currentUser/$route expressions safely', () => {
    expect(resolveExpression('{{$temp.slaType}}', ctx)).toBe('completion');
    expect(resolveExpression('Hi {{$currentUser.id}}', ctx)).toBe('Hi olivia');
    expect(resolveExpression('#/{{$route.appUrl}}/{{$route.pageUrl}}', ctx))
      .toBe('#/loan/dashboard');
    expect(resolveExpression('{{evil()}}', ctx)).toBe('');
    expect(resolveParameters(
      { slaType: '{{$temp.slaType}}', empty: '{{$temp.missing}}' }, ctx,
    )).toEqual({ slaType: 'completion' });
  });

  it('condition variable $temp.* evaluates against page state', () => {
    const values = { slaType: 'completion', $temp: { slaType: 'completion' } };
    expect(evaluateCondition(
      { op: 'eq', variable: '$temp.slaType', value: 'completion' }, values,
    )).toBe(true);
    expect(evaluateCondition("$temp.slaType === 'x'", values)).toBe(false);
  });

  it('converts legacy blocks to unified components', () => {
    const legacy: PageSchema = {
      key: 'p', name: 'P',
      datasource: { type: 'tasks' }, columns: [],
      blocks: [
        { id: 'f', type: 'filterBar', label: 'Filter' },
        { id: 'd', type: 'detail', label: 'Detail' },
        {
          id: 't', type: 'datatable', label: 'Rows',
          datasource: { type: 'tasks' },
          columns: [{ name: 'name', label: 'Name' }],
        },
      ],
    };
    const unified = legacyPageToUnified(legacy);
    expect(unified.modelType).toBe('page');
    expect(unified.schemaVersion).toBe(2);
    expect(unified.components.map((c) => c.type))
      .toEqual(['text', 'scopeDetail', 'datatable']);
    expect(unified.components[0].variable).toBe('keyword');
    expect(unified.components[2].pageDatasource?.type).toBe('tasks');
  });

  it('normalize reads unified and legacy payloads', () => {
    const unified = normalizeUnifiedPageDefinition({
      key: 'p', name: 'P', modelType: 'page', schemaVersion: 2,
      components: [{
        id: 'tabs1', type: 'tabs', label: 'Tabs',
        tabs: [{ label: 'One', components: [
          { id: 'tbl', type: 'datatable', label: 'Rows',
            datasource: { type: 'tasks' },
            columns: [{ field: 'name', label: 'Name' }] },
        ] }],
      }],
    }, 'p');
    expect(unified?.components[0].tabs?.[0].components[0].pageDatasource?.type)
      .toBe('tasks');
    expect(unified?.components[0].tabs?.[0].components[0].columns?.[0].name)
      .toBe('name');
    const legacy = normalizeUnifiedPageDefinition({
      key: 'old', name: 'Old',
      components: [{ id: 'h', type: 'heading', label: 'Hi' }],
    }, 'old');
    expect(legacy?.modelType).toBe('page');
    expect(legacy?.components[0].type).toBe('heading');
  });
});
