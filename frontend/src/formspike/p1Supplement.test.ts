import { describe, expect, it } from 'vitest';
import { FormComponent } from './schema';
import {
  badgeToneColor, configProblems, duplicateGroups, initialsOf,
  isSafeInternalHref, resolveBadgeTone,
  isSafeMediaSrc, splitCommandOverflow, splitOverflow,
  validateP1SupplementValue, versionDiff, visibleCommandItems,
  visibleNavigationItems,
} from './p1Supplement';
import { createComponent, PALETTE, paletteFor } from './builder';

const nav: FormComponent = {
  id: 'n1', type: 'navigationBar', label: 'Nav', variable: 'filters',
  navigationBar: {
    mode: 'filters', multiSelect: true, clearable: true,
    items: [
      { id: 'open', label: { vi: 'Đang mở', en: 'Open' } },
      { id: 'done', label: { vi: 'Xong', en: 'Done' } },
      { id: 'locked', label: { vi: 'Khoá', en: 'Locked' }, disabled: true },
    ],
  },
};

describe('P1 supplement elements', () => {
  it('palette has 4 consolidated types, no duplicate explosion', () => {
    const types = PALETTE.map((i) => i.type);
    for (const type of ['navigationBar', 'recordSummary', 'mediaViewer',
      'operationsPanel']) {
      expect(types).toContain(type);
      expect(paletteFor('form').some((i) => i.type === type)).toBe(true);
      expect(paletteFor('page').some((i) => i.type === type)).toBe(true);
    }
    expect(PALETTE).toHaveLength(99); // +allocationPanel +ledgerHistory
  });

  it('createComponent seeds usable defaults', () => {
    const summary = createComponent('recordSummary', []);
    expect(summary.recordSummary?.people?.length).toBeGreaterThan(0);
    expect(summary.variable).toBeUndefined();
    const media = createComponent('mediaViewer', []);
    expect(media.variable).toBeTruthy();
    expect(media.mediaViewer?.items?.length).toBeGreaterThan(0);
  });

  it('navigation value fail-closed: unknown/disabled/duplicate', () => {
    expect(validateP1SupplementValue(nav, ['open', 'done'])).toBe(true);
    expect(validateP1SupplementValue(nav, ['locked'])).toBe(false);
    expect(validateP1SupplementValue(nav, ['open', 'open'])).toBe(false);
    expect(validateP1SupplementValue(nav, ['nope'])).toBe(false);
    expect(validateP1SupplementValue(nav, 'open')).toBe(false);
  });

  it('safe href/media src allowlists', () => {
    expect(isSafeInternalHref('#/work/cases')).toBe(true);
    expect(isSafeInternalHref('https://evil.example')).toBe(false);
    expect(isSafeInternalHref('javascript:alert(1)')).toBe(false);
    expect(isSafeMediaSrc('/api/files/1')).toBe(true);
    expect(isSafeMediaSrc('https://evil.example/x.png')).toBe(false);
    expect(isSafeMediaSrc('data:text/html;base64,PHNjcmlwdD4=')).toBe(false);
  });

  it('media annotations bounded and scoped to known media', () => {
    const media = createComponent('mediaViewer', []);
    const id = media.mediaViewer!.items![0].id;
    expect(validateP1SupplementValue(media, [
      { id: 'a1', mediaId: id, x: 10, y: 20, text: 'Chỗ này' },
    ])).toBe(true);
    expect(validateP1SupplementValue(media, [
      { id: 'a1', mediaId: 'nope', x: 10, y: 20, text: 'x' },
    ])).toBe(false);
    expect(validateP1SupplementValue(media, [
      { id: 'a1', mediaId: id, x: 101, y: 20, text: 'x' },
    ])).toBe(false);
    expect(validateP1SupplementValue(media, [
      { id: 'a1', mediaId: id, x: 1, y: 2, text: 'x', html: '<b>' },
    ])).toBe(false);
  });

  it('operations selection + duplicate groups + version diff', () => {
    const ops = createComponent('operationsPanel', []);
    const first = ops.operationsPanel!.items![0].id;
    expect(validateP1SupplementValue(ops, [first])).toBe(true);
    expect(validateP1SupplementValue(ops, ['ghost'])).toBe(false);
    const groups = duplicateGroups([
      { id: 'a', label: 'A', fingerprint: 'Nguyễn Văn A' },
      { id: 'b', label: 'B', fingerprint: 'nguyen van a' },
      { id: 'c', label: 'C', fingerprint: 'khác' },
    ]);
    expect(groups).toHaveLength(1);
    expect(groups[0].items.map((i) => i.id)).toEqual(['a', 'b']);
    expect(versionDiff(
      { id: 'v1', label: 'V1', version: '1', status: 'pending' },
      { id: 'v2', label: 'V1', version: '2', status: 'approved' },
      'vi',
    ).map((r) => r.field)).toEqual(['Phiên bản', 'Trạng thái']);
  });

  it('commandBar/sidePanel defaults, permission projection, overflow', () => {
    const bar = createComponent('commandBar', []);
    expect(bar.variable).toBeUndefined();
    expect(bar.commandBar?.items?.filter((i) => i.primary)).toHaveLength(1);
    const panel = createComponent('sidePanel', []);
    expect(panel.sidePanel).toMatchObject({ side: 'left', width: 280 });
    expect(panel.span).toBe(3);
    expect(panel.components?.[0].type).toBe('navigationBar');
    expect(visibleCommandItems([
      { id: 'a', label: 'A' },
      { id: 'secret', label: 'S', permissionGroups: ['admin'] },
      { id: 'menu', label: 'M', kind: 'menu', children: [
        { id: 'x', label: 'X', permissionGroups: ['admin'] },
      ] },
    ], ['sales']).map((i) => i.id)).toEqual(['a']);
    expect(visibleNavigationItems([
      { id: 'parent', label: 'P', children: [
        { id: 'x', label: 'X', permissionGroups: ['admin'] },
      ] },
    ], []).length).toBe(0);
    const split = splitCommandOverflow([
      { id: 'low', label: 'Low' },
      { id: 'create', label: 'Create', primary: true },
      { id: 'search', label: 'Search', kind: 'search' },
    ], 2);
    expect(split.visible.map((i) => i.id)).toEqual(['create', 'search']);
    expect(configProblems({
      id: 'c1', type: 'commandBar', label: 'Bar',
      commandBar: { items: [
        { id: 'a', label: 'A', primary: true,
          action: { kind: 'navigate', href: 'https://evil.example' } },
        { id: 'b', label: 'B', primary: true },
      ] },
    })).toEqual(expect.arrayContaining([
      'commandBar href', 'commandBar primary',
    ]));
  });

  it('badgeTone: neutral default, red only for danger', () => {
    expect(resolveBadgeTone({})).toBe('neutral');
    expect(resolveBadgeTone({ danger: true })).toBe('danger');
    expect(resolveBadgeTone({ badgeTone: 'primary', danger: true }))
      .toBe('primary');
    expect(badgeToneColor('neutral')).not.toContain('danger');
    expect(badgeToneColor('danger')).toContain('--ds-danger');
    const seeded = createComponent('navigationBar', []);
    expect(seeded.navigationBar?.items?.find((i) => i.badge === '12')
      ?.badgeTone).toBe('neutral');
    expect(configProblems({
      ...nav,
      navigationBar: { items: [
        { id: 'a', label: 'A', badge: '1',
          badgeTone: 'red' as never },
      ] },
    })).toContain('navigationBar badgeTone');
  });

  it('overflow keeps breadcrumb last item; initials; config problems', () => {
    const split = splitOverflow([1, 2, 3, 4, 5], 3, true);
    expect(split.visible).toEqual([1, 2, 5]);
    expect(split.overflow).toEqual([3, 4]);
    expect(initialsOf('Nguyễn Văn Toàn')).toBe('NT');
    expect(configProblems({
      ...nav,
      navigationBar: { items: [
        { id: 'a', label: 'A', href: 'https://evil.example' },
      ] },
    })).toContain('navigationBar href');
  });
});
