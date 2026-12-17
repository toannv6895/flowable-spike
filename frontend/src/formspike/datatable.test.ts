import { describe, expect, it } from 'vitest';
import {
  applyColumnConfig, badgeColor, conditionalStyle, defaultColumnConfig,
  expandableVisible, formatLocalDate, formatNumberCell, groupRows,
  renderCellTemplate, ruleMatches,
} from './datatable';
import { PageColumn } from './schema';

const columns: PageColumn[] = [
  { name: 'key', label: 'Key' },
  { name: 'slaType', label: 'Type', cellType: 'badge', badgeColors: { completion: 'green' } },
  { name: 'timezone', label: 'TZ', hidden: true },
];

describe('datatable depth logic', () => {
  it('column config: hidden mặc định, user bật + đổi thứ tự', () => {
    expect(applyColumnConfig(columns).map((c) => c.name)).toEqual(['key', 'slaType']);
    const config = { order: ['timezone', 'key', 'slaType'], visible: ['timezone', 'key'] };
    expect(applyColumnConfig(columns, config).map((c) => c.name))
      .toEqual(['timezone', 'key']);
    expect(defaultColumnConfig(columns).visible).toEqual(['key', 'slaType']);
  });

  it('cell template an toàn + badge mapping', () => {
    expect(renderCellTemplate('{{ $item.key }} · {{ slaType }}',
      { key: 'a', slaType: 'completion' })).toBe('a · completion');
    expect(renderCellTemplate('<b>{{ $item.key }}</b>', { key: 'x' }))
      .toBe('<b>x</b>'); // render dạng text ở UI, không HTML
    expect(badgeColor(columns[1], 'completion')).toBe('green');
    expect(badgeColor(columns[1], 'other')).toBe('blue');
  });

  it('format date/number/currency', () => {
    expect(formatLocalDate('2026-12-17T10:05:00', 'DD/MM/YYYY HH:mm'))
      .toContain('/12/2026');
    expect(formatNumberCell(1234.5, '2', false, 'en')).toBe('1,234.50');
    expect(formatNumberCell(1000000, undefined, true, 'vi')).toContain('1.000.000');
    expect(formatNumberCell('abc')).toBe('abc');
  });

  it('conditional rules eq/gt/empty + style cột/dòng', () => {
    const row = { slaType: 'completion', version: 3, assignee: '' };
    expect(ruleMatches({ field: 'slaType', operator: 'eq', value: 'completion' }, row)).toBe(true);
    expect(ruleMatches({ field: 'version', operator: 'gt', value: '2' }, row)).toBe(true);
    expect(ruleMatches({ field: 'assignee', operator: 'empty' }, row)).toBe(true);
    const rules = [
      { field: 'slaType', operator: 'eq' as const, value: 'completion', background: '#f6ffed' },
      { field: 'version', operator: 'gt' as const, value: '2', column: 'version', color: 'red' },
    ];
    expect(conditionalStyle(rules, row)).toEqual({ background: '#f6ffed' });
    expect(conditionalStyle(rules, row, 'version').color).toBe('red');
  });

  it('group rows + server total + expandable condition', () => {
    const rows = [
      { slaType: 'completion', key: 'a' }, { slaType: 'completion', key: 'b' },
      { slaType: 'response', key: 'c' },
    ];
    const groups = groupRows(rows, 'slaType', { completion: 'Hoàn thành' },
      [{ value: 'completion', count: 5 }]);
    expect(groups[0]).toMatchObject({ label: 'Hoàn thành', total: 5 });
    expect(groups[0].rows).toHaveLength(2);
    expect(expandableVisible('slaType=completion', rows[0])).toBe(true);
    expect(expandableVisible('slaType=completion', rows[2])).toBe(false);
    expect(expandableVisible('key', rows[0])).toBe(true);
  });
});
