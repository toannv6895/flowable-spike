import { describe, expect, it } from 'vitest';
import { CmmnGraph, CmmnNode } from './model';
import { layoutCmmnGraph } from './layout';

function node(partial: Partial<CmmnNode> & Pick<CmmnNode, 'id' | 'type'>): CmmnNode {
  return { label: partial.id, x: 0, y: 0, props: {}, ...partial };
}

describe('layoutCmmnGraph nested/artifact', () => {
  it('stage lồng stage ôm con, caseFileItem shelf dưới không chồng', () => {
    const graph: CmmnGraph = {
      nodes: [
        node({ id: 'outer', type: 'stage' }),
        node({ id: 'inner', type: 'stage', props: { parentId: 'outer' } }),
        node({ id: 'task', type: 'humanTask', props: { parentId: 'inner' } }),
        node({ id: 'timer', type: 'timerEvent', props: { parentId: 'inner' } }),
        node({ id: 'doc', type: 'caseFileItem', props: { parentId: 'outer' } }),
        node({ id: 'extra', type: 'humanTask', props: { parentId: 'outer', discretionary: true } }),
        node({ id: 'done', type: 'milestone' }),
      ],
      edges: [
        { id: 'e1', kind: 'entry', source: 'timer', target: 'task', standardEvent: 'occur' },
        { id: 'e2', kind: 'entry', source: 'task', target: 'done', standardEvent: 'complete' },
      ],
    };
    const boxes = layoutCmmnGraph(graph);
    const inside = (id: string, outer: string) =>
      boxes[id].x >= boxes[outer].x && boxes[id].y >= boxes[outer].y
      && boxes[id].x + boxes[id].w <= boxes[outer].x + boxes[outer].w
      && boxes[id].y + boxes[id].h <= boxes[outer].y + boxes[outer].h;
    expect(inside('inner', 'outer')).toBe(true);
    expect(inside('task', 'inner')).toBe(true);
    expect(inside('timer', 'inner')).toBe(true);
    expect(inside('doc', 'outer')).toBe(true);
    expect(inside('extra', 'outer')).toBe(true);
    expect(boxes.task.x).toBeGreaterThan(boxes.timer.x);
    // Artifact dưới discretionary, không chồng inner/extra.
    expect(boxes.doc.y).toBeGreaterThanOrEqual(boxes.extra.y + boxes.extra.h);
    const overlap = (a: string, b: string) =>
      boxes[a].x < boxes[b].x + boxes[b].w && boxes[b].x < boxes[a].x + boxes[a].w
      && boxes[a].y < boxes[b].y + boxes[b].h && boxes[b].y < boxes[a].y + boxes[a].h;
    expect(overlap('doc', 'inner')).toBe(false);
    expect(overlap('doc', 'extra')).toBe(false);
    expect(boxes.done.x).toBeGreaterThanOrEqual(boxes.outer.x + boxes.outer.w);
  });
});
