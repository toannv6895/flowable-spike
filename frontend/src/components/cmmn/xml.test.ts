import { describe, expect, it } from 'vitest';
import {
  CmmnGraph, defaultCmmnGraph, normalizeCmmnGraph,
} from './model';
import {
  cmmnDetailedDiff, cmmnGraphDiff, cmmnGraphToXml, cmmnLocalProblemItems,
  cmmnLocalProblems, cmmnWhereUsed, cmmnXmlToGraph, parseMappings,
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

describe('CMMN parity: completion/case props/planning table/validate/diff', () => {
  it('completionCondition sinh exit sentry thật + import khôi phục, không edge ma', async () => {
    const xml = await cmmnGraphToXml(fullGraph(), 'loanCase', 'Loan');
    expect(xml).toContain('id="reviewStage_completionSentry"');
    expect(xml).toContain('exitCriterion');
    expect(xml).toContain('sentryRef="reviewStage_completionSentry"');
    const parsed = await cmmnXmlToGraph(xml);
    expect(parsed.nodes.find((n) => n.id === 'reviewStage')
      ?.props.completionCondition).toBe('${reviewed}');
    expect(parsed.edges.some((e) => e.id.includes('completionSentry')))
      .toBe(false);
    expect(parsed.edges).toHaveLength(fullGraph().edges.length);
  });

  it('case props + data contract + node props mới roundtrip XML', async () => {
    const graph = fullGraph();
    graph.caseProps = {
      securityPolicyKey: 'loanPolicy', sequenceKey: 'caseSeq',
      businessStatus: 'IN_REVIEW', caseViewPageKey: 'loanCaseView',
      initiator: 'initiator', candidateStarterGroups: 'sales,ops',
      category: 'lending', documentation: 'Case vay',
    };
    graph.variables = [
      { name: 'approved', type: 'boolean', required: true },
      { name: 'amount', type: 'number' },
    ];
    graph.nodes.find((n) => n.id === 'reviewLoan')!.props = {
      ...graph.nodes.find((n) => n.id === 'reviewLoan')!.props,
      securityPolicyKey: 'taskPolicy', sequenceKey: 'taskSeq',
      businessStatus: 'REVIEWING', caseViewPageKey: 'reviewPage',
      category: 'review',
    };
    const xml = await cmmnGraphToXml(graph, 'loanCase', 'Loan');
    expect(xml).toContain('securityPolicyKey="loanPolicy"');
    expect(xml).toContain('candidateStarterGroups="sales,ops"');
    expect(xml).toContain('dataContract="approved:boolean*; amount:number"');
    const parsed = await cmmnXmlToGraph(xml);
    expect(parsed.caseProps).toMatchObject({
      securityPolicyKey: 'loanPolicy', initiator: 'initiator',
      category: 'lending', documentation: 'Case vay',
    });
    expect(parsed.variables).toEqual(graph.variables);
    expect(parsed.nodes.find((n) => n.id === 'reviewLoan')?.props)
      .toMatchObject({
        securityPolicyKey: 'taskPolicy', businessStatus: 'REVIEWING',
        caseViewPageKey: 'reviewPage', category: 'review',
      });
    const normalized = normalizeCmmnGraph(JSON.parse(JSON.stringify(graph)));
    expect(normalized?.caseProps?.sequenceKey).toBe('caseSeq');
    expect(normalized?.variables).toHaveLength(2);
  });

  it('planningTable lồng humanTask: export vào humanTask, import không bỏ qua', async () => {
    const graph = fullGraph();
    const sub = graph.nodes.find((n) => n.id === 'subCase')!;
    sub.props.discretionaryParentId = 'reviewLoan';
    const xml = await cmmnGraphToXml(graph, 'loanCase', 'Loan');
    const humanTaskXml = xml.slice(xml.indexOf('id="reviewLoan"'));
    expect(humanTaskXml.indexOf('planningTable'))
      .toBeLessThan(humanTaskXml.indexOf('</cmmn:humanTask>'));
    const parsed = await cmmnXmlToGraph(xml);
    expect(parsed.nodes.find((n) => n.id === 'subCase')?.props)
      .toMatchObject({
        discretionary: true, discretionaryParentId: 'reviewLoan',
        parentId: 'frag',
      });

    // XML ngoài: planningTable lồng humanTask + table lồng table.
    const external = `<?xml version="1.0" encoding="UTF-8"?>
<cmmn:definitions xmlns:cmmn="http://www.omg.org/spec/CMMN/20151109/MODEL"
  id="Definitions_x" targetNamespace="http://orchestrate.example/cmmn">
  <cmmn:case id="extCase" name="Ext">
    <cmmn:casePlanModel id="planModel" name="Ext">
      <cmmn:planItem id="pi_host" definitionRef="host" />
      <cmmn:humanTask id="host" name="Host">
        <cmmn:planningTable id="host_table">
          <cmmn:discretionaryItem id="di_extra" definitionRef="extra" />
          <cmmn:planningTable id="nested_table">
            <cmmn:discretionaryItem id="di_deep" definitionRef="deep" />
          </cmmn:planningTable>
        </cmmn:planningTable>
      </cmmn:humanTask>
      <cmmn:humanTask id="extra" name="Extra" />
      <cmmn:milestone id="deep" name="Deep" />
    </cmmn:casePlanModel>
  </cmmn:case>
</cmmn:definitions>`;
    const imported = await cmmnXmlToGraph(external);
    expect(imported.nodes.map((n) => n.id).sort())
      .toEqual(['deep', 'extra', 'host']);
    expect(imported.nodes.find((n) => n.id === 'extra')?.props)
      .toMatchObject({ discretionary: true, discretionaryParentId: 'host' });
    expect(imported.nodes.find((n) => n.id === 'deep')?.props)
      .toMatchObject({ discretionary: true, discretionaryParentId: 'host' });
  });

  it('sentry source discretionary giữ qua sr attr riêng + bản cũ vẫn đọc', async () => {
    const graph = fullGraph();
    graph.edges.push({
      id: 'sentry_disc', kind: 'entry', source: 'subCase',
      target: 'reviewed', standardEvent: 'complete',
      condition: '${ok}',
    });
    const xml = await cmmnGraphToXml(graph, 'loanCase', 'Loan');
    expect(xml).toContain('sentrySourceId="subCase"');
    expect(xml).toContain('sentryStandardEvent="complete"');
    const parsed = await cmmnXmlToGraph(xml);
    expect(parsed.edges.find((e) => e.id === 'sentry_disc')).toMatchObject({
      source: 'subCase', target: 'reviewed', condition: '${ok}',
      standardEvent: 'complete',
    });
  });

  it('validate client format reference/timer/condition/mapping/contract', () => {
    const graph = fullGraph();
    const task = graph.nodes.find((n) => n.id === 'reviewLoan')!;
    task.props.formKey = 'bad key!';
    task.props.assignee = 'bad user!';
    task.props.mappingIn = 'not-a-mapping';
    graph.nodes.find((n) => n.id === 'waitTimer')!.props.timerDuration = '4h';
    graph.caseProps = { initiator: 'bad initiator', sequenceKey: 'bad seq' };
    graph.variables = [
      { name: 'amount', type: 'money' }, { name: 'amount' },
    ];
    graph.edges[0].condition = 'approved ==';
    const items = cmmnLocalProblemItems(graph);
    const messages = items.map((i) => i.message).join('\n');
    expect(messages).toContain('sai format key');
    expect(messages).toContain('assignee');
    expect(messages).toContain('mapping in');
    expect(messages).toContain('ISO-8601');
    expect(messages).toContain('initiator');
    expect(messages).toContain('type lạ');
    expect(messages).toContain('bị trùng');
    expect(messages).toContain('sai format điều kiện');
    expect(items.some((i) => i.nodeId === 'reviewLoan')).toBe(true);
    expect(items.some((i) => i.edgeId === 'sentry_start')).toBe(true);
  });

  it('where-used mở rộng + detailed diff ghost/field/case', () => {
    const graph = fullGraph();
    graph.caseProps = {
      securityPolicyKey: 'loanPolicy', candidateStarterGroups: 'sales,ops',
      initiator: 'initiator',
    };
    graph.variables = [{ name: 'approved', type: 'boolean' }];
    const used = cmmnWhereUsed(graph);
    expect(used).toContainEqual(
      { kind: 'security', key: 'loanPolicy', nodeIds: [] });
    expect(used).toContainEqual(
      { kind: 'starterGroup', key: 'sales', nodeIds: [] });
    expect(used.some((u) => u.kind === 'variable' && u.key === 'approved'))
      .toBe(true);

    const after = fullGraph();
    after.nodes = after.nodes.filter((n) => n.id !== 'reviewed');
    after.edges = after.edges.filter((e) => e.id !== 'sentry_reviewed');
    after.nodes.find((n) => n.id === 'reviewLoan')!.props.formKey = 'newForm';
    after.caseProps = { category: 'lending' };
    const diff = cmmnDetailedDiff(graph, after);
    const removed = diff.find((d) => d.kind === 'remove' && d.ghost);
    expect(removed?.ghost).toMatchObject({ id: 'reviewed', type: 'milestone' });
    expect(diff.some((d) => d.kind === 'change'
      && d.label.includes('formKey'))).toBe(true);
    expect(diff.some((d) => d.label.startsWith('Case:'))).toBe(true);
  });
});
