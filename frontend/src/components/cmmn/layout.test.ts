import { describe, expect, it } from 'vitest';
import { CmmnGraph, CmmnNode } from './model';
import { fitContainerBoxes, layoutCmmnGraph } from './layout';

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

describe('fitContainerBoxes (regression diagram Lifecycle)', () => {
  it('stage quá nhỏ giãn ôm trọn 4 step xếp dọc, không co stage đủ lớn', () => {
    const graph: CmmnGraph = {
      nodes: [
        node({ id: 'stage', type: 'stage', x: 90, y: 80, w: 460, h: 320 }),
        node({ id: 'm', type: 'milestone', x: 130, y: 150, props: { parentId: 'stage' } }),
        node({ id: 'e', type: 'userEventListener', x: 130, y: 245, props: { parentId: 'stage' } }),
        node({ id: 'd', type: 'humanTask', x: 130, y: 340, props: { parentId: 'stage', discretionary: true } }),
        node({ id: 'h', type: 'humanTask', x: 130, y: 435, props: { parentId: 'stage' } }),
      ],
      edges: [],
    };
    const boxes = fitContainerBoxes(graph);
    for (const id of ['m', 'e', 'd', 'h']) {
      expect(boxes[id].x).toBeGreaterThanOrEqual(boxes.stage.x);
      expect(boxes[id].y).toBeGreaterThanOrEqual(boxes.stage.y);
      expect(boxes[id].x + boxes[id].w)
        .toBeLessThanOrEqual(boxes.stage.x + boxes.stage.w);
      expect(boxes[id].y + boxes[id].h)
        .toBeLessThanOrEqual(boxes.stage.y + boxes.stage.h);
    }
    expect(boxes.stage.h).toBeGreaterThan(320);
  });
});
