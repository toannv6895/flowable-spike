import { describe, expect, it } from 'vitest';
import { highlightXml } from './modelingShared';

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
