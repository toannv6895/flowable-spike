import { describe, expect, it } from 'vitest';
import { BpmnGraph } from './model';
import { BpmnSimulation, evalCondition } from './simulation';

const graph: BpmnGraph = {
  nodes: [
    { id: 'start', type: 'startEvent', label: 'Start', x: 0, y: 0, props: {} },
    { id: 'sub', type: 'subProcess', label: 'Review', x: 100, y: 0, props: {} },
    { id: 'subStart', type: 'startEvent', label: 'Sub start', x: 120, y: 0, props: { parentId: 'sub' } },
    { id: 'task', type: 'userTask', label: 'Review task', x: 200, y: 0, props: { parentId: 'sub' } },
    { id: 'subEnd', type: 'endEvent', label: 'Sub end', x: 300, y: 0, props: { parentId: 'sub' } },
    { id: 'gw', type: 'exclusiveGateway', label: 'OK?', x: 400, y: 0, props: {} },
    { id: 'fork', type: 'parallelGateway', label: 'Fork', x: 500, y: 0, props: {} },
    { id: 'a', type: 'scriptTask', label: 'A', x: 600, y: 0, props: {} },
    { id: 'b', type: 'dmnTask', label: 'B', x: 600, y: 100, props: {} },
    { id: 'join', type: 'parallelGateway', label: 'Join', x: 700, y: 0, props: {} },
    { id: 'end', type: 'endEvent', label: 'End', x: 800, y: 0, props: {} },
    { id: 'reject', type: 'endEvent', label: 'Reject', x: 400, y: 100, props: {} },
  ],
  edges: [
    { id: 'e1', source: 'start', target: 'sub' },
    { id: 'e2', source: 'subStart', target: 'task' },
    { id: 'e3', source: 'task', target: 'subEnd' },
    { id: 'e4', source: 'sub', target: 'gw' },
    { id: 'e5', source: 'gw', target: 'fork', label: 'yes', condition: '${approved}' },
    { id: 'e6', source: 'gw', target: 'reject', label: 'no', condition: '${!approved}' },
    { id: 'e7', source: 'fork', target: 'a' },
    { id: 'e8', source: 'fork', target: 'b' },
    { id: 'e9', source: 'a', target: 'join' },
    { id: 'e10', source: 'b', target: 'join' },
    { id: 'e11', source: 'join', target: 'end' },
  ],
};

describe('BpmnSimulation', () => {
  it('chạy qua subprocess, gateway theo biến, parallel join tới end', () => {
    const sim = new BpmnSimulation(graph, { approved: true });
    for (let i = 0; i < 12 && !sim.state.done; i += 1) sim.step();
    expect(sim.state.done).toBe(true);
    expect(sim.state.visitedNodes).toContain('task');
    expect(sim.state.visitedNodes).toContain('end');
    expect(sim.state.visitedNodes).not.toContain('reject');
    expect(sim.state.log.some((l) => l.note.includes('Join 2/2'))).toBe(true);
  });

  it('gateway không rõ condition thì chờ chọn path', () => {
    const noVars: BpmnGraph = {
      ...graph,
      edges: graph.edges.map((e) => (e.id === 'e5' || e.id === 'e6'
        ? { ...e, condition: undefined } : e)),
    };
    const sim = new BpmnSimulation(noVars, {});
    for (let i = 0; i < 8 && !sim.state.awaitingChoice; i += 1) sim.step();
    expect(sim.state.awaitingChoice?.edgeIds).toEqual(['e5', 'e6']);
    sim.choose('e6');
    expect(sim.state.tokens).toContain('reject');
  });

  it('evalCondition biến, phủ định, so sánh', () => {
    expect(evalCondition('${approved}', { approved: true })).toBe(true);
    expect(evalCondition('${!approved}', { approved: true })).toBe(false);
    expect(evalCondition('${salary >= 5000}', { salary: 6000 })).toBe(true);
    expect(evalCondition('${tier == "low"}', { tier: 'low' })).toBe(true);
    expect(evalCondition(undefined, {})).toBeNull();
  });
});
