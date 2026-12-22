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
    expect(xml).toContain('candidateGroups="anna,bob"');
  });

  it('automationKind không delegate vẫn sinh lifecycleAutomationTask + sr props', async () => {
    const graph: CmmnGraph = {
      nodes: [
        { id: 'stage1', type: 'stage', label: 'Stage', x: 0, y: 0,
          w: 460, h: 320, props: {} },
        { id: 'doc', type: 'serviceTask', label: 'Generate document',
          x: 40, y: 70, props: { parentId: 'stage1',
            automationKind: 'generateDocument',
            documentTemplate: 'loanContract',
            documentTemplateKey: 'acceptanceLetter',
            documentOutputFormat: 'pdf',
            documentOutputVariable: 'documentId',
            documentName: 'Acceptance ${customerName}' } },
        { id: 'approve', type: 'humanTask', label: 'Approval', x: 40, y: 170,
          props: { parentId: 'stage1', assigneeType: 'expression',
            assigneeExpression: 'managerId', assignee: '${managerId}',
            approvalLinkEnabled: false } },
      ],
      edges: [],
    };
    const xml = await cmmnGraphToXml(graph, 'loanCase', 'Loan Case');
    expect(xml).toContain('delegateExpression="${lifecycleAutomationTask}"');
    expect(xml).toContain('automationKind="generateDocument"');
    expect(xml).toContain('documentTemplate="loanContract"');
    expect(xml).toContain('documentTemplateKey="acceptanceLetter"');
    expect(xml).toContain('documentOutputFormat="pdf"');
    expect(xml).toContain('documentOutputVariable="documentId"');
    expect(xml).toContain('documentName="Acceptance ${customerName}"');
    expect(xml).toContain('assigneeType="expression"');
    expect(xml).toContain('assigneeExpression="managerId"');
    expect(xml).toContain('approvalLinkEnabled="false"');
    const back = await cmmnXmlToGraph(xml);
    expect(back.nodes.find((n) => n.id === 'doc')?.props).toMatchObject({
      automationKind: 'generateDocument', documentTemplate: 'loanContract',
      documentTemplateKey: 'acceptanceLetter', documentOutputFormat: 'pdf',
      documentOutputVariable: 'documentId',
      documentName: 'Acceptance ${customerName}',
      delegateExpression: '${lifecycleAutomationTask}',
    });
    expect(back.nodes.find((n) => n.id === 'approve')?.props).toMatchObject({
      assigneeType: 'expression', assigneeExpression: 'managerId',
      assignee: '${managerId}', approvalLinkEnabled: false,
    });
    // Routing thiếu key/expression bị validate; automation không bị báo thiếu delegate.
    const bad: CmmnGraph = { nodes: [
      { id: 'a', type: 'humanTask', label: 'A', x: 0, y: 0,
        props: { assigneeType: 'decision', assignee: '${routingAssignee}' } },
      { id: 'b', type: 'serviceTask', label: 'B', x: 0, y: 0,
        props: { automationKind: 'updateVariables',
          updateVariables: 'status=updated' } },
    ], edges: [] };
    const problems = cmmnLocalProblems(bad).join('\n');
    expect(problems).toContain('routing decision key');
    expect(problems).not.toContain('chưa có service/delegate');
  });
});

describe('cmmnGraphToXml fallback tenant (IDREF32)', () => {
  it('processTask fallback=true chỉ tenant default, false ngoài default', async () => {
    const graph = fullGraph();
    const defaultXml = await cmmnGraphToXml(graph, 'loanCase', 'Loan',
      'default');
    expect(defaultXml).toContain('fallbackToDefaultTenant="true"');
    const tenantXml = await cmmnGraphToXml(graph, 'loanCase', 'Loan',
      'tenant-b');
    expect(tenantXml).toContain('fallbackToDefaultTenant="false"');
    expect(tenantXml).not.toContain('fallbackToDefaultTenant="true"');
    // IDREF40: không truyền tenant = fail-closed false, không
    // legacy true (caller quên truyền ở non-default không sinh
    // XML xuyên tenant).
    const legacyXml = await cmmnGraphToXml(graph, 'loanCase', 'Loan');
    expect(legacyXml).toContain('fallbackToDefaultTenant="false"');
    expect(legacyXml).not.toContain('fallbackToDefaultTenant="true"');
    // IDREF46: tenant rỗng (ô tenant xoá được/localStorage cũ)
    // nhất quán default như header API, không sinh false.
    const emptyXml = await cmmnGraphToXml(graph, 'loanCase', 'Loan', '');
    expect(emptyXml).toContain('fallbackToDefaultTenant="true"');
    const blankXml = await cmmnGraphToXml(graph, 'loanCase', 'Loan', '  ');
    expect(blankXml).toContain('fallbackToDefaultTenant="true"');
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
  it('content hỏng một phần không crash: node/edge null, NaN, props mảng', () => {
    expect(normalizeCmmnGraph({ nodes: [null], edges: [] })).toBeNull();
    const g = normalizeCmmnGraph({
      nodes: [null, 'junk', {
        id: 't', type: 'humanTask', label: { bad: true },
        x: 'abc', y: {}, w: 'x', props: [1, 2],
      }],
      edges: [null, { id: 'e', source: 't', target: 't' }],
      sentries: [null],
    });
    expect(g?.nodes).toHaveLength(1);
    expect(Number.isFinite(g?.nodes[0].x)).toBe(true);
    expect(Number.isFinite(g?.nodes[0].y)).toBe(true);
    expect(g?.nodes[0].props).toEqual({});
    expect(g?.edges).toEqual([]);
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
      .toMatchObject({
        discretionary: true, discretionaryParentId: 'host',
        planningTableId: 'nested_table', planningTableParentId: 'host',
      });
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
    expect(messages).toContain('có kiểu lạ');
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

describe('diff normalization (mode switch is not an edit)', () => {
  it('canvas round-trip defaults produce no diff', () => {
    const lifecycle = {
      nodes: [
        { id: 'stage1', type: 'stage', label: 'Stage', x: 100, y: 80,
          props: {} },
        { id: 'task1', type: 'humanTask', label: 'Việc', x: 140, y: 140,
          props: { parentId: 'stage1' } },
        { id: 'mile1', type: 'milestone', label: 'Mốc', x: 340, y: 140,
          props: { parentId: 'stage1' } },
      ],
      edges: [{ id: 'e1', kind: 'entry', source: 'task1', target: 'mile1' }],
    } as unknown as CmmnGraph;
    const canvas = {
      nodes: [
        { id: 'stage1', type: 'stage', label: 'Stage', x: 100, y: 80,
          w: 460, h: 300, props: { parentId: undefined } },
        { id: 'task1', type: 'humanTask', label: 'Việc', x: 140, y: 140,
          props: { parentId: 'stage1', discretionary: false } },
        { id: 'mile1', type: 'milestone', label: 'Mốc', x: 340, y: 140,
          props: { parentId: 'stage1' } },
      ],
      edges: [{ id: 'e1', kind: 'entry', source: 'task1', target: 'mile1',
        standardEvent: 'complete', label: '', condition: '' }],
    } as unknown as CmmnGraph;
    expect(cmmnDetailedDiff(lifecycle, canvas)).toEqual([]);
  });

  it('local problems flag malformed sentry condition', () => {
    const graph = {
      nodes: [
        { id: 'stage1', type: 'stage', label: 'Stage', x: 0, y: 0,
          props: {} },
        { id: 'task1', type: 'humanTask', label: 'Việc', x: 0, y: 0,
          props: { parentId: 'stage1', assignee: 'olivia',
            lifecycleCondition: '${approved &&}' } },
      ],
      edges: [],
    } as unknown as CmmnGraph;
    expect(cmmnLocalProblemItems(graph).some(
      (item) => item.message.includes('sai format điều kiện'))).toBe(true);
  });

  it('entry condition and its sentry edge are one problem row', () => {
    const graph = {
      nodes: [
        { id: 'stage1', type: 'stage', label: 'Stage', x: 0, y: 0,
          props: {} },
        { id: 'task1', type: 'humanTask', label: 'Việc', x: 0, y: 0,
          props: { parentId: 'stage1', assignee: 'olivia',
            lifecycleCondition: '${approved &&}' } },
      ],
      edges: [{ id: 'e1', kind: 'entry', source: 'stage1',
        target: 'task1', standardEvent: 'complete', label: '',
        condition: '${approved &&}' }],
    } as unknown as CmmnGraph;
    const rows = cmmnLocalProblemItems(graph).filter(
      (item) => item.message.includes('sai format điều kiện'));
    expect(rows).toHaveLength(1);
  });
});

describe('CMMN elements bổ sung: task variants/listeners/caseFileItem', () => {
  function extraGraph(): CmmnGraph {
    return {
      nodes: [
        { id: 'plain', type: 'task', label: 'Manual', x: 80, y: 80, props: {} },
        {
          id: 'svc', type: 'serviceTask', label: 'Lookup', x: 280, y: 80,
          props: { serviceKey: 'customerService', blocking: false },
        },
        {
          id: 'scr', type: 'scriptTask', label: 'Calc', x: 480, y: 80,
          props: { scriptFormat: 'groovy', script: 'execution.setVariable("x", 1)' },
        },
        {
          id: 'http', type: 'httpTask', label: 'Call API', x: 680, y: 80,
          props: {
            httpMethod: 'POST', httpUrl: 'https://api.example.com/${loanId}',
            httpHeaders: 'Content-Type: application/json',
            httpBody: '{"id": ${loanId}}',
          },
        },
        {
          id: 'sig', type: 'signalEventListener', label: 'Signal', x: 80, y: 240,
          props: { signalRef: 'loanSignal' },
        },
        {
          id: 'varL', type: 'variableEventListener', label: 'Var', x: 280, y: 240,
          props: { variableName: 'approved', variableChangeType: 'update' },
        },
        {
          id: 'gen', type: 'genericEventListener', label: 'Event', x: 480, y: 240,
          props: {
            eventKey: 'loanApproved', channelKey: 'loanInbound',
            correlation: 'loanId=${loanId}', mappingOut: 'approvedBy=approvedBy',
          },
        },
        {
          id: 'doc', type: 'caseFileItem', label: 'Loan doc', x: 680, y: 240,
          props: {
            definitionType: 'CMISDocument', multiplicity: 'ZeroOrMore',
            dataObjectKey: 'loanDocument',
          },
        },
        {
          id: 'human', type: 'humanTask', label: 'Review', x: 880, y: 160,
          props: { assignee: 'olivia', blocking: false },
        },
      ],
      edges: [
        {
          id: 'sentry_sig', kind: 'entry', source: 'sig', target: 'human',
          standardEvent: 'occur',
        },
        {
          id: 'sentry_doc', kind: 'entry', source: 'doc', target: 'human',
          standardEvent: 'create',
        },
        {
          id: 'sentry_todoc', kind: 'entry', source: 'plain', target: 'doc',
          standardEvent: 'complete',
        },
      ],
    };
  }

  it('export: flowable:type/attr/extension + caseFileModel, không planItem cho caseFileItem', async () => {
    const xml = await cmmnGraphToXml(extraGraph(), 'extraCase', 'Extra');
    expect(xml).toContain('<cmmn:task id="plain"');
    expect(xml).not.toContain('id="plain" flowable:type');
    expect(xml).toContain('flowable:type="java"');
    expect(xml).toContain('flowable:delegateExpression="${serviceRegistryTask}"');
    expect(xml).toContain('flowable:type="script"');
    expect(xml).toContain('flowable:scriptFormat="groovy"');
    expect(xml).toContain('<flowable:script>');
    expect(xml).toContain('flowable:type="http"');
    expect(xml).toContain('name="requestMethod"');
    expect(xml).toContain('name="requestUrl"');
    expect(xml).toContain('flowable:signalRef="loanSignal"');
    expect(xml).toContain('flowable:variableName="approved"');
    expect(xml).toContain('flowable:variableChangeType="update"');
    expect(xml).toContain('<flowable:eventType>loanApproved</flowable:eventType>');
    expect(xml).toContain('<flowable:channelKey>loanInbound</flowable:channelKey>');
    expect(xml).toContain('eventCorrelationParameter');
    expect(xml).toContain('eventOutParameter');
    expect(xml).toContain('<cmmn:caseFileModel');
    expect(xml).toContain('<cmmn:caseFileItem id="doc"');
    expect(xml).toContain('multiplicity="ZeroOrMore"');
    expect(xml).toContain('<cmmn:caseFileItemDefinition id="doc_definition"');
    expect(xml).not.toContain('definitionRef="doc"');
    expect(xml).toContain('<cmmn:caseFileItemOnPart');
    expect(xml).toContain('isBlocking="false"');
  });

  it('roundtrip giữ type/props/edge của mọi type mới', async () => {
    const xml = await cmmnGraphToXml(extraGraph(), 'extraCase', 'Extra');
    const back = await cmmnXmlToGraph(xml);
    const byId = new Map(back.nodes.map((n) => [n.id, n]));
    expect(byId.get('plain')?.type).toBe('task');
    expect(byId.get('svc')).toMatchObject({
      type: 'serviceTask',
      props: { serviceKey: 'customerService', blocking: false },
    });
    expect(byId.get('scr')).toMatchObject({
      type: 'scriptTask',
      props: {
        scriptFormat: 'groovy',
        script: 'execution.setVariable("x", 1)',
      },
    });
    expect(byId.get('http')).toMatchObject({
      type: 'httpTask',
      props: {
        httpMethod: 'POST', httpUrl: 'https://api.example.com/${loanId}',
        httpHeaders: 'Content-Type: application/json',
        httpBody: '{"id": ${loanId}}',
      },
    });
    expect(byId.get('sig')).toMatchObject({
      type: 'signalEventListener', props: { signalRef: 'loanSignal' },
    });
    expect(byId.get('varL')).toMatchObject({
      type: 'variableEventListener',
      props: { variableName: 'approved', variableChangeType: 'update' },
    });
    expect(byId.get('gen')).toMatchObject({
      type: 'genericEventListener',
      props: {
        eventKey: 'loanApproved', channelKey: 'loanInbound',
        correlation: 'loanId=${loanId}', mappingOut: 'approvedBy=approvedBy',
      },
    });
    expect(byId.get('doc')).toMatchObject({
      type: 'caseFileItem',
      props: {
        definitionType: 'CMISDocument', multiplicity: 'ZeroOrMore',
        dataObjectKey: 'loanDocument',
      },
    });
    expect(byId.get('human')?.props.blocking).toBe(false);
    expect(back.edges.map((e) => e.id).sort())
      .toEqual(['sentry_doc', 'sentry_sig', 'sentry_todoc']);
    expect(back.edges.find((e) => e.id === 'sentry_doc'))
      .toMatchObject({ source: 'doc', target: 'human', standardEvent: 'create' });
    expect(back.edges.find((e) => e.id === 'sentry_todoc'))
      .toMatchObject({ source: 'plain', target: 'doc' });
  });

  it('import XML ngoài: task flowable:type + eventListener attr phân loại đúng', async () => {
    const xml = `<?xml version="1.0" encoding="UTF-8"?>
<definitions xmlns="http://www.omg.org/spec/CMMN/20151109/MODEL"
  xmlns:flowable="http://flowable.org/cmmn" targetNamespace="http://x">
  <case id="c1"><casePlanModel id="planModel">
    <planItem id="pi_a" definitionRef="a"/>
    <planItem id="pi_b" definitionRef="b"/>
    <planItem id="pi_c" definitionRef="c"/>
    <task id="a" name="A" flowable:type="java" flowable:class="com.example.Delegate"/>
    <eventListener id="b" name="B" flowable:signalRef="mySignal"/>
    <eventListener id="c" name="C">
      <extensionElements>
        <flowable:eventType>orderCreated</flowable:eventType>
        <flowable:channelKey>orderInbound</flowable:channelKey>
      </extensionElements>
    </eventListener>
  </casePlanModel></case>
</definitions>`;
    const graph = await cmmnXmlToGraph(xml);
    const byId = new Map(graph.nodes.map((n) => [n.id, n]));
    expect(byId.get('a')).toMatchObject({
      type: 'serviceTask', props: { className: 'com.example.Delegate' },
    });
    expect(byId.get('b')).toMatchObject({
      type: 'signalEventListener', props: { signalRef: 'mySignal' },
    });
    expect(byId.get('c')).toMatchObject({
      type: 'genericEventListener',
      props: { eventKey: 'orderCreated', channelKey: 'orderInbound' },
    });
  });

  it('validate client: thiếu config type mới + caseFileItem cảnh báo deploy chặn', () => {
    const graph: CmmnGraph = {
      nodes: [
        { id: 'svc', type: 'serviceTask', label: 'Svc', x: 0, y: 0, props: {} },
        { id: 'scr', type: 'scriptTask', label: 'Scr', x: 0, y: 0, props: {} },
        { id: 'http', type: 'httpTask', label: 'Http', x: 0, y: 0, props: {} },
        { id: 'sig', type: 'signalEventListener', label: 'Sig', x: 0, y: 0, props: {} },
        { id: 'varL', type: 'variableEventListener', label: 'Var', x: 0, y: 0, props: {} },
        { id: 'gen', type: 'genericEventListener', label: 'Gen', x: 0, y: 0, props: {} },
        { id: 'doc', type: 'caseFileItem', label: 'Doc', x: 0, y: 0, props: {} },
        {
          id: 'timer', type: 'timerEvent', label: 'Timer', x: 0, y: 0,
          props: { timerDuration: 'PT1H', timerCycle: 'every hour' },
        },
      ],
      edges: [],
    };
    const problems = cmmnLocalProblems(graph).join('\n');
    expect(problems).toContain('Service task "Svc"');
    expect(problems).toContain('Việc script "Scr"');
    expect(problems).toContain('Việc HTTP "Http"');
    expect(problems).toContain('Signal event "Sig"');
    expect(problems).toContain('Variable event "Var"');
    expect(problems).toContain('Event listener "Gen"');
    expect(problems).toContain('Vẫn triển khai được');
    expect(problems).not.toContain('deploy sẽ bị chặn');
    expect(problems).toContain('repeating interval');
    // normalize giữ type mới
    const normalized = normalizeCmmnGraph(graph);
    expect(normalized?.nodes).toHaveLength(8);
  });
});

describe('applicability + completion-neutral + case roles', () => {
  const graph: CmmnGraph = {
    nodes: [
      {
        id: 'stage1', type: 'stage', label: 'Review', x: 60, y: 60,
        w: 640, h: 360, props: { autoComplete: true },
      },
      {
        id: 'main', type: 'humanTask', label: 'Main review', x: 120, y: 140,
        props: {
          parentId: 'stage1', assignee: 'olivia',
          completionNeutralRule: '${optional}',
        },
      },
      {
        id: 'extra', type: 'humanTask', label: 'Extra check', x: 340, y: 140,
        props: {
          parentId: 'stage1', discretionary: true,
          applicabilityRule: '${amount > 1000}',
        },
      },
    ],
    edges: [],
    caseProps: {
      caseRoles: 'reviewer:loan-reviewers,ops; approver',
    },
  };

  it('export applicabilityRule/completionNeutralRule/caseRoles', async () => {
    const xml = await cmmnGraphToXml(graph, 'loanCase', 'Loan');
    expect(xml).toContain('<cmmn:applicabilityRule id="extra_applicability">');
    expect(xml).toContain('${amount &gt; 1000}');
    expect(xml).toContain('applicabilityRuleRefs="extra_applicability"');
    expect(xml).toContain('<cmmn:completionNeutralRule>');
    expect(xml).toContain('${optional}');
    expect(xml).toContain('<cmmn:caseRoles>');
    expect(xml).toContain('<cmmn:role id="role_reviewer" name="reviewer" />');
    expect(xml).toContain('<cmmn:role id="role_approver" name="approver" />');
    // Group mapping giữ ở sr:reference để roundtrip đủ.
    expect(xml).toContain('caseRoles="reviewer:loan-reviewers,ops; approver"');
  });

  it('roundtrip giữ applicability, completion-neutral, caseRoles + groups', async () => {
    const parsed = await cmmnXmlToGraph(
      await cmmnGraphToXml(graph, 'loanCase', 'Loan'),
    );
    expect(parsed.nodes.find((n) => n.id === 'extra')?.props)
      .toMatchObject({
        discretionary: true, applicabilityRule: '${amount > 1000}',
      });
    expect(parsed.nodes.find((n) => n.id === 'main')?.props
      .completionNeutralRule).toBe('${optional}');
    expect(parsed.caseProps?.caseRoles)
      .toBe('reviewer:loan-reviewers,ops; approver');
  });

  it('import XML ngoài chỉ có cmmn:caseRoles/role (không sr) vẫn đọc role', async () => {
    const xml = await cmmnGraphToXml(
      { ...graph, caseProps: undefined }, 'loanCase', 'Loan',
    );
    const withRoles = xml.replace(
      '<cmmn:casePlanModel',
      '<cmmn:caseRoles><cmmn:role id="r1" name="reviewer" />'
      + '<cmmn:role id="r2" name="approver" /></cmmn:caseRoles>'
      + '<cmmn:casePlanModel',
    );
    const parsed = await cmmnXmlToGraph(withRoles);
    expect(parsed.caseProps?.caseRoles).toBe('reviewer; approver');
  });

  it('validate: applicability chưa discretionary + case role group sai', () => {
    const bad: CmmnGraph = {
      nodes: [{
        id: 't', type: 'humanTask', label: 'T', x: 0, y: 0,
        props: { applicabilityRule: 'amount > 1' },
      }],
      edges: [],
      caseProps: { caseRoles: 'reviewer:bad group' },
    };
    const problems = cmmnLocalProblems(bad).join('\n');
    expect(problems).toContain('chưa bật Tùy chọn');
    expect(problems).toContain('sai format điều kiện');
    expect(problems).toContain('Case role "reviewer" group "bad group"');
    expect(cmmnLocalProblems(graph)
      .filter((p) => p.includes('applicability')
        || p.includes('completion-neutral') || p.includes('Case role')))
      .toEqual([]);
  });

  it('where-used có caseRole/caseRoleGroup cấp case', () => {
    const used = cmmnWhereUsed(graph);
    expect(used).toContainEqual(
      { kind: 'caseRole', key: 'reviewer', nodeIds: [] },
    );
    expect(used).toContainEqual(
      { kind: 'caseRoleGroup', key: 'loan-reviewers', nodeIds: [] },
    );
  });
});

describe('planning table lồng nhóm 2 cấp', () => {
  const graph: CmmnGraph = {
    nodes: [
      {
        id: 'review', type: 'stage', label: 'Review', x: 60, y: 60,
        w: 700, h: 420, props: { autoComplete: true },
      },
      {
        id: 'host', type: 'humanTask', label: 'Host', x: 120, y: 140,
        props: { parentId: 'review' },
      },
      {
        id: 'flatItem', type: 'milestone', label: 'Flat', x: 340, y: 140,
        props: { parentId: 'review', discretionary: true },
      },
      {
        id: 'docsItem', type: 'humanTask', label: 'Docs', x: 120, y: 300,
        props: {
          parentId: 'review', discretionary: true,
          planningTableId: 'docsGroup', planningTableParentId: 'review',
        },
      },
      {
        id: 'deepItem', type: 'milestone', label: 'Deep', x: 340, y: 300,
        props: {
          parentId: 'review', discretionary: true,
          planningTableId: 'deepGroup', planningTableParentId: 'docsGroup',
          applicabilityRule: '${docsReady}',
        },
      },
      {
        id: 'hostItem', type: 'caseTask', label: 'Host extra', x: 560, y: 300,
        props: {
          parentId: 'review', discretionary: true,
          discretionaryParentId: 'host',
          planningTableId: 'hostGroup', planningTableParentId: 'host',
          caseKey: 'subCase',
        },
      },
    ],
    edges: [],
  };

  it('export lồng planningTable trong planningTable/humanTask, không flatten', async () => {
    const xml = await cmmnGraphToXml(graph, 'nestedCase', 'Nested');
    const stageTable = xml.indexOf('id="review_planningTable"');
    const docsGroup = xml.indexOf('id="docsGroup"');
    const deepGroup = xml.indexOf('id="deepGroup"');
    const deepItem = xml.indexOf('id="di_deepItem"');
    expect(stageTable).toBeGreaterThan(-1);
    expect(docsGroup).toBeGreaterThan(stageTable);
    expect(deepGroup).toBeGreaterThan(docsGroup);
    expect(deepItem).toBeGreaterThan(deepGroup);
    // Nhóm của host nằm trong planningTable của humanTask host.
    const hostDef = xml.indexOf('id="host"');
    const hostGroup = xml.indexOf('id="hostGroup"');
    expect(hostGroup).toBeGreaterThan(hostDef);
    expect(xml.indexOf('</cmmn:humanTask>', hostDef))
      .toBeGreaterThan(hostGroup);
    // Applicability rule nằm trên nhóm chứa item.
    expect(xml.indexOf('applicabilityRule'))
      .toBeGreaterThan(deepGroup);
  });

  it('roundtrip lồng 2 cấp giữ planningTableId/parent chain + flat giữ nguyên', async () => {
    const parsed = await cmmnXmlToGraph(
      await cmmnGraphToXml(graph, 'nestedCase', 'Nested'),
    );
    const byId = Object.fromEntries(parsed.nodes.map((n) => [n.id, n]));
    expect(byId.docsItem.props).toMatchObject({
      discretionary: true,
      planningTableId: 'docsGroup', planningTableParentId: 'review',
    });
    expect(byId.deepItem.props).toMatchObject({
      discretionary: true,
      planningTableId: 'deepGroup', planningTableParentId: 'docsGroup',
      applicabilityRule: '${docsReady}',
    });
    expect(byId.hostItem.props).toMatchObject({
      discretionary: true, discretionaryParentId: 'host',
      planningTableId: 'hostGroup', planningTableParentId: 'host',
    });
    expect(byId.flatItem.props.discretionary).toBe(true);
    expect(byId.flatItem.props.planningTableId).toBeUndefined();
    // Export lại từ graph đã import vẫn lồng (không flatten dần).
    const xml2 = await cmmnGraphToXml(parsed, 'nestedCase', 'Nested');
    expect(xml2.indexOf('id="deepGroup"'))
      .toBeGreaterThan(xml2.indexOf('id="docsGroup"'));
    expect(xml2.indexOf('id="di_deepItem"'))
      .toBeGreaterThan(xml2.indexOf('id="deepGroup"'));
  });

  it('normalize + validate group chain', () => {
    const normalized = normalizeCmmnGraph(JSON.parse(JSON.stringify(graph)));
    expect(normalized?.nodes.find((n) => n.id === 'deepItem')?.props)
      .toMatchObject({
        planningTableId: 'deepGroup', planningTableParentId: 'docsGroup',
      });
    const bad = structuredClone(graph);
    bad.nodes.find((n) => n.id === 'deepItem')!
      .props.planningTableParentId = 'noSuchGroup';
    expect(cmmnLocalProblems(bad).join('\n'))
      .toContain('không phải group/owner');
  });
});

describe('runtime extension elements', () => {
  it('decision/process task khai báo externalRef, human task form/sla reference', async () => {
    const graph: CmmnGraph = {
      nodes: [
        {
          id: 'stageA', type: 'stage', label: 'A', x: 60, y: 60,
          w: 700, h: 300, props: {},
        },
        {
          id: 'review', type: 'humanTask', label: 'Review', x: 120, y: 120,
          props: {
            parentId: 'stageA', assignee: 'olivia',
            formKey: 'loanApplication', slaKey: 'loanApplicationSLA',
          },
        },
        {
          id: 'decide', type: 'decisionTask', label: 'Decide', x: 320, y: 120,
          props: { parentId: 'stageA', decisionKey: 'loanDecision' },
        },
        {
          id: 'runProcess', type: 'processTask', label: 'Run', x: 520, y: 120,
          props: { parentId: 'stageA', processKey: 'loanApproval' },
        },
        {
          id: 'callService', type: 'serviceTask', label: 'Call', x: 320, y: 240,
          props: {
            parentId: 'stageA', serviceKey: 'calcService',
            operationKey: 'vat', mappingIn: 'amount=amount',
            mappingOut: 'total=totalWithVat',
          },
        },
      ],
      edges: [],
    };
    const xml = await cmmnGraphToXml(graph, 'runtimeCase', 'Runtime Case');
    expect(xml).toContain(
      '<cmmn:decision id="loanDecision" name="loanDecision" externalRef="loanDecision"');
    expect(xml).toContain(
      '<cmmn:process id="loanApproval" name="loanApproval" externalRef="loanApproval"');
    expect(xml).toContain('<form:reference key="loanApplication"');
    expect(xml).toContain('<sla:reference key="loanApplicationSLA"');
    expect(xml).toContain('<sr:service key="calcService" operation="vat"');
    const parsed = await cmmnXmlToGraph(xml);
    expect(parsed.nodes.find((n) => n.id === 'review')?.props).toMatchObject({
      formKey: 'loanApplication', slaKey: 'loanApplicationSLA',
    });
    expect(parsed.nodes.find((n) => n.id === 'callService')?.props)
      .toMatchObject({ serviceKey: 'calcService', operationKey: 'vat' });
  });

  it('decisionKey expression không khai báo decision NCName-invalid', async () => {
    // INT-REV-RUNTIME-1 reopen QA2: <decision id="${decVar}">
    // deploy 422 NCName; compiler dịch sang decisionRefExpression.
    const graph: CmmnGraph = {
      nodes: [
        {
          id: 'decide', type: 'decisionTask', label: 'Decide', x: 320, y: 120,
          props: { decisionKey: '${decVar}' },
        },
      ],
      edges: [],
    };
    const xml = await cmmnGraphToXml(graph, 'exprCase', 'Expr Case');
    expect(xml).not.toContain('<cmmn:decision ');
    expect(xml).toContain('decisionRef="${decVar}"');
  });

  it('auditTask: cmmn task + sr audit props roundtrip, thiếu type bị flag', async () => {
    const graph: CmmnGraph = {
      nodes: [
        { id: 'auditCaseTask', type: 'auditTask', label: 'Audit case',
          x: 100, y: 0, props: {
            auditType: 'case', auditSubType: 'opened',
            auditContent: 'Case for ${customerName}',
            auditCategory: 'loan',
            auditPayload: 'amount=${amount}; status',
            auditCreator: 'initiator',
          } },
        { id: 'main', type: 'humanTask', label: 'Main', x: 300, y: 0,
          props: { assignee: 'olivia' } },
      ],
      edges: [],
    };
    const xml = await cmmnGraphToXml(graph, 'auditCase', 'Audit Case');
    expect(xml).toContain('delegateExpression="${auditTask}"');
    expect(xml).toContain('auditTask="true"');
    expect(xml).toContain('auditType="case"');
    const back = await cmmnXmlToGraph(xml);
    const node = back.nodes.find((n) => n.id === 'auditCaseTask');
    expect(node?.type).toBe('auditTask');
    expect(node?.props).toMatchObject({
      auditType: 'case', auditSubType: 'opened',
      auditContent: 'Case for ${customerName}', auditCategory: 'loan',
      auditPayload: 'amount=${amount}; status', auditCreator: 'initiator',
    });
    expect(cmmnLocalProblems(graph).join(' ')).not.toContain('audit type');
    const bad: CmmnGraph = {
      ...graph,
      nodes: graph.nodes.map((n) => (n.id === 'auditCaseTask'
        ? { ...n, props: {} } : n)),
    };
    expect(cmmnLocalProblems(bad).join(' '))
      .toContain('Việc kiểm toán "Audit case" chưa có loại kiểm toán');
  });
});

describe('wave1 dev round1 local problems', () => {
  it('báo parent cycle + approval ref treo', () => {
    const cyclic: CmmnGraph = {
      nodes: [
        { id: 's1', type: 'stage', label: 'S1', x: 0, y: 0,
          props: { parentId: 's2' } },
        { id: 's2', type: 'stage', label: 'S2', x: 0, y: 0,
          props: { parentId: 's1' } },
        { id: 'a1', type: 'humanTask', label: 'A1', x: 0, y: 0,
          props: { parentId: 's1', assignee: 'olivia',
            approvalApproveStageId: 'goneStage' } },
      ],
      edges: [],
    };
    const problems = cmmnLocalProblems(cyclic).join('\n');
    expect(problems).toContain('vòng tròn');
    expect(problems).toContain('không còn tồn tại');
  });
});
