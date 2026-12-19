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
