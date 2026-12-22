import { describe, expect, it } from 'vitest';
import { createElement } from 'react';
import { renderToStaticMarkup } from 'react-dom/server';
import { highlightXml, ProblemsList } from './modelingShared';
import { setLocale } from '../i18n';

describe('highlightXml', () => {
  it('tô tag/attr/value và escape HTML', () => {
    const html = highlightXml('<userTask id="a" name="x &amp; y"/>');
    expect(html).toContain('xml-tag');
    expect(html).toContain('xml-attr');
    expect(html).toContain('xml-value');
    expect(html).not.toContain('<userTask');
  });
  it('comment giữ nguyên dạng span', () => {
    expect(highlightXml('<!-- hi -->')).toContain('xml-comment');
  });
});

describe('filterPaletteGroups', () => {
  const groups = [
    {
      name: 'Events',
      items: [
        { type: 'startEvent', label: 'Start', glyph: '○' },
        { type: 'timerStart', label: 'Timer start', glyph: '◷' },
      ],
    },
    {
      name: 'Tasks',
      items: [{ type: 'userTask', label: 'User task', glyph: '▭' }],
    },
  ];
  it('query rỗng giữ nguyên, lọc theo label/type và bỏ nhóm rỗng', async () => {
    const { filterPaletteGroups } = await import('./modelingShared');
    expect(filterPaletteGroups(groups, '  ')).toEqual(groups);
    expect(filterPaletteGroups(groups, 'timer')).toEqual([{
      name: 'Events',
      items: [{ type: 'timerStart', label: 'Timer start', glyph: '◷' }],
    }]);
    expect(filterPaletteGroups(groups, 'usertask')[0].name).toBe('Tasks');
    expect(filterPaletteGroups(groups, 'không có')).toEqual([]);
    // Alias VI/EN: label "Milestone" trả lời cho "Mốc" và ngược lại.
    const cmmn = [{ name: 'Milestones', items: [
      { type: 'milestone', label: 'Milestone', glyph: '⚑',
        aliases: ['mốc', 'milestone'] },
    ] }];
    expect(filterPaletteGroups(cmmn, 'Mốc')[0].items[0].type)
      .toBe('milestone');
    expect(filterPaletteGroups(cmmn, 'milestone')[0].items[0].type)
      .toBe('milestone');
  });
});

describe('REG-RAWCODE: ProblemsList không lộ raw error code', () => {
  it('server problem render tiếng người theo locale, không mã/message thô', () => {
    setLocale('vi');
    const html = renderToStaticMarkup(createElement(ProblemsList, {
      local: [],
      problems: [{
        id: 'BPMN_DECISION_SERVICE_REFERENCE_NOT_FOUND',
        severity: 'error',
        message: "DMN task 'dmn1' decision service 'ghostService' "
          + 'does not exist in this tenant (HTTP 422) '
          + '550e8400-e29b-41d4-a716-446655440000',
      }],
    }));
    expect(html).not.toContain('BPMN_DECISION_SERVICE_REFERENCE_NOT_FOUND');
    expect(html).not.toContain('does not exist in this tenant');
    expect(html).not.toContain('HTTP 422');
    expect(html).not.toContain('550e8400');
    expect(html).not.toContain('<code>');
    expect(html).not.toContain('>error<');
    expect(html).toContain('Lỗi');
    expect(html).toContain('Dịch vụ quyết định');
  });

  it('unknown problem + local row: fallback tiếng người, badge locale', () => {
    setLocale('en');
    const html = renderToStaticMarkup(createElement(ProblemsList, {
      local: ['Local check line'],
      problems: [{
        id: 'SOME_NEW_ENGINE_CODE', severity: 'warning',
        message: 'Engine wording with PostgreSQL detail',
      }],
    }));
    expect(html).not.toContain('SOME_NEW_ENGINE_CODE');
    expect(html).not.toContain('PostgreSQL');
    expect(html).not.toContain('>client<');
    expect(html).not.toContain('>warning<');
    expect(html).toContain('Warning');
    setLocale('vi');
  });
});
