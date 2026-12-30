import { describe, expect, it } from 'vitest';
import {
  canonicalBadgeColor, canonicalColumnWidths, canonicalPageSizeOptions,
  canonicalPollingSeconds, canonicalQuery, canonicalSorts,
  coerceQueryFilterValue, formatValueLabels, parsePageSizeOptionsInput,
  parsePollingInput, parseStaticItemsInput, parseValueLabelsInput,
  patchRuleBadgeColor,
} from './listViewPanel';
import {
  normalizePageDefinition, normalizeUnifiedPageDefinition,
} from './normalize';

// Seeded T3 ListView panel: giới hạn thống nhất + editor logic thuần.
// Wiring FormBuilder BLOCKED-conflict (robert2 vòng2 dirty) nên test ở
// lớp logic/normalize; panel component compile qua tsc.

describe('pollingSeconds thống nhất 0=off hoặc 5..3600', () => {
  it.each([
    [undefined, undefined], [0, undefined], [-3, undefined],
    [1, 5], [2, 5], [3, 5], [4, 5], [5, 5], [30, 30],
    [3600, 3600], [99999, 3600],
  ])('%s -> %s (không bao giờ 1-4 để save bị reject)', (input, out) => {
    expect(canonicalPollingSeconds(input as number)).toBe(out);
  });
  it('parse input panel: trống=tắt, 1-4 nâng 5', () => {
    expect(parsePollingInput('')).toBeUndefined();
    expect(parsePollingInput('2')).toBe(5);
    expect(parsePollingInput('abc')).toBeUndefined();
  });
  it('normalize page/block/component cũ polling 1-4 thành 5', () => {
    const legacy = normalizePageDefinition({
      key: 'p', pollingSeconds: 3,
      columns: [{ name: 'name', label: 'Name' }],
      datasource: { type: 'tasks' },
      components: [{
        id: 't', type: 'datatable', label: 'T', pollingSeconds: 2,
        columns: [{ name: 'name', label: 'Name' }],
      }],
    }, 'p');
    expect(legacy?.pollingSeconds).toBe(5);
    expect(legacy?.blocks?.[0].pollingSeconds).toBe(5);
    const unified = normalizeUnifiedPageDefinition({
      key: 'p', name: 'P', modelType: 'page', schemaVersion: 2,
      components: [{
        id: 't', type: 'datatable', label: 'T', pollingSeconds: 4,
        pageSizeOptions: [10, 10, 0, 500, 20],
        sorts: [{ field: 'name', direction: 'desc' },
          { field: 'name', direction: 'asc' }, 'bad field:asc'],
        filterField: 'status',
        columns: [{ name: 'name', label: 'Name' }],
      }],
    }, 'p');
    const c = unified?.components[0];
    expect(c?.pollingSeconds).toBe(5);
    expect(c?.pageSizeOptions).toEqual([10, 1, 200, 20]);
    expect(c?.sorts).toEqual([{ field: 'name', direction: 'desc' }]);
    expect(c?.filterField).toBe('status');
  });
});

describe('pageSizeOptions / sorts canonical', () => {
  it('options: dedupe, clamp 1..200, bỏ rác', () => {
    expect(parsePageSizeOptionsInput('5,10,10, 0, 999, x'))
      .toEqual([5, 10, 1, 200]);
    expect(canonicalPageSizeOptions([])).toBeUndefined();
    expect(canonicalPageSizeOptions('nope')).toBeUndefined();
  });
  it('sorts: trần 5, trùng field bỏ, field lạ bỏ', () => {
    const sorts = canonicalSorts([
      'a:asc', 'b:desc', { field: 'c' }, { field: 'a', direction: 'desc' },
      'd:asc', 'e:asc', 'f:asc', 'g:asc',
    ]);
    expect(sorts).toHaveLength(5);
    expect(sorts?.[0]).toEqual({ field: 'a', direction: 'asc' });
  });
});

describe('column panel 4/17 field thiếu', () => {
  it('min/max clamp 24..2000 và min<=max', () => {
    const col = canonicalColumnWidths({
      name: 'amount', label: 'Amount', width: 10,
      minWidth: 500, maxWidth: 100,
    });
    expect(col).toMatchObject({ width: 24, minWidth: 100, maxWidth: 500 });
    const bare = canonicalColumnWidths({ name: 'x', label: 'X' });
    expect('minWidth' in bare).toBe(false);
  });
  it('valueLabels round-trip VI|EN và một nhãn', () => {
    const parsed = parseValueLabelsInput('open=Mở|Open,closed=Đóng');
    expect(parsed).toEqual({
      open: { vi: 'Mở', en: 'Open' },
      closed: { vi: 'Đóng', en: 'Đóng' },
    });
    expect(formatValueLabels(parsed)).toBe('open=Mở|Open,closed=Đóng');
    expect(parseValueLabelsInput('')).toBeUndefined();
  });
  it('4 field sống qua normalize unified (min/max/valueLabels/editable)', () => {
    const unified = normalizeUnifiedPageDefinition({
      key: 'p', name: 'P', modelType: 'page', schemaVersion: 2,
      components: [{
        id: 't', type: 'datatable', label: 'T',
        columns: [{
          name: 'status', label: 'Status', minWidth: 80, maxWidth: 240,
          valueLabels: { open: { vi: 'Mở', en: 'Open' } },
          editable: false,
        }],
      }],
    }, 'p');
    expect(unified?.components[0].columns?.[0]).toMatchObject({
      minWidth: 80, maxWidth: 240, editable: false,
      valueLabels: { open: { vi: 'Mở', en: 'Open' } },
    });
  });
});

describe('static items editor logic', () => {
  it('JSON mảng object hợp lệ; trống = rỗng', () => {
    expect(parseStaticItemsInput('[{"name":"A"}]'))
      .toEqual({ ok: true, items: [{ name: 'A' }] });
    expect(parseStaticItemsInput(' ')).toEqual({ ok: true, items: [] });
  });
  it('JSON sai / không mảng / dòng không object: không patch', () => {
    expect(parseStaticItemsInput('[{')).toEqual({ ok: false, error: 'json' });
    expect(parseStaticItemsInput('{"a":1}'))
      .toEqual({ ok: false, error: 'notArray' });
    expect(parseStaticItemsInput('[1]'))
      .toEqual({ ok: false, error: 'notObjectRows' });
  });
});

describe('query editor logic', () => {
  it('canonical: source/operator whitelist, trần filter, trim key', () => {
    const q = canonicalQuery({
      source: 'dataObject', definitionKey: ' loan ',
      filters: [
        { field: ' status ', operator: 'hack', value: 'open' },
        ...Array.from({ length: 25 }, (_, i) => (
          { field: `f${i}`, operator: 'eq', value: i })),
      ],
    });
    expect(q.definitionKey).toBe('loan');
    expect(q.filters).toHaveLength(20);
    expect(q.filters[0]).toMatchObject({ field: 'status', operator: 'eq' });
  });
  it('coerce value theo operator', () => {
    expect(coerceQueryFilterValue('true', 'eq')).toBe(true);
    expect(coerceQueryFilterValue('42', 'gt')).toBe(42);
    expect(coerceQueryFilterValue('a,2,true', 'in')).toEqual(['a', 2, true]);
    expect(coerceQueryFilterValue('x', 'empty')).toBe('');
  });
});

describe('conditional rule badgeColor', () => {
  it('pattern BE: màu tên/hex/rgb qua, script/quote bị bỏ', () => {
    expect(canonicalBadgeColor('green')).toBe('green');
    expect(canonicalBadgeColor('#52c41a')).toBe('#52c41a');
    expect(canonicalBadgeColor('rgb(1, 2, 3)')).toBe('rgb(1, 2, 3)');
    expect(canonicalBadgeColor('red;behavior:url(x)')).toBeUndefined();
    expect(canonicalBadgeColor('')).toBeUndefined();
  });
  it('patch xoá key khi trống, giữ field rule khác', () => {
    const rule = patchRuleBadgeColor(
      { field: 'status', operator: 'eq', value: 'open', badgeColor: 'red' },
      'green');
    expect(rule).toMatchObject({ badgeColor: 'green', value: 'open' });
    expect('badgeColor' in patchRuleBadgeColor(rule, '')).toBe(false);
  });
});
