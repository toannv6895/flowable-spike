import { describe, expect, it } from 'vitest';
import { orthogonalWaypoints } from './diagram';
import { lifecycleStageColumns } from './lifecycle';

// Wave1b fresh findings: ui-5 exit sentry to own stage, ui-4 columns.
describe('cmmn wave1b dev fresh', () => {
  it('ui-5: exit sentry routes to the nearest stage border', () => {
    const stage = { x: 100, y: 100, width: 600, height: 400 };
    const event = { x: 560, y: 240, width: 90, height: 50 };
    const pts = orthogonalWaypoints(event, stage);
    const end = pts[pts.length - 1];
    // Diamond on the stage border, line stays inside the stage.
    expect(end.x === stage.x || end.x === stage.x + stage.width
      || end.y === stage.y || end.y === stage.y + stage.height).toBe(true);
    for (const p of pts) {
      expect(p.x).toBeGreaterThanOrEqual(stage.x);
      expect(p.x).toBeLessThanOrEqual(stage.x + stage.width);
      expect(p.y).toBeGreaterThanOrEqual(stage.y);
      expect(p.y).toBeLessThanOrEqual(stage.y + stage.height);
    }
  });

  it('ui-5: normal sentry between siblings still routes right', () => {
    const a = { x: 0, y: 0, width: 100, height: 50 };
    const b = { x: 300, y: 0, width: 100, height: 50 };
    const pts = orthogonalWaypoints(a, b);
    expect(pts[pts.length - 1]).toEqual({ x: 300, y: 25 });
  });

  it('ui-4: lifecycle columns fill the board width', () => {
    expect(lifecycleStageColumns(1)).toContain('1fr');
    expect(lifecycleStageColumns(3)).toContain('1fr');
    expect(lifecycleStageColumns(3)).not.toContain('320px');
  });
});
