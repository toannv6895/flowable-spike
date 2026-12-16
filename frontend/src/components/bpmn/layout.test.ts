import { describe, expect, it } from 'vitest';
import { BpmnGraph, BpmnNode } from './model';
import { BpmnLayoutBox, layoutBpmnGraph } from './layout';

function node(partial: Partial<BpmnNode> & Pick<BpmnNode, 'id' | 'type'>): BpmnNode {
  return { label: partial.id, x: 0, y: 0, props: {}, ...partial };
}

function inside(inner: BpmnLayoutBox, outer: BpmnLayoutBox): boolean {
  return inner.x >= outer.x && inner.y >= outer.y
    && inner.x + inner.w <= outer.x + outer.w
    && inner.y + inner.h <= outer.y + outer.h;
}

function overlaps(a: BpmnLayoutBox, b: BpmnLayoutBox): boolean {
  return a.x < b.x + b.w && b.x < a.x + a.w
    && a.y < b.y + b.h && b.y < a.y + a.h;
}

const poolGraph: BpmnGraph = {
  nodes: [
    node({ id: 'pool', type: 'pool' }),
    node({ id: 'laneA', type: 'lane', props: { parentId: 'pool' } }),
    node({ id: 'laneB', type: 'lane', y: 200, props: { parentId: 'pool' } }),
    node({ id: 'start', type: 'startEvent', props: { parentId: 'laneA' } }),
    node({ id: 'review', type: 'userTask', props: { parentId: 'laneA' } }),
    node({ id: 'approve', type: 'userTask', props: { parentId: 'laneB' } }),
    node({ id: 'end', type: 'endEvent', props: { parentId: 'laneB' } }),
    node({
      id: 'timer', type: 'boundaryTimer',
      props: { hostId: 'review', timerDuration: 'PT4H' },
    }),
    node({ id: 'escalated', type: 'endEvent', props: { parentId: 'laneA' } }),
  ],
  edges: [
    { id: 'e1', source: 'start', target: 'review' },
    { id: 'e2', source: 'review', target: 'approve' },
    { id: 'e3', source: 'approve', target: 'end' },
    { id: 'e4', source: 'timer', target: 'escalated' },
  ],
};

describe('layoutBpmnGraph', () => {
  it('pool/lane: lane chồng dọc cùng rộng, node trong lane, cột thẳng rank', () => {
    const boxes = layoutBpmnGraph(poolGraph);
    expect(inside(boxes.laneA, boxes.pool)).toBe(true);
    expect(inside(boxes.laneB, boxes.pool)).toBe(true);
    expect(boxes.laneB.y).toBeGreaterThanOrEqual(boxes.laneA.y + boxes.laneA.h);
    expect(boxes.laneA.w).toBe(boxes.laneB.w);
    for (const id of ['start', 'review', 'escalated']) {
      expect(inside(boxes[id], boxes.laneA)).toBe(true);
    }
    for (const id of ['approve', 'end']) {
      expect(inside(boxes[id], boxes.laneB)).toBe(true);
    }
    // Rank toàn cục: approve (lane B) nằm cột sau review (lane A).
    expect(boxes.review.x).toBeGreaterThan(boxes.start.x);
    expect(boxes.approve.x).toBeGreaterThan(boxes.review.x);
    expect(boxes.end.x).toBeGreaterThan(boxes.approve.x);
    // Boundary bám đáy host, node sau boundary ở cột sau host.
    expect(boxes.timer.y + boxes.timer.h / 2)
      .toBeCloseTo(boxes.review.y + boxes.review.h);
    expect(boxes.escalated.x).toBeGreaterThan(boxes.review.x);
    expect(overlaps(boxes.start, boxes.review)).toBe(false);
  });

  it('subprocess lồng nhau giãn ôm con, artifact shelf không chồng flow', () => {
    const graph: BpmnGraph = {
      nodes: [
        node({ id: 'start', type: 'startEvent' }),
        node({ id: 'outer', type: 'subProcess' }),
        node({ id: 'innerStart', type: 'startEvent', props: { parentId: 'outer' } }),
        node({ id: 'inner', type: 'subProcess', props: { parentId: 'outer' } }),
        node({ id: 'deepTask', type: 'userTask', props: { parentId: 'inner' } }),
        node({ id: 'deepTask2', type: 'serviceTask', props: { parentId: 'inner' } }),
        node({ id: 'innerEnd', type: 'endEvent', props: { parentId: 'outer' } }),
        node({ id: 'end', type: 'endEvent' }),
        node({ id: 'doc', type: 'dataObject' }),
        node({ id: 'note', type: 'textAnnotation' }),
        node({ id: 'grp', type: 'group' }),
        node({ id: 'loose', type: 'manualTask' }),
      ],
      edges: [
        { id: 'e1', source: 'start', target: 'outer' },
        { id: 'e2', source: 'outer', target: 'end' },
        { id: 'e3', source: 'innerStart', target: 'inner' },
        { id: 'e4', source: 'inner', target: 'innerEnd' },
        { id: 'e5', source: 'deepTask', target: 'deepTask2' },
        { id: 'a1', source: 'doc', target: 'outer', kind: 'association' },
        { id: 'a2', source: 'note', target: 'outer', kind: 'association' },
      ],
    };
    const boxes = layoutBpmnGraph(graph);
    expect(inside(boxes.inner, boxes.outer)).toBe(true);
    expect(inside(boxes.deepTask, boxes.inner)).toBe(true);
    expect(inside(boxes.deepTask2, boxes.inner)).toBe(true);
    expect(boxes.deepTask2.x).toBeGreaterThan(boxes.deepTask.x);
    expect(inside(boxes.innerStart, boxes.outer)).toBe(true);
    expect(boxes.outer.x).toBeGreaterThan(boxes.start.x);
    expect(boxes.end.x).toBeGreaterThanOrEqual(boxes.outer.x + boxes.outer.w);
    // Artifact + node chưa nối nằm dưới flow, không chồng nhau/flow.
    const flowBottom = Math.max(
      boxes.start.y + boxes.start.h, boxes.outer.y + boxes.outer.h,
      boxes.end.y + boxes.end.h);
    for (const id of ['doc', 'note', 'grp', 'loose']) {
      expect(boxes[id].y).toBeGreaterThanOrEqual(flowBottom);
    }
    const shelf = ['doc', 'note', 'grp', 'loose'];
    for (let i = 0; i < shelf.length; i += 1) {
      for (let j = i + 1; j < shelf.length; j += 1) {
        expect(overlaps(boxes[shelf[i]], boxes[shelf[j]])).toBe(false);
      }
    }
  });

  it('cycle + parent lạ không treo, mọi node có box', () => {
    const graph: BpmnGraph = {
      nodes: [
        node({ id: 'a', type: 'userTask' }),
        node({ id: 'b', type: 'userTask' }),
        node({ id: 'orphan', type: 'userTask', props: { parentId: 'ghost' } }),
        node({ id: 'selfParent', type: 'subProcess', props: { parentId: 'selfParent' } }),
      ],
      edges: [
        { id: 'e1', source: 'a', target: 'b' },
        { id: 'e2', source: 'b', target: 'a' },
      ],
    };
    const boxes = layoutBpmnGraph(graph);
    for (const n of graph.nodes) expect(boxes[n.id]).toBeDefined();
  });
});
