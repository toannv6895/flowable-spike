import { describe, expect, it } from 'vitest';
import {
  CmmnGraph, defaultCmmnGraph, normalizeCmmnGraph,
} from './model';
import {
  cmmnGraphDiff, cmmnGraphToXml, cmmnLocalProblems, cmmnWhereUsed,
  cmmnXmlToGraph, parseMappings,
} from './xml';

/** Graph đủ 9 node type + nested stage/planFragment + entry/exit sentry. */
function fullGraph(): CmmnGraph {
  return {
    nodes: [
      {
        id: 'reviewStage', type: 'stage', label: 'Review', x: 60, y: 60,
        w: 700, h: 420,
        props: { autoComplete: true, completionCondition: '${reviewed}' },
      },
      {
        id: 'innerStage', type: 'stage', label: 'Inner', x: 100, y: 300,
        w: 320, h: 150, props: { parentId: 'reviewStage' },
      },
      {
        id: 'frag', type: 'planFragment', label: 'Fragment', x: 460, y: 300,
        w: 260, h: 150, props: { parentId: 'reviewStage' },
      },
      {
        id: 'startReview', type: 'userEventListener', label: 'Start review',
        x: 100, y: 120, props: { parentId: 'reviewStage', eventKey: 'startReviewEvent' },
      },
      {
        id: 'reviewLoan', type: 'humanTask', label: 'Review loan',
        x: 300, y: 120,
        props: {
          parentId: 'reviewStage', assignee: 'olivia', candidates: 'anna,bob',
          formKey: 'loanApplication', slaKey: 'loanApplicationSLA',
          required: true, manualActivation: true,
        },
      },
      {
        id: 'runProcess', type: 'processTask', label: 'Run process',
        x: 120, y: 340,
        props: {
          parentId: 'innerStage', processKey: 'loanProcess',
          mappingIn: 'amount=amount; customer=customerId',
          mappingOut: 'approved=approved', repeatable: true,
        },
      },
      {
        id: 'subCase', type: 'caseTask', label: 'Sub case', x: 480, y: 330,
        props: {
          parentId: 'frag', caseKey: 'subLoanCase', mappingIn: 'amount=amount',
          discretionary: true,
        },
      },
      {
        id: 'decide', type: 'decisionTask', label: 'Decide', x: 820, y: 120,
        props: {
          decisionKey: 'loanDecision', mappingIn: 'salary=salary',
          mappingOut: 'approved=approved', dataObjectKey: 'loanData',
          serviceKey: 'decisionService',
        },
      },
      {
        id: 'waitTimer', type: 'timerEvent', label: 'Wait 4h', x: 820, y: 260,
        props: { timerDuration: 'PT4H' },
      },
      {
        id: 'reviewed', type: 'milestone', label: 'Reviewed', x: 820, y: 380,
        props: {},
      },
    ],
    edges: [
      {
        id: 'sentry_start', kind: 'entry', source: 'startReview',
        target: 'reviewLoan', standardEvent: 'occur',
      },
      {
        id: 'sentry_decide', kind: 'entry', source: 'reviewLoan',
        target: 'decide', standardEvent: 'complete', condition: '${approved}',
        waypoints: [{ x: 760, y: 160 }],
      },
      {
        id: 'sentry_exitStage', kind: 'exit', source: 'waitTimer',
        target: 'reviewStage', standardEvent: 'occur',
      },
      {
        id: 'sentry_reviewed', kind: 'entry', source: 'decide',
        target: 'reviewed', standardEvent: 'complete',
      },
    ],
  };
}

describe('cmmnGraphToXml', () => {
  it('sinh CMMN XML: case id = key, plan model, planItem/definition, DI + label', async () => {
    const xml = await cmmnGraphToXml(defaultCmmnGraph(), 'loanCase', 'Loan');
    expect(xml).toContain('id="loanCase"');
    expect(xml).toContain('casePlanModel');
    expect(xml).toContain('id="planModel"');
    expect(xml).toContain('planItem');
    expect(xml).toContain('definitionRef="reviewLoan"');
    expect(xml).toContain('humanTask');
    expect(xml).toContain('flowable:assignee="olivia"');
    expect(xml).toContain('sr:reference');
    expect(xml).toContain('formKey="loanApplication"');
    expect(xml).toContain('slaKey="loanApplicationSLA"');
    expect(xml).toContain('userEventListener');
    expect(xml).toContain('milestone');
    expect(xml).toContain('entryCriterion');
    expect(xml).toContain('sentryRef="sentry_startReview"');
    expect(xml).toContain('sourceRef="pi_startReview"');
    expect(xml).toContain('<cmmn:standardEvent>occur</cmmn:standardEvent>');
    expect(xml).toContain('CMMNDiagram');
    expect(xml).toContain('CMMNShape');
    expect(xml).toContain('CMMNLabel');
    expect(xml).toContain('CMMNEdge');
  });

  it('đủ type: stage/planFragment lồng, process/case/decision refs + mapping, timer, discretionary', async () => {
    const xml = await cmmnGraphToXml(fullGraph(), 'loanCase', 'Loan');
    expect(xml).toContain('planFragment');
    expect(xml).toContain('processRef="loanProcess"');
    expect(xml).toContain('caseRef="subLoanCase"');
    expect(xml).toContain('decisionRef="loanDecision"');
    expect(xml).toContain('flowable:in source="amount" target="amount"');
    expect(xml).toContain('flowable:out source="approved" target="approved"');
    expect(xml).toContain('timerEventListener');
    expect(xml).toContain('PT4H');
    expect(xml).toContain('planningTable');
    expect(xml).toContain('discretionaryItem');
    expect(xml).toContain('definitionRef="subCase"');
    expect(xml).toContain('repetitionRule');
    expect(xml).toContain('requiredRule');
    expect(xml).toContain('manualActivationRule');
    expect(xml).toContain('exitCriterion');
    expect(xml).toContain('sentryRef="sentry_exitStage"');
    expect(xml).toContain('${approved}');
    expect(xml).toContain('completionCondition="${reviewed}"');
    expect(xml).toContain('candidateUsers="anna,bob"');
  });
});

describe('cmmnXmlToGraph', () => {
  it('roundtrip default graph giữ node/edge/props/parent', async () => {
    const graph = defaultCmmnGraph();
    const parsed = await cmmnXmlToGraph(
      await cmmnGraphToXml(graph, 'loanCase', 'Loan'),
    );
    expect(parsed.nodes.map((n) => n.id).sort())
      .toEqual(graph.nodes.map((n) => n.id).sort());
    expect(parsed.edges).toHaveLength(graph.edges.length);
    const task = parsed.nodes.find((n) => n.id === 'reviewLoan');
    expect(task?.props).toMatchObject({
      parentId: 'reviewStage', assignee: 'olivia',
      formKey: 'loanApplication', slaKey: 'loanApplicationSLA',
    });
    const edge = parsed.edges.find((e) => e.id === 'sentry_startReview');
    expect(edge).toMatchObject({
      kind: 'entry', source: 'startReview', target: 'reviewLoan',
      standardEvent: 'occur',
    });
  });

  it('roundtrip full graph: nested, refs, mapping, control, discretionary, exit, condition, waypoint', async () => {
    const graph = fullGraph();
    const parsed = await cmmnXmlToGraph(
      await cmmnGraphToXml(graph, 'loanCase', 'Loan'),
    );
    expect(parsed.nodes.map((n) => n.id).sort())
      .toEqual(graph.nodes.map((n) => n.id).sort());
    expect(parsed.edges.map((e) => e.id).sort())
      .toEqual(graph.edges.map((e) => e.id).sort());
    const byId = (id: string) => parsed.nodes.find((n) => n.id === id);
    expect(byId('innerStage')?.props.parentId).toBe('reviewStage');
    expect(byId('frag')?.type).toBe('planFragment');
    expect(byId('frag')?.props.parentId).toBe('reviewStage');
    expect(byId('runProcess')?.props).toMatchObject({
      parentId: 'innerStage', processKey: 'loanProcess',
      mappingIn: 'amount=amount; customer=customerId',
      mappingOut: 'approved=approved', repeatable: true,
    });
    expect(byId('subCase')?.props).toMatchObject({
      parentId: 'frag', caseKey: 'subLoanCase', discretionary: true,
    });
    expect(byId('decide')?.props).toMatchObject({
      decisionKey: 'loanDecision', dataObjectKey: 'loanData',
      serviceKey: 'decisionService',
    });
    expect(byId('reviewLoan')?.props).toMatchObject({
      candidates: 'anna,bob', required: true, manualActivation: true,
    });
    expect(byId('waitTimer')?.props.timerDuration).toBe('PT4H');
    expect(byId('reviewStage')?.props).toMatchObject({
      autoComplete: true, completionCondition: '${reviewed}',
    });
    expect(byId('reviewStage')?.w).toBe(700);
    const exit = parsed.edges.find((e) => e.id === 'sentry_exitStage');
    expect(exit).toMatchObject({
      kind: 'exit', source: 'waitTimer', target: 'reviewStage',
    });
    const decide = parsed.edges.find((e) => e.id === 'sentry_decide');
    expect(decide?.condition).toBe('${approved}');
    expect(decide?.waypoints).toEqual([{ x: 760, y: 160 }]);
  });

  it('import XML ngoài (không sr:reference) vẫn đọc refs chuẩn + flowable:in', async () => {
    const xml = `<?xml version="1.0" encoding="UTF-8"?>
<cmmn:definitions xmlns:cmmn="http://www.omg.org/spec/CMMN/20151109/MODEL"
  xmlns:flowable="http://flowable.org/cmmn" id="Definitions_x"
  targetNamespace="http://orchestrate.example/cmmn">
  <cmmn:case id="extCase" name="Ext">
    <cmmn:casePlanModel id="planModel" name="Ext">
      <cmmn:planItem id="pi_a" definitionRef="a">
        <cmmn:entryCriterion id="c1" sentryRef="s1" />
      </cmmn:planItem>
      <cmmn:planItem id="pi_b" definitionRef="b" />
      <cmmn:processTask id="a" name="A" processRef="extProcess">
        <cmmn:extensionElements>
          <flowable:in source="x" target="y" />
        </cmmn:extensionElements>
      </cmmn:processTask>
      <cmmn:humanTask id="b" name="B" flowable:assignee="anna" />
      <cmmn:sentry id="s1">
        <cmmn:planItemOnPart id="s1_on" sourceRef="pi_b">
          <cmmn:standardEvent>complete</cmmn:standardEvent>
        </cmmn:planItemOnPart>
        <cmmn:ifPart><cmmn:condition>\${ok}</cmmn:condition></cmmn:ifPart>
      </cmmn:sentry>
    </cmmn:casePlanModel>
  </cmmn:case>
</cmmn:definitions>`;
    const parsed = await cmmnXmlToGraph(xml);
    expect(parsed.nodes).toHaveLength(2);
    expect(parsed.nodes.find((n) => n.id === 'a')?.props).toMatchObject({
      processKey: 'extProcess', mappingIn: 'x=y',
    });
    expect(parsed.nodes.find((n) => n.id === 'b')?.props.assignee).toBe('anna');
    expect(parsed.edges[0]).toMatchObject({
      id: 's1', kind: 'entry', source: 'b', target: 'a',
      standardEvent: 'complete', condition: '${ok}',
    });
  });
});

describe('normalizeCmmnGraph / cmmnLocalProblems / helpers', () => {
  it('loại node type lạ, parent không phải container, edge trỏ node không tồn tại', () => {
    const normalized = normalizeCmmnGraph({
      nodes: [
        { id: 's', type: 'stage', label: 'S', x: 1, y: 2, props: {} },
        {
          id: 't', type: 'humanTask', label: 'T', x: 0, y: 0,
          assignee: 'olivia', props: { parentId: 'ghost' },
        },
        { id: 'x', type: 'unknownType', label: 'X', x: 0, y: 0, props: {} },
      ],
      edges: [
        { id: 'e1', kind: 'exit', source: 't', target: 's' },
        { id: 'e2', source: 't', target: 'x' },
      ],
    });
    expect(normalized?.nodes).toHaveLength(2);
    expect(normalized?.nodes.find((n) => n.id === 't')?.props.assignee)
      .toBe('olivia');
    expect(normalized?.nodes.find((n) => n.id === 't')?.props.parentId)
      .toBeUndefined();
    expect(normalized?.edges).toEqual([
      expect.objectContaining({ id: 'e1', kind: 'exit' }),
    ]);
    expect(normalizeCmmnGraph({ hello: true })).toBeNull();
  });

  it('báo thiếu ref đích, standardEvent lạ, sentry trùng', () => {
    const graph = fullGraph();
    graph.nodes.push({
      id: 'orphan', type: 'processTask', label: 'Orphan', x: 0, y: 600,
      props: {},
    });
    graph.edges.push({ ...graph.edges[0], id: 'dup' });
    graph.edges.push({
      id: 'bad', kind: 'entry', source: 'decide', target: 'reviewLoan',
      standardEvent: 'explode',
    });
    const problems = cmmnLocalProblems(graph);
    expect(problems.some((p) => p.includes('Orphan'))).toBe(true);
    expect(problems.some((p) => p.includes('bị trùng'))).toBe(true);
    expect(problems.some((p) => p.includes('explode'))).toBe(true);
    expect(cmmnLocalProblems(fullGraph())).toEqual([]);
  });

  it('parseMappings / whereUsed / diff', () => {
    expect(parseMappings('a=b; c = d ; broken')).toEqual([
      { source: 'a', target: 'b' }, { source: 'c', target: 'd' },
    ]);
    const used = cmmnWhereUsed(fullGraph());
    expect(used).toContainEqual({
      kind: 'process', key: 'loanProcess', nodeIds: ['runProcess'],
    });
    expect(used).toContainEqual({
      kind: 'form', key: 'loanApplication', nodeIds: ['reviewLoan'],
    });
    const after = fullGraph();
    after.nodes = after.nodes.filter((n) => n.id !== 'reviewed');
    after.edges = after.edges.filter((e) => e.id !== 'sentry_reviewed');
    const diff = cmmnGraphDiff(fullGraph(), after);
    expect(diff.some((d) => d.kind === 'remove' && d.label.includes('Reviewed')))
      .toBe(true);
  });
});
