import { describe, expect, it } from 'vitest';
import { BpmnGraph } from './model';
import { BpmnSimulation, evalCondition, isInvalidCondition } from './simulation';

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
    expect(sim.state.log.some((l) => l.note.includes('Gộp 2/2'))).toBe(true);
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

describe('BpmnSimulation boundary/timer trigger', () => {
  const boundaryGraph = (cancelActivity: boolean): BpmnGraph => ({
    nodes: [
      { id: 'start', type: 'startEvent', label: 'Start', x: 0, y: 0, props: {} },
      { id: 'task', type: 'userTask', label: 'Review', x: 100, y: 0, props: {} },
      {
        id: 'timer', type: 'boundaryTimer', label: 'SLA timer', x: 140, y: 80,
        props: { hostId: 'task', timerDuration: 'PT4H', cancelActivity },
      },
      { id: 'escalate', type: 'userTask', label: 'Escalate', x: 240, y: 120, props: {} },
      { id: 'end', type: 'endEvent', label: 'End', x: 300, y: 0, props: {} },
    ],
    edges: [
      { id: 'e1', source: 'start', target: 'task' },
      { id: 'e2', source: 'task', target: 'end' },
      { id: 'e3', source: 'timer', target: 'escalate' },
      { id: 'e4', source: 'escalate', target: 'end' },
    ],
  });

  it('interrupting boundary hủy token host', () => {
    const sim = new BpmnSimulation(boundaryGraph(true));
    sim.step(); // start -> task
    expect(sim.state.tokens).toEqual(['task']);
    expect(sim.state.triggers).toEqual([
      { nodeId: 'timer', label: 'SLA timer', kind: 'boundary' },
    ]);
    sim.trigger('timer');
    expect(sim.state.tokens).toEqual(['escalate']);
    expect(sim.state.triggers).toEqual([]);
    sim.step();
    expect(sim.state.tokens).toEqual(['end']);
  });

  it('non-interrupting boundary chạy song song host', () => {
    const sim = new BpmnSimulation(boundaryGraph(false));
    sim.step();
    sim.trigger('timer');
    expect(sim.state.tokens.sort()).toEqual(['escalate', 'task']);
    // Host còn active nên trigger lại được.
    expect(sim.state.triggers.map((t) => t.nodeId)).toContain('timer');
  });

  it('timer catch chờ trigger, step không tự qua', () => {
    const graph: BpmnGraph = {
      nodes: [
        { id: 'start', type: 'timerStart', label: 'Daily', x: 0, y: 0, props: { timerDuration: 'R/P1D' } },
        { id: 'wait', type: 'intermediateTimer', label: 'Wait 1d', x: 100, y: 0, props: { timerDuration: 'P1D' } },
        { id: 'end', type: 'endEvent', label: 'End', x: 200, y: 0, props: {} },
      ],
      edges: [
        { id: 'e1', source: 'start', target: 'wait' },
        { id: 'e2', source: 'wait', target: 'end' },
      ],
    };
    const sim = new BpmnSimulation(graph);
    expect(sim.state.triggers).toEqual([
      { nodeId: 'start', label: 'Daily', kind: 'timer' },
    ]);
    const steps = sim.state.stepCount;
    sim.step();
    expect(sim.state.stepCount).toBe(steps);
    expect(sim.state.tokens).toEqual(['start']);
    sim.trigger('start');
    expect(sim.state.tokens).toEqual(['wait']);
    expect(sim.state.triggers[0].kind).toBe('timer');
    sim.trigger('wait');
    expect(sim.state.tokens).toEqual(['end']);
  });

  it('event gateway: catch trigger đầu tiên thắng', () => {
    const graph: BpmnGraph = {
      nodes: [
        { id: 'start', type: 'startEvent', label: 'Start', x: 0, y: 0, props: {} },
        { id: 'gw', type: 'eventGateway', label: 'Wait', x: 100, y: 0, props: {} },
        { id: 'msg', type: 'intermediateMessage', label: 'Approved msg', x: 200, y: 0, props: {} },
        { id: 'timer', type: 'intermediateTimer', label: 'Timeout', x: 200, y: 100, props: {} },
        { id: 'ok', type: 'endEvent', label: 'OK', x: 300, y: 0, props: {} },
        { id: 'late', type: 'endEvent', label: 'Late', x: 300, y: 100, props: {} },
      ],
      edges: [
        { id: 'e1', source: 'start', target: 'gw' },
        { id: 'e2', source: 'gw', target: 'msg' },
        { id: 'e3', source: 'gw', target: 'timer' },
        { id: 'e4', source: 'msg', target: 'ok' },
        { id: 'e5', source: 'timer', target: 'late' },
      ],
    };
    const sim = new BpmnSimulation(graph);
    sim.step(); // start -> gw
    sim.step(); // gw -> msg + timer (chờ)
    expect(sim.state.tokens.sort()).toEqual(['msg', 'timer']);
    expect(sim.state.triggers.map((t) => t.nodeId).sort())
      .toEqual(['msg', 'timer']);
    sim.trigger('timer');
    expect(sim.state.tokens).toEqual(['late']);
  });

  it('auditTask token chạy qua tới end', () => {
    const auditGraph: BpmnGraph = {
      nodes: [
        { id: 'start', type: 'startEvent', label: 'Start', x: 0, y: 0,
          props: {} },
        { id: 'auditLoan', type: 'auditTask', label: 'Audit loan',
          x: 100, y: 0, props: { auditType: 'approval' } },
        { id: 'end', type: 'endEvent', label: 'End', x: 260, y: 0,
          props: {} },
      ],
      edges: [
        { id: 'f1', source: 'start', target: 'auditLoan' },
        { id: 'f2', source: 'auditLoan', target: 'end' },
      ],
    };
    const sim = new BpmnSimulation(auditGraph, {});
    for (let i = 0; i < 6 && !sim.state.done; i += 1) sim.step();
    expect(sim.state.done).toBe(true);
    expect(sim.state.visitedNodes).toContain('auditLoan');
  });
  it('condition hỏng: cảnh báo rõ thay vì treo awaitingChoice lặng (runtime-4)', () => {
    expect(isInvalidCondition('${amount >>== }')).toBe(true);
    expect(isInvalidCondition('amount.')).toBe(true);
    expect(isInvalidCondition('a..b')).toBe(true);
    expect(isInvalidCondition("${outcome == 'approve'}")).toBe(false);
    expect(isInvalidCondition('a.b.c')).toBe(false);
    const badGraph: BpmnGraph = {
      nodes: [
        { id: 'start', type: 'startEvent', label: 'Start', x: 0, y: 0, props: {} },
        { id: 'gw', type: 'exclusiveGateway', label: 'OK?', x: 100, y: 0, props: {} },
        { id: 'endA', type: 'endEvent', label: 'A', x: 200, y: 0, props: {} },
        { id: 'endB', type: 'endEvent', label: 'B', x: 200, y: 100, props: {} },
      ],
      edges: [
        { id: 'f1', source: 'start', target: 'gw' },
        { id: 'fA', source: 'gw', target: 'endA', condition: '${amount >>== }' },
        { id: 'fB', source: 'gw', target: 'endB', condition: '${amount <<== }' },
      ],
    };
    const sim = new BpmnSimulation(badGraph, { amount: 5 });
    sim.step(); // start -> gw
    sim.step(); // gw: condition hỏng
    expect(sim.state.awaitingChoice).not.toBeNull();
    expect(sim.state.warnings.length).toBeGreaterThan(0);
    expect(sim.state.log.some((entry) =>
      entry.note.includes('>>=='))).toBe(true);
  });
});
