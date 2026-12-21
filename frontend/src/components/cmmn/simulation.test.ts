import { describe, expect, it } from 'vitest';
import { CmmnGraph, defaultCmmnGraph } from './model';
import { CmmnSimulation, evalCmmnCondition } from './simulation';
import { layoutCmmnGraph } from './layout';

function caseGraph(): CmmnGraph {
  return {
    nodes: [
      {
        id: 'stage', type: 'stage', label: 'Review', x: 0, y: 0,
        w: 600, h: 400, props: { autoComplete: true },
      },
      {
        id: 'approve', type: 'userEventListener', label: 'Approve',
        x: 40, y: 80, props: { parentId: 'stage' },
      },
      {
        id: 'review', type: 'humanTask', label: 'Review loan',
        x: 240, y: 80, props: { parentId: 'stage', required: true },
      },
      {
        id: 'extra', type: 'humanTask', label: 'Extra check',
        x: 240, y: 220,
        props: { parentId: 'stage', discretionary: true },
      },
      {
        id: 'manual', type: 'humanTask', label: 'Manual',
        x: 440, y: 220,
        props: { parentId: 'stage', manualActivation: true },
      },
      {
        id: 'done', type: 'milestone', label: 'Reviewed',
        x: 700, y: 80, props: {},
      },
      {
        id: 'cancel', type: 'userEventListener', label: 'Cancel',
        x: 700, y: 220, props: {},
      },
    ],
    edges: [
      {
        id: 'e1', kind: 'entry', source: 'approve', target: 'review',
        standardEvent: 'occur', condition: '${approved}',
      },
      {
        id: 'e2', kind: 'entry', source: 'review', target: 'done',
        standardEvent: 'complete',
      },
      {
        id: 'e3', kind: 'exit', source: 'cancel', target: 'stage',
        standardEvent: 'occur',
      },
    ],
  };
}

describe('evalCmmnCondition', () => {
  it('biến, phủ định, so sánh, &&/||, thiếu biến -> null', () => {
    expect(evalCmmnCondition('${approved}', { approved: true })).toBe(true);
    expect(evalCmmnCondition('${!approved}', { approved: true })).toBe(false);
    expect(evalCmmnCondition('${amount >= 100}', { amount: 150 })).toBe(true);
    expect(evalCmmnCondition("${tier == 'low'}", { tier: 'low' })).toBe(true);
    expect(evalCmmnCondition('${a && b}', { a: true, b: false })).toBe(false);
    expect(evalCmmnCondition('${a || b}', { a: false, b: true })).toBe(true);
    expect(evalCmmnCondition('${missing}', {})).toBeNull();
    expect(evalCmmnCondition(undefined, {})).toBeNull();
  });
});

describe('CmmnSimulation', () => {
  it('available/active/completed: user event trigger + condition biến', () => {
    const sim = new CmmnSimulation(caseGraph(), { approved: true });
    expect(sim.state.status.stage).toBe('active');
    expect(sim.state.status.approve).toBe('available');
    expect(sim.state.status.review).toBe('waiting');
    expect(sim.state.status.extra).toBe('available');
    expect(sim.state.status.manual).toBe('available');

    sim.trigger('approve');
    expect(sim.state.status.approve).toBe('completed');
    expect(sim.state.status.review).toBe('active');
    expect(sim.state.firedEdges).toContain('e1');

    sim.step();
    expect(sim.state.status.review).toBe('completed');
    expect(sim.state.status.done).toBe('active');
    expect(sim.state.status.stage).toBe('completed');

    sim.step();
    expect(sim.state.status.done).toBe('completed');
    expect(sim.state.log.some((entry) => entry.label === 'Reviewed')).toBe(true);
  });

  it('condition false/thiếu biến thì entry sentry không kích hoạt', () => {
    const sim = new CmmnSimulation(caseGraph(), { approved: false });
    sim.trigger('approve');
    expect(sim.state.status.review).toBe('waiting');
    sim.setVariables({ approved: true });
    expect(sim.state.status.review).toBe('active');
  });

  it('discretionary/manual: available -> trigger plan -> active -> completed', () => {
    const sim = new CmmnSimulation(caseGraph(), { approved: true });
    sim.trigger('extra');
    expect(sim.state.status.extra).toBe('active');
    sim.trigger('manual');
    expect(sim.state.status.manual).toBe('active');
    sim.step();
    expect(sim.state.status.extra).toBe('completed');
    expect(sim.state.status.manual).toBe('completed');
  });

  it('exit sentry terminate stage + con; reset khôi phục', () => {
    const sim = new CmmnSimulation(caseGraph(), { approved: true });
    sim.trigger('cancel');
    expect(sim.state.status.stage).toBe('terminated');
    expect(sim.state.status.review).toBe('terminated');
    expect(sim.state.firedEdges).toContain('e3');
    sim.reset({ approved: true });
    expect(sim.state.status.stage).toBe('active');
    expect(sim.state.stepCount).toBe(0);
  });

  it('completionCondition kết thúc stage theo biến', () => {
    const graph = caseGraph();
    graph.nodes[0].props = { completionCondition: '${reviewed}' };
    const sim = new CmmnSimulation(graph, { reviewed: false });
    sim.step();
    expect(sim.state.status.stage).toBe('active');
    sim.setVariables({ reviewed: true });
    sim.step();
    expect(sim.state.status.stage).toBe('completed');
  });

  it('default graph chạy tới milestone', () => {
    const sim = new CmmnSimulation(defaultCmmnGraph(), {});
    sim.trigger('startReview');
    expect(sim.state.status.reviewLoan).toBe('active');
    sim.step();
    sim.step();
    expect(sim.state.status.reviewed).toBe('completed');
  });
});

describe('layoutCmmnGraph', () => {
  it('stage ôm con, rank theo entry sentry, discretionary hàng dưới', () => {
    const boxes = layoutCmmnGraph(caseGraph());
    const stage = boxes.stage;
    for (const id of ['approve', 'review', 'extra', 'manual']) {
      expect(boxes[id].x).toBeGreaterThanOrEqual(stage.x);
      expect(boxes[id].y).toBeGreaterThanOrEqual(stage.y);
      expect(boxes[id].x + boxes[id].w).toBeLessThanOrEqual(stage.x + stage.w);
      expect(boxes[id].y + boxes[id].h).toBeLessThanOrEqual(stage.y + stage.h);
    }
    expect(boxes.review.x).toBeGreaterThan(boxes.approve.x);
    expect(boxes.extra.y).toBeGreaterThan(boxes.review.y);
    expect(boxes.done.x).toBeGreaterThan(stage.x + stage.w);
    // Không chồng nhau trong stage (trừ container).
    const ids = ['approve', 'review', 'extra', 'manual'];
    for (let i = 0; i < ids.length; i += 1) {
      for (let j = i + 1; j < ids.length; j += 1) {
        const a = boxes[ids[i]];
        const b = boxes[ids[j]];
        const overlap = a.x < b.x + b.w && b.x < a.x + a.w
          && a.y < b.y + b.h && b.y < a.y + a.h;
        expect(overlap).toBe(false);
      }
    }
  });
});

describe('CmmnSimulation timer trigger', () => {
  it('timerEvent available trong triggers, trigger kích entry sentry', () => {
    const graph: CmmnGraph = {
      nodes: [
        {
          id: 'slaTimer', type: 'timerEvent', label: 'SLA timer',
          x: 0, y: 0, props: { timerDuration: 'PT4H' },
        },
        {
          id: 'escalate', type: 'humanTask', label: 'Escalate',
          x: 200, y: 0, props: {},
        },
      ],
      edges: [{
        id: 'e1', kind: 'entry', source: 'slaTimer', target: 'escalate',
        standardEvent: 'occur',
      }],
    };
    const sim = new CmmnSimulation(graph, {});
    expect(sim.state.triggers).toEqual([
      { nodeId: 'slaTimer', label: 'SLA timer', kind: 'timer' },
    ]);
    expect(sim.state.status.escalate).toBe('waiting');
    sim.trigger('slaTimer');
    expect(sim.state.status.slaTimer).toBe('completed');
    expect(sim.state.status.escalate).toBe('active');
    expect(sim.state.triggers).toEqual([]);
    expect(sim.state.log.some((l) => l.note.includes('Hết giờ chờ'))).toBe(true);
  });
});

describe('CmmnSimulation auditTask', () => {
  it('auditTask active rồi step tự hoàn thành', () => {
    const graph: CmmnGraph = {
      nodes: [
        { id: 'auditCaseTask', type: 'auditTask', label: 'Audit case',
          x: 0, y: 0, props: { auditType: 'case' } },
        { id: 'main', type: 'humanTask', label: 'Main', x: 200, y: 0,
          props: { assignee: 'olivia' } },
      ],
      edges: [],
    };
    const sim = new CmmnSimulation(graph, {});
    expect(sim.state.status.auditCaseTask).toBe('active');
    sim.step();
    expect(sim.state.status.auditCaseTask).toBe('completed');
  });
});
