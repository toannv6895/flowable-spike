import { describe, expect, it } from 'vitest';
import {
  INSPECTOR_GEOMETRY, breadcrumbVisible, foldInspectorSearch,
  inheritedState, inspectorRowMatches, relevantInspectorSections,
  sectionChangedKeys, sectionResetPatch, shortSelectLabel,
} from './inspector';

describe('P1-B inspector pure logic (seeded)', () => {
  it('geometry sums to panel 320, paired halves fit control', () => {
    const g = INSPECTOR_GEOMETRY;
    expect(g.pad * 2 + g.label + g.gap + g.control + g.gutter)
      .toBe(g.panel);
    expect(g.panel).toBe(320);
    expect(g.label).toBe(96);
    expect(g.gap).toBe(12);
    expect(g.gutter).toBe(28);
    expect(g.control).toBe(160);
    expect(g.paired * 2 + g.gap).toBe(g.control);
    expect(g.paired).toBeGreaterThanOrEqual(72);
    expect(g.paired).toBeLessThanOrEqual(76);
  });

  it('search folds Vietnamese diacritics incl đ', () => {
    expect(foldInspectorSearch('Điều kiện ĐÃ sửa')).toBe('dieu kien da sua');
  });

  it('title-match lists whole section, row-match lists row only', () => {
    expect(inspectorRowMatches('Điều kiện', 'Hiện khi', 'dieu kien'))
      .toBe(true);
    expect(inspectorRowMatches('Điều kiện', 'Hiện khi', 'hien khi'))
      .toBe(true);
    expect(inspectorRowMatches('Điều kiện', 'Hiện khi', 'xyzqqq'))
      .toBe(false);
    expect(inspectorRowMatches('Cơ bản', 'Biến', '')).toBe(true);
  });

  it('only relevant sections show', () => {
    const text = relevantInspectorSections({
      display: false, hasDatasource: false, supportsStyle: false,
    });
    expect(text).not.toContain('datasource');
    expect(text).not.toContain('style');
    expect(text).toContain('validation');
    const display = relevantInspectorSections({
      display: true, hasDatasource: true, supportsStyle: true,
    });
    expect(display).toContain('datasource');
    expect(display).toContain('style');
    expect(display).not.toContain('validation');
  });

  it('changed keys vs defaults, reset patch restores defaults', () => {
    const component = {
      type: 'text', tooltip: { vi: 'x' }, labelPosition: 'left',
      visibleWhen: { variable: 'a', op: 'eq', value: 1 },
    } as Record<string, unknown>;
    expect(sectionChangedKeys(component, 'advanced', {}))
      .toEqual(expect.arrayContaining(['tooltip', 'labelPosition']));
    expect(sectionChangedKeys(component, 'condition', {}))
      .toEqual(['visibleWhen']);
    expect(sectionChangedKeys({ type: 'text' }, 'advanced', {}))
      .toEqual([]);
    // Seeded default equal to current value is not changed.
    expect(sectionChangedKeys(
      { labelPosition: 'top' }, 'advanced', { labelPosition: 'top' }))
      .not.toContain('labelPosition');
    const patch = sectionResetPatch(component, 'advanced', {});
    expect(patch.tooltip).toBeUndefined();
    expect(patch.labelPosition).toBeUndefined();
    expect('visibleWhen' in patch).toBe(false);
  });

  it('inherited marker state: hollow until overridden in place', () => {
    expect(inheritedState({}, 'labelPosition')).toBe('inherited');
    expect(inheritedState({ labelPosition: 'left' }, 'labelPosition'))
      .toBe('overridden');
    expect(inheritedState({}, 'span')).toBe('inherited');
    expect(inheritedState({ span: 6 }, 'span')).toBe('overridden');
    expect(inheritedState({}, 'tooltip')).toBeNull();
  });

  it('breadcrumb only when nested at least two levels', () => {
    expect(breadcrumbVisible(1)).toBe(false); // root-level component
    expect(breadcrumbVisible(2)).toBe(false); // inside one container
    expect(breadcrumbVisible(3)).toBe(true); // container in container
    expect(breadcrumbVisible(4)).toBe(true);
  });

  it('long select label shortens closed, full kept by caller', () => {
    const full = 'Mặc định theo biểu mẫu (kế thừa)';
    const short = shortSelectLabel(full);
    expect(short.length).toBeLessThan(full.length);
    expect(short.endsWith('…')).toBe(true);
    expect(shortSelectLabel('Trên')).toBe('Trên');
    expect(shortSelectLabel(full, 'Mặc định')).toBe('Mặc định');
  });
});
