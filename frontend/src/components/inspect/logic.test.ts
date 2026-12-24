import { describe, expect, it } from 'vitest';
import {
  activityNames, canAccessInspect, clampZoom, diagramViewBox,
  FIT_VIEW, formatValue, layoutDiagram, parseVariableValue,
  visibleVariables,
} from './logic';

describe('inspect logic', () => {
  it('gate access-inspect/access-design/admin', () => {
    expect(canAccessInspect('access-inspect')).toBe(true);
    expect(canAccessInspect('access-design,approvers')).toBe(true);
    expect(canAccessInspect('admin')).toBe(true);
    expect(canAccessInspect('access-forms,approvers')).toBe(false);
    expect(canAccessInspect('')).toBe(false);
  });

  it('parse variable value as JSON when possible', () => {
    expect(parseVariableValue('42')).toBe(42);
    expect(parseVariableValue('true')).toBe(true);
    expect(parseVariableValue('"x"')).toBe('x');
    expect(parseVariableValue('hello')).toBe('hello');
  });

  it('format value', () => {
    expect(formatValue(null)).toBe('—');
    expect(formatValue('a')).toBe('a');
    expect(formatValue({ a: 1 })).toBe('{"a":1}');
  });

  it('layout uses DI and normalises origin', () => {
    const { placed, width } = layoutDiagram([
      { id: 'a', name: 'A', elementType: 'UserTask', state: 'current', x: 100, y: 50, width: 120, height: 60 },
      { id: 'b', name: 'B', elementType: 'EndEvent', state: 'pending', x: 300, y: 50, width: 40, height: 40 },
    ]);
    expect(placed[0].px).toBe(10);
    expect(placed[1].px).toBe(210);
    expect(width).toBeGreaterThan(248);
  });

  it('stage contains steps, sentry sits on its connector', () => {
    const { placed, links } = layoutDiagram([
      { id: 'stage', name: 'Review', elementType: 'Stage', kind: 'stage', state: 'current' },
      { id: 'approve', name: 'Approve', elementType: 'UserEventListener', kind: 'step', parentId: 'stage', state: 'completed' },
      { id: 'review', name: 'Review loan', elementType: 'HumanTask', kind: 'step', parentId: 'stage', state: 'current' },
      { id: 'sentry1', name: 'sentry1', elementType: 'Sentry', kind: 'sentry', parentId: 'stage', state: 'pending' },
    ], [
      { id: 'c1', sourceId: 'approve', targetId: 'sentry1', kind: 'sentry-entry' },
      { id: 'c2', sourceId: 'sentry1', targetId: 'review', kind: 'sentry-entry' },
    ]);
    const stage = placed.find((e) => e.id === 'stage')!;
    const review = placed.find((e) => e.id === 'review')!;
    const sentry = placed.find((e) => e.id === 'sentry1')!;
    expect(review.px).toBeGreaterThan(stage.px);
    expect(review.py + review.ph).toBeLessThan(stage.py + stage.ph);
    expect(sentry.py).toBeGreaterThan(stage.py);
    expect(sentry.py).toBeLessThan(review.py);
    expect(links).toHaveLength(2);
    expect(links[0].path).toContain('M ');
  });

  it('layers BPMN steps by connector without DI', () => {
    const { placed, links } = layoutDiagram([
      { id: 'start', name: 'Start', elementType: 'StartEvent', kind: 'step', state: 'completed' },
      { id: 'task', name: 'Task', elementType: 'UserTask', kind: 'step', state: 'current' },
    ], [{ id: 'f', sourceId: 'start', targetId: 'task', kind: 'sequence' }]);
    expect(placed.find((e) => e.id === 'task')!.px)
      .toBeGreaterThan(placed.find((e) => e.id === 'start')!.px);
    expect(links[0].kind).toBe('sequence');
  });

  it('diagram viewBox fits centred and zooms around centre', () => {
    const fit = diagramViewBox(400, 200, FIT_VIEW);
    expect(fit).toMatchObject({ x: 0, y: 0, w: 400, h: 200 });
    const zoomed = diagramViewBox(400, 200,
      { scale: 2, cx: 0.5, cy: 0.5 });
    expect(zoomed).toMatchObject({ x: 100, y: 50, w: 200, h: 100 });
    expect(clampZoom(99)).toBe(4);
    expect(clampZoom(0)).toBe(0.4);
  });

  it('hides system variables and maps activity names', () => {
    expect(visibleVariables([
      { name: '_inspectTestRun', value: true, type: 'Boolean' },
      { name: 'amount', value: 5, type: 'Integer' },
    ]).map((v) => v.name)).toEqual(['amount']);
    expect(activityNames(['reviewStage'], [
      { id: 'reviewStage', name: 'Review', elementType: 'Stage', state: 'current' },
    ])).toEqual(['Review']);
  });
});

import {
  formatLocalTime, formatLocalTimeWithSeconds,
  isFinishedStatus, variablePreview,
} from './logic';

describe('inspect wave1 logic', () => {
  it('clamps long variable values with expand affordance', () => {
    const long = variablePreview('x'.repeat(500));
    expect(long.isLong).toBe(true);
    expect(long.text.length).toBeLessThan(170);
    expect(variablePreview('short')).toEqual(
      { text: 'short', isLong: false });
    expect(variablePreview('y'.repeat(5000)).isLong).toBe(true);
  });

  it('formats ISO time as local readable time', () => {
    const text = formatLocalTime('2026-12-20T03:46:13.707Z');
    expect(text).not.toContain('T');
    expect(text).not.toContain('Z');
    expect(formatLocalTime(null)).toBe('—');
    // Same-minute instances differ by seconds in the list row.
    expect(formatLocalTimeWithSeconds('2026-12-20T03:46:13Z'))
      .not.toBe(formatLocalTimeWithSeconds('2026-12-20T03:46:41Z'));
  });

  it('finished statuses are read-only', () => {
    expect(isFinishedStatus('completed')).toBe(true);
    expect(isFinishedStatus('terminated')).toBe(true);
    expect(isFinishedStatus('running')).toBe(false);
    expect(isFinishedStatus('suspended')).toBe(false);
  });

  it('wide DI flow wraps so fit-to-view text stays readable', () => {
    const els = Array.from({ length: 8 }, (_, i) => ({
      id: `n${i}`, name: `Node ${i}`, elementType: 'UserTask',
      state: 'pending' as const, x: i * 220, y: 0, width: 160, height: 60,
    }));
    const links = els.slice(1).map((e, i) => ({
      id: `f${i}`, sourceId: `n${i}`, targetId: e.id, kind: 'sequence',
    }));
    const { width, height } = layoutDiagram(els, links);
    expect(width).toBeLessThan(760);
    expect(height).toBeGreaterThan(200);
  });
});

import {
  identityLinkLabel, inspectHash, parseInspectHash,
  variableTypeLabel,
} from './logic';

describe('inspect wave1b logic', () => {
  it('deep-link hash round-trips and rejects other areas', () => {
    expect(parseInspectHash('#/inspect')).toEqual({});
    expect(parseInspectHash(inspectHash('process', 'a b')))
      .toEqual({ type: 'process', id: 'a b' });
    expect(parseInspectHash('#/inspect/case/xyz'))
      .toEqual({ type: 'case', id: 'xyz' });
    expect(parseInspectHash('#/tasks/open')).toBeNull();
    expect(parseInspectHash('#/inspect/process')).toBeNull();
  });

  it('variable type and identity link labels are localized', () => {
    // Default locale VI: no Java class names / raw link types.
    expect(variableTypeLabel('Integer')).toBe('Số');
    expect(variableTypeLabel('String')).toBe('Chuỗi');
    expect(variableTypeLabel('Long')).toBe('Số');
    expect(identityLinkLabel('starter')).toBe('Người bắt đầu');
    expect(identityLinkLabel('unknown-kind')).toBe('');
  });

  it('stage steps flow in two columns instead of a tall strip', () => {
    const steps = Array.from({ length: 6 }, (_, i) => ({
      id: `s${i}`, name: `Step ${i}`, elementType: 'HumanTask',
      kind: 'step' as const, parentId: 'stage',
      state: 'pending' as const,
    }));
    const { placed, width, height } = layoutDiagram([
      { id: 'stage', name: 'Stage', elementType: 'Stage',
        kind: 'stage', state: 'current' },
      ...steps,
    ]);
    const xs = new Set(placed.filter((e) => e.kind === 'step')
      .map((e) => e.px));
    expect(xs.size).toBe(2);
    expect(width).toBeGreaterThan(400);
    expect(height).toBeLessThan(420);
  });

  it('VI date renders day/month/year, not US order', () => {
    const text = formatLocalTime('2026-12-21T03:00:00Z');
    expect(text).toContain('21/12/2026');
  });

  it('GF-4: VI renders Asia/Ho_Chi_Minh, not browser/UTC zone', () => {
    // General-final case: 08:15:24 UTC = 15:15 VN, matching
    // Work/Hub for the same case even on a UTC browser.
    const text = formatLocalTime('2026-12-22T08:15:24Z');
    expect(text).toContain('22/12/2026');
    expect(text).toContain('15:15');
    expect(text).not.toContain('08:15');
    const withSeconds =
      formatLocalTimeWithSeconds('2026-12-22T08:15:24Z');
    expect(withSeconds).toContain('15:15:24');
    // vi-VN day/month without year renders "22-12" (unchanged
    // format; only the zone was wrong).
    expect(withSeconds).toContain('22-12');
    // Naive server timestamp (no offset) is UTC, same rendering.
    expect(formatLocalTime('2026-12-22T08:15:24'))
      .toContain('15:15');
  });
});

import {
  inspectRouteFromHash, LatestOnly, resolveInspectSelection,
  sameInspectRoute,
} from './logic';

// adv-7 vòng 3: deep-link/reload phải mở đúng phiên trong hash ở
// mọi vị trí list; hash không bị viết lại sang phiên đầu; link hỏng
// không tự mở phiên khác; click row + back/forward nhất quán.
describe('inspect deep-link selection (adv-7)', () => {
  const newest = { type: 'process', id: 'newest' } as const;
  const middle = { type: 'process', id: 'middle' } as const;
  const oldest = { type: 'case', id: 'oldest' } as const;
  const items = [newest, middle, oldest];
  const decide = (over: Partial<Parameters<
    typeof resolveInspectSelection>[0]> = {}) =>
    resolveInspectSelection({
      route: null, current: null, items, query: '',
      searchSelection: false, autoSelect: true, ...over,
    });

  it('route parses target / no-selection / other area', () => {
    expect(inspectRouteFromHash('#/inspect/process/oldest'))
      .toEqual({ type: 'process', id: 'oldest' });
    expect(inspectRouteFromHash(inspectHash('case', 'a b')))
      .toEqual({ type: 'case', id: 'a b' });
    expect(inspectRouteFromHash('#/inspect')).toBeNull();
    expect(inspectRouteFromHash('#/tasks/open')).toBeUndefined();
    expect(sameInspectRoute(oldest, { ...oldest })).toBe(true);
    expect(sameInspectRoute(oldest, middle)).toBe(false);
    expect(sameInspectRoute(oldest, null)).toBe(false);
  });

  it('cold-load opens the hash instance at every list position', () => {
    for (const target of items) {
      expect(decide({ route: target })).toEqual(
        { kind: 'open-route', target });
    }
  });

  it('deep-link outside the current page / empty list still opens', () => {
    expect(decide({ route: oldest, items: [newest] })).toEqual(
      { kind: 'open-route', target: oldest });
    expect(decide({ route: oldest, items: [] })).toEqual(
      { kind: 'open-route', target: oldest });
  });

  it('reload keeps the hash instance, never jumps to first', () => {
    // current == route (sau click/cold-load) + reload list bất kỳ:
    // keep, kể cả khi phiên không còn trong trang hiện tại.
    expect(decide({ route: oldest, current: oldest }))
      .toEqual({ kind: 'keep' });
    expect(decide({
      route: oldest, current: oldest, items: [newest, middle],
    })).toEqual({ kind: 'keep' });
    expect(decide({
      route: oldest, current: oldest, items: [],
    })).toEqual({ kind: 'keep' });
  });

  it('bogus route resolves to open-route, never open-first', () => {
    // Fetch sẽ fail ở shell -> toast + trống + tắt autoSelect;
    // decision không được thay bằng phiên đầu.
    const bogus = { type: 'process', id: 'bogus' } as const;
    expect(decide({ route: bogus })).toEqual(
      { kind: 'open-route', target: bogus });
    // Sau link hỏng, reload với hash #/inspect không tự mở phiên khác.
    expect(decide({ route: null, autoSelect: false }))
      .toEqual({ kind: 'none' });
  });

  it('no-id hash auto-selects first only on entry', () => {
    expect(decide({})).toEqual(
      { kind: 'open-first', target: newest, reason: 'auto' });
    expect(decide({ items: [] })).toEqual({ kind: 'clear' });
    expect(decide({ current: middle })).toEqual({ kind: 'keep' });
  });

  it('back/forward route changes open exactly that instance', () => {
    // Click oldest (push) -> click newest (push) -> back -> forward.
    expect(decide({ route: oldest, current: newest })).toEqual(
      { kind: 'open-route', target: oldest });
    expect(decide({ route: newest, current: oldest })).toEqual(
      { kind: 'open-route', target: newest });
    expect(decide({ route: oldest, current: newest })).toEqual(
      { kind: 'open-route', target: oldest });
  });

  it('search change switches, other reloads do not override hash', () => {
    const filtered = [newest];
    expect(decide({
      route: oldest, current: oldest, items: filtered,
      query: 'new', searchSelection: true,
    })).toEqual(
      { kind: 'open-first', target: newest, reason: 'search' });
    expect(decide({
      route: oldest, current: oldest, items: [],
      query: 'zzz', searchSelection: true,
    })).toEqual({ kind: 'clear' });
    expect(decide({
      route: newest, current: newest, items: filtered,
      query: 'new', searchSelection: true,
    })).toEqual({ kind: 'keep' });
    // Refresh/back khi search đang lọc: hash thắng, không nhảy phiên.
    expect(decide({
      route: oldest, current: oldest, items: filtered,
      query: 'new', searchSelection: false,
    })).toEqual({ kind: 'keep' });
  });

  it('latest-only guard drops stale reload/selection completions', () => {
    const guard = new LatestOnly();
    const firstReload = guard.next();
    const secondReload = guard.next();
    // Reload 1 (tiêu thụ deep-link cũ) xong muộn: bị bỏ, không đè.
    expect(guard.isLatest(firstReload)).toBe(false);
    expect(guard.isLatest(secondReload)).toBe(true);
    const token = guard.current();
    guard.invalidate();
    expect(guard.isLatest(token)).toBe(false);
  });
});

import { wrapNodeLabel } from './logic';

describe('wrapNodeLabel (UI9C node 2 dòng)', () => {
  it('tên ngắn giữ một dòng', () => {
    expect(wrapNodeLabel('Bắt đầu')).toEqual(['Bắt đầu']);
  });
  it('tên bước dài xuống 2 dòng, không cắt giữa chừng', () => {
    const lines = wrapNodeLabel(
      'Phê duyệt hồ sơ đề nghị mua sắm thiết bị văn phòng');
    expect(lines).toHaveLength(2);
    expect(lines[0].length).toBeLessThanOrEqual(24);
    expect(lines.join(' ')).toContain('Phê duyệt hồ sơ');
  });
  it('tên cực dài cắt ellipsis ở dòng cuối', () => {
    const lines = wrapNodeLabel(
      'Quy trình phê duyệt đề nghị mua sắm thiết bị vật tư '
      + 'và dịch vụ thuê ngoài cho toàn bộ chi nhánh phía Nam');
    expect(lines).toHaveLength(2);
    expect(lines[1].endsWith('…')).toBe(true);
  });
});
