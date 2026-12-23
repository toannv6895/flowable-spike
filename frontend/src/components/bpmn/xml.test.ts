import { describe, expect, it } from 'vitest';
import { BpmnGraph, defaultBpmnGraph, normalizeBpmnGraph } from './model';
import {
  bpmnConditionSyntaxOk, bpmnGraphDiff, bpmnGraphToXml,
  bpmnLocalProblemItems, bpmnLocalProblems,
  bpmnWhereUsed, bpmnXmlToGraph,
} from './xml';

describe('bpmnGraphToXml', () => {
  it('sinh BPMN XML: process id = key, DI, sr reference, delegate service', async () => {
    const xml = await bpmnGraphToXml(defaultBpmnGraph(), 'loanProcess', 'Loan');
    expect(xml).toContain('id="loanProcess"');
    expect(xml).toContain('isExecutable="true"');
    expect(xml).toContain('delegateExpression="${serviceRegistryTask}"');
    expect(xml).toContain('sr:reference');
    expect(xml).toContain('formKey="loanApplication"');
    expect(xml).toContain('slaKey="loanApplicationSLA"');
    expect(xml).toContain('serviceKey="customerService"');
    expect(xml).toContain('assignee="olivia"');
    expect(xml).toContain('attachedToRef="loanDetails"');
    expect(xml).toContain('PT4H');
    expect(xml).toContain('${approved}');
    expect(xml).toContain('BPMNDiagram');
    expect(xml).toContain('BPMNShape');
  });

  it('serviceTask generateDocument: delegate lifecycle + sr props roundtrip', async () => {
    const graph: BpmnGraph = {
      nodes: [
        { id: 'start', type: 'startEvent', label: 'Start', x: 0, y: 0,
          props: {} },
        { id: 'genDoc', type: 'serviceTask', label: 'Generate document',
          x: 100, y: 0, props: {
            documentTemplateKey: 'acceptanceLetter',
            documentOutputFormat: 'pdf',
            documentOutputVariable: 'documentId',
            documentName: 'Acceptance ${customerName}',
          } },
        { id: 'svc', type: 'serviceTask', label: 'Service', x: 240, y: 0,
          props: { serviceKey: 'customerService' } },
        { id: 'end', type: 'endEvent', label: 'End', x: 380, y: 0,
          props: {} },
      ],
      edges: [
        { id: 'f1', source: 'start', target: 'genDoc' },
        { id: 'f2', source: 'genDoc', target: 'svc' },
        { id: 'f3', source: 'svc', target: 'end' },
      ],
    };
    const xml = await bpmnGraphToXml(graph, 'docProcess', 'Doc');
    expect(xml).toContain('delegateExpression="${lifecycleAutomationTask}"');
    expect(xml).toContain('delegateExpression="${serviceRegistryTask}"');
    expect(xml).toContain('automationKind="generateDocument"');
    expect(xml).toContain('documentTemplateKey="acceptanceLetter"');
    expect(xml).toContain('documentOutputFormat="pdf"');
    expect(xml).toContain('documentOutputVariable="documentId"');
    expect(xml).toContain('documentName="Acceptance ${customerName}"');
    const back = await bpmnXmlToGraph(xml);
    expect(back.nodes.find((n) => n.id === 'genDoc')?.props).toMatchObject({
      automationKind: 'generateDocument',
      documentTemplateKey: 'acceptanceLetter',
      documentOutputFormat: 'pdf',
      documentOutputVariable: 'documentId',
      documentName: 'Acceptance ${customerName}',
    });
    expect(back.nodes.find((n) => n.id === 'svc')?.props.documentTemplateKey)
      .toBeUndefined();
    expect(bpmnWhereUsed(graph)).toContainEqual({
      kind: 'template', key: 'acceptanceLetter', nodeIds: ['genDoc'],
    });
  });

  it('parallel gateway + boundary error sinh đúng element', async () => {
    const graph = defaultBpmnGraph();
    graph.nodes.push({
      id: 'fork', type: 'parallelGateway', label: 'Fork', x: 100, y: 400, props: {},
    });
    graph.nodes.push({
      id: 'err', type: 'boundaryError', label: 'Error', x: 300, y: 220,
      props: { hostId: 'customerServiceTask', errorCode: 'SERVICE_DOWN' },
    });
    const xml = await bpmnGraphToXml(graph, 'p', 'P');
    expect(xml).toContain('parallelGateway');
    expect(xml).toContain('errorEventDefinition');
    expect(xml).toContain('errorCode="SERVICE_DOWN"');
  });
});

describe('bpmnXmlToGraph', () => {
  it('roundtrip graph -> xml -> graph giữ node/edge/props chính', async () => {
    const graph = defaultBpmnGraph();
    const parsed = await bpmnXmlToGraph(
      await bpmnGraphToXml(graph, 'loanProcess', 'Loan'),
    );
    expect(parsed.nodes.map((n) => n.id).sort())
      .toEqual(graph.nodes.map((n) => n.id).sort());
    expect(parsed.edges).toHaveLength(graph.edges.length);
    const userTask = parsed.nodes.find((n) => n.id === 'loanDetails');
    expect(userTask?.props).toMatchObject({
      assignee: 'olivia', formKey: 'loanApplication',
      slaKey: 'loanApplicationSLA',
    });
    const timer = parsed.nodes.find((n) => n.id === 'slaTimer');
    expect(timer?.type).toBe('boundaryTimer');
    expect(timer?.props.hostId).toBe('loanDetails');
    expect(timer?.props.timerDuration).toBe('PT4H');
    const yes = parsed.edges.find((e) => e.id === 'flow_yes');
    expect(yes?.condition).toBe('${approved}');
  });
});

describe('normalizeBpmnGraph / bpmnLocalProblems', () => {
  it('loại node type lạ và edge trỏ node không tồn tại', () => {
    const normalized = normalizeBpmnGraph({
      nodes: [
        { id: 's', type: 'startEvent', label: 'S', x: 1, y: 2, props: {} },
        { id: 'x', type: 'unknownType', label: 'X', x: 0, y: 0, props: {} },
      ],
      edges: [{ id: 'e1', source: 's', target: 'x' }],
    });
    expect(normalized?.nodes).toHaveLength(1);
    expect(normalized?.edges).toHaveLength(0);
    expect(normalizeBpmnGraph({ hello: true })).toBeNull();
  });

  it('báo thiếu start/end và boundary chưa gắn host', () => {
    const problems = bpmnLocalProblems({
      nodes: [{
        id: 't', type: 'boundaryTimer', label: 'T', x: 0, y: 0, props: {},
      }],
      edges: [],
    });
    expect(problems.some((p) => p.includes('start'))).toBe(true);
    expect(problems.some((p) => p.includes('end'))).toBe(true);
    expect(problems.some((p) => p.includes('chưa gắn'))).toBe(true);
    expect(bpmnLocalProblems(defaultBpmnGraph())).toEqual([]);
  });
});


describe('subprocess/pool/lane/message/script/dmn/call', () => {
  const graph: BpmnGraph = {
    nodes: [
      { id: 'poolBank', type: 'pool', label: 'Bank', x: 40, y: 40, w: 900, h: 360, props: {} },
      { id: 'laneOps', type: 'lane', label: 'Ops', x: 68, y: 60, w: 850, h: 160, props: { parentId: 'poolBank' } },
      { id: 'poolCustomer', type: 'pool', label: 'Customer', x: 40, y: 440, w: 900, h: 180, props: {} },
      { id: 'msgStart', type: 'messageStart', label: 'Loan requested', x: 110, y: 110, props: { parentId: 'laneOps', messageName: 'loanRequested' } },
      { id: 'sub', type: 'subProcess', label: 'Review', x: 220, y: 80, w: 360, h: 200, props: { parentId: 'laneOps', expanded: true } },
      { id: 'subStart', type: 'startEvent', label: 'Start', x: 250, y: 160, props: { parentId: 'sub' } },
      { id: 'dmn', type: 'dmnTask', label: 'Decide', x: 330, y: 140, props: { parentId: 'sub', decisionKey: 'loanDecision', decisionMapping: 'salary=salary', resultVariable: 'decision' } },
      { id: 'subEnd', type: 'endEvent', label: 'End', x: 510, y: 160, props: { parentId: 'sub' } },
      { id: 'script', type: 'scriptTask', label: 'Calc', x: 640, y: 100, props: { parentId: 'laneOps', scriptFormat: 'groovy', script: "execution.setVariable('x', 1)" } },
      { id: 'call', type: 'callActivity', label: 'Call', x: 640, y: 240, props: { calledElement: 'loanApproval' } },
      { id: 'catchMsg', type: 'intermediateMessage', label: 'Wait docs', x: 800, y: 240, props: { messageName: 'docsReceived' } },
      { id: 'end', type: 'endEvent', label: 'Done', x: 880, y: 110, props: { parentId: 'laneOps' } },
    ],
    edges: [
      { id: 'f1', source: 'msgStart', target: 'sub' },
      { id: 'f2', source: 'subStart', target: 'dmn' },
      { id: 'f3', source: 'dmn', target: 'subEnd' },
      { id: 'f4', source: 'sub', target: 'script' },
      { id: 'f5', source: 'script', target: 'call' },
      { id: 'f6', source: 'call', target: 'catchMsg' },
      { id: 'f7', source: 'catchMsg', target: 'end' },
      { id: 'mf1', source: 'poolCustomer', target: 'msgStart', kind: 'message', messageName: 'loanRequested', label: 'request' },
    ],
  };

  it('XML có collaboration/laneSet/subProcess/message/script/businessRule/call', async () => {
    const xml = await bpmnGraphToXml(graph, 'loanExt', 'Loan Ext');
    for (const needle of ['collaboration', 'participant', 'laneSet', 'flowNodeRef',
      'subProcess', 'messageFlow', 'messageEventDefinition', 'scriptTask',
      'serviceTask', 'type="dmn"', 'decisionTableReferenceKey', 'loanDecision',
      'callActivity', 'calledElement="loanApproval"',
      'intermediateCatchEvent', 'isExpanded="true"']) {
      expect(xml).toContain(needle);
    }
  });

  it('roundtrip giữ container/parent/message flow/props', async () => {
    const parsed = await bpmnXmlToGraph(await bpmnGraphToXml(graph, 'loanExt', 'Loan Ext'));
    const byId = Object.fromEntries(parsed.nodes.map((n) => [n.id, n]));
    expect(byId.poolBank.type).toBe('pool');
    expect(byId.laneOps.type).toBe('lane');
    expect(byId.msgStart.type).toBe('messageStart');
    expect(byId.msgStart.props.messageName).toBe('loanRequested');
    expect(byId.dmn.props.parentId).toBe('sub');
    expect(byId.dmn.props.decisionKey).toBe('loanDecision');
    expect(byId.script.props.script).toContain('setVariable');
    expect(byId.call.props.calledElement).toBe('loanApproval');
    expect(byId.catchMsg.type).toBe('intermediateMessage');
    const mf = parsed.edges.find((e) => e.id === 'mf1');
    expect(mf?.kind).toBe('message');
    expect(bpmnLocalProblems(graph)).toEqual([]);
  });
});


describe('palette/properties mở rộng', () => {
  const graph: BpmnGraph = {
    variables: [{ name: 'salary', type: 'number', required: true }],
    nodes: [
      { id: 'timerStart', type: 'timerStart', label: 'Daily', x: 60, y: 160, props: { timerDuration: 'P1D' } },
      { id: 'review', type: 'userTask', label: 'Review', x: 180, y: 138, props: {
        candidateGroups: 'managers', dueDate: '${dueDate}', priority: '80',
        formKey: 'loanApplication', listeners: 'create:com.acme.ReviewListener',
        documentation: 'Review loan', multiInstance: 'parallel',
        miCollection: '${approvers}', miElementVariable: 'approver',
      } },
      { id: 'inclusive', type: 'inclusiveGateway', label: 'Any', x: 390, y: 153, props: {} },
      { id: 'send', type: 'sendTask', label: 'Notify', x: 500, y: 138, props: { messageName: 'loanApproved' } },
      { id: 'data', type: 'dataObject', label: 'Loan data', x: 500, y: 280, props: { dataObjectName: 'loan', dataState: 'approved' } },
      { id: 'note', type: 'textAnnotation', label: 'Check SLA', x: 180, y: 300, props: { annotationText: 'Check SLA' } },
      { id: 'end', type: 'terminateEnd', label: 'Done', x: 700, y: 160, props: {} },
    ],
    edges: [
      { id: 'f1', source: 'timerStart', target: 'review' },
      { id: 'f2', source: 'review', target: 'inclusive' },
      { id: 'f3', source: 'inclusive', target: 'send' },
      { id: 'f4', source: 'send', target: 'end' },
      { id: 'a1', source: 'note', target: 'review', kind: 'association' },
      { id: 'a2', source: 'review', target: 'data', kind: 'association' },
    ],
  };

  it('XML + roundtrip giữ timer/inclusive/send/data/annotation/MI/listener/contract', async () => {
    const xml = await bpmnGraphToXml(graph, 'extended', 'Extended');
    for (const needle of ['timerEventDefinition', 'inclusiveGateway', 'sendTask',
      'dataObjectReference', 'textAnnotation', 'association',
      'candidateGroups="managers"', 'priority="80"', 'taskListener',
      'multiInstanceLoopCharacteristics', 'collection="${approvers}"',
      'variable:salary', 'terminateEventDefinition']) {
      expect(xml).toContain(needle);
    }
    const parsed = await bpmnXmlToGraph(xml);
    const byId = Object.fromEntries(parsed.nodes.map((n) => [n.id, n]));
    expect(byId.timerStart.type).toBe('timerStart');
    expect(byId.review.props.candidateGroups).toBe('managers');
    expect(byId.review.props.multiInstance).toBe('parallel');
    expect(byId.review.props.listeners).toContain('ReviewListener');
    expect(byId.data.type).toBe('dataObject');
    expect(byId.note.type).toBe('textAnnotation');
    expect(parsed.edges.filter((e) => e.kind === 'association')).toHaveLength(2);
    expect(parsed.variables).toEqual([{ name: 'salary', type: 'number' }]);
  });

  it('where-used/diff/problem items có nodeId để nhảy canvas', () => {
    expect(bpmnWhereUsed(graph)).toContainEqual({
      kind: 'form', key: 'loanApplication', nodeIds: ['review'],
    });
    const changed = structuredClone(graph);
    changed.nodes[1].label = 'Review v2';
    changed.nodes.push({ id: 'extra', type: 'manualTask', label: 'Manual', x: 0, y: 0, props: {} });
    expect(bpmnGraphDiff(graph, changed).map((d) => d.kind)).toEqual(['change', 'add']);
    const bad = structuredClone(graph);
    bad.nodes[1].props.priority = 'high';
    expect(bpmnLocalProblemItems(bad).some((item) => item.nodeId === 'review')).toBe(true);
  });
});


describe('signal/escalation/conditional/link + bendpoint', () => {
  const graph: BpmnGraph = {
    nodes: [
      { id: 'sigStart', type: 'signalStart', label: 'Sig start', x: 60, y: 60, props: { signalName: 'loanSubmitted' } },
      { id: 'task', type: 'userTask', label: 'Review', x: 180, y: 40, props: {} },
      { id: 'bSig', type: 'boundarySignal', label: 'Cancel sig', x: 230, y: 110, props: { hostId: 'task', signalName: 'loanCancelled', cancelActivity: false } },
      { id: 'bEsc', type: 'boundaryEscalation', label: 'Esc', x: 270, y: 110, props: { hostId: 'task', escalationCode: 'SLA_RISK' } },
      { id: 'bCond', type: 'boundaryConditional', label: 'Cond', x: 310, y: 110, props: { hostId: 'task', conditionExpression: '${amount > 1000}', cancelActivity: false } },
      { id: 'sigCatch', type: 'signalCatch', label: 'Wait sig', x: 380, y: 60, props: { signalName: 'docsReady' } },
      { id: 'condCatch', type: 'conditionalCatch', label: 'Wait cond', x: 480, y: 60, props: { conditionExpression: '${approved}' } },
      { id: 'linkThrow1', type: 'linkThrow', label: 'To end', x: 580, y: 60, props: { linkName: 'toEnd' } },
      { id: 'linkCatch1', type: 'linkCatch', label: 'From review', x: 60, y: 260, props: { linkName: 'toEnd' } },
      { id: 'sigThrow', type: 'signalThrow', label: 'Broadcast', x: 180, y: 260, props: { signalName: 'loanDone' } },
      { id: 'escThrow', type: 'escalationThrow', label: 'Escalate', x: 300, y: 260, props: { escalationCode: 'NEED_MANAGER' } },
      { id: 'condStart', type: 'conditionalStart', label: 'Cond start', x: 60, y: 380, props: { conditionExpression: '${amount > 0}' } },
      { id: 'sub', type: 'subProcess', label: 'Event sub', x: 460, y: 220, w: 320, h: 180, props: { expanded: true, eventSubProcess: true } },
      { id: 'escStart', type: 'escalationStart', label: 'Esc start', x: 500, y: 290, props: { parentId: 'sub', escalationCode: 'SLA_RISK', cancelActivity: false } },
      { id: 'subEnd', type: 'endEvent', label: 'Sub end', x: 680, y: 290, props: { parentId: 'sub' } },
      { id: 'end', type: 'endEvent', label: 'End', x: 460, y: 260, props: {} },
      { id: 'end2', type: 'endEvent', label: 'End 2', x: 180, y: 380, props: {} },
    ],
    edges: [
      { id: 'f1', source: 'sigStart', target: 'task', waypoints: [{ x: 140, y: 78 }, { x: 140, y: 130 }] },
      { id: 'f2', source: 'task', target: 'sigCatch' },
      { id: 'f3', source: 'sigCatch', target: 'condCatch' },
      { id: 'f4', source: 'condCatch', target: 'linkThrow1' },
      { id: 'f5', source: 'linkCatch1', target: 'sigThrow' },
      { id: 'f6', source: 'sigThrow', target: 'escThrow' },
      { id: 'f7', source: 'escThrow', target: 'end' },
      { id: 'f8', source: 'bSig', target: 'end' },
      { id: 'f9', source: 'bEsc', target: 'end' },
      { id: 'f10', source: 'bCond', target: 'end' },
      { id: 'f11', source: 'condStart', target: 'end2' },
      { id: 'f12', source: 'escStart', target: 'subEnd' },
    ],
  };

  it('XML có Signal/Escalation root + event definition đúng loại', async () => {
    const xml = await bpmnGraphToXml(graph, 'events', 'Events');
    for (const needle of ['signalEventDefinition', 'escalationEventDefinition',
      'conditionalEventDefinition', 'linkEventDefinition',
      'intermediateThrowEvent', 'intermediateCatchEvent', 'boundaryEvent',
      'name="loanSubmitted"', 'escalationCode="SLA_RISK"',
      '${amount &gt; 1000}', 'name="toEnd"', 'cancelActivity="false"',
      'isInterrupting="false"']) {
      expect(xml).toContain(needle);
    }
    // bpmn:Signal / bpmn:Escalation là root element riêng.
    expect(xml).toMatch(/<bpmn:signal id="Signal_loanSubmitted"/);
    expect(xml).toMatch(/<bpmn:escalation id="Escalation_SLA_RISK"/);
    // DI edge f1: neo source + 2 bendpoint giữa + neo target.
    const edgeDi = xml.match(/<bpmndi:BPMNEdge id="f1_di"[^>]*>([\s\S]*?)<\/bpmndi:BPMNEdge>/);
    expect(edgeDi?.[1].match(/waypoint/g)).toHaveLength(4);
    expect(edgeDi?.[1]).toContain('x="140" y="78"');
    expect(edgeDi?.[1]).toContain('x="140" y="130"');
  });

  it('roundtrip giữ type/props/cancelActivity/waypoints', async () => {
    const parsed = await bpmnXmlToGraph(
      await bpmnGraphToXml(graph, 'events', 'Events'),
    );
    const byId = Object.fromEntries(parsed.nodes.map((n) => [n.id, n]));
    expect(byId.sigStart).toMatchObject({
      type: 'signalStart', props: { signalName: 'loanSubmitted' },
    });
    expect(byId.sigCatch).toMatchObject({
      type: 'signalCatch', props: { signalName: 'docsReady' },
    });
    expect(byId.sigThrow).toMatchObject({
      type: 'signalThrow', props: { signalName: 'loanDone' },
    });
    expect(byId.bSig).toMatchObject({
      type: 'boundarySignal',
      props: { hostId: 'task', signalName: 'loanCancelled', cancelActivity: false },
    });
    expect(byId.bEsc).toMatchObject({
      type: 'boundaryEscalation', props: { escalationCode: 'SLA_RISK' },
    });
    expect(byId.bEsc.props.cancelActivity).toBeUndefined();
    expect(byId.bCond).toMatchObject({
      type: 'boundaryConditional',
      props: { conditionExpression: '${amount > 1000}', cancelActivity: false },
    });
    expect(byId.condCatch).toMatchObject({
      type: 'conditionalCatch', props: { conditionExpression: '${approved}' },
    });
    expect(byId.condStart.type).toBe('conditionalStart');
    expect(byId.escStart).toMatchObject({
      type: 'escalationStart',
      props: { parentId: 'sub', escalationCode: 'SLA_RISK', cancelActivity: false },
    });
    expect(byId.escThrow).toMatchObject({
      type: 'escalationThrow', props: { escalationCode: 'NEED_MANAGER' },
    });
    expect(byId.linkThrow1).toMatchObject({
      type: 'linkThrow', props: { linkName: 'toEnd' },
    });
    expect(byId.linkCatch1).toMatchObject({
      type: 'linkCatch', props: { linkName: 'toEnd' },
    });
    const f1 = parsed.edges.find((e) => e.id === 'f1');
    expect(f1?.waypoints).toEqual([{ x: 140, y: 78 }, { x: 140, y: 130 }]);
    expect(parsed.edges.find((e) => e.id === 'f2')?.waypoints).toBeUndefined();
  });

  it('normalize giữ waypoints + props phẳng mới, loại điểm hỏng', () => {
    const normalized = normalizeBpmnGraph({
      nodes: [
        { id: 'a', type: 'signalStart', label: 'A', x: 0, y: 0, signalName: 'go' },
        { id: 'b', type: 'boundarySignal', label: 'B', x: 0, y: 0, signalName: 'stop', cancelActivity: false, attachedTo: 'a' },
        { id: 'c', type: 'linkThrow', label: 'C', x: 0, y: 0, props: { linkName: 'jump' } },
      ],
      edges: [{
        id: 'e1', source: 'a', target: 'c', kind: 'association',
        waypoints: [{ x: 10, y: 20 }, { x: 'bad', y: 1 }, { x: 30, y: 40 }],
      }],
    });
    const byId = Object.fromEntries(
      (normalized?.nodes || []).map((n) => [n.id, n]),
    );
    expect(byId.a.props.signalName).toBe('go');
    expect(byId.b.props).toMatchObject({
      signalName: 'stop', cancelActivity: false, hostId: 'a',
    });
    expect(byId.c.props.linkName).toBe('jump');
    expect(normalized?.edges[0].kind).toBe('association');
    expect(normalized?.edges[0].waypoints)
      .toEqual([{ x: 10, y: 20 }, { x: 30, y: 40 }]);
  });

  it('local problems: thiếu name/code/condition và link không cặp', () => {
    const problems = bpmnLocalProblems({
      nodes: [
        { id: 's', type: 'startEvent', label: 'S', x: 0, y: 0, props: {} },
        { id: 'sig', type: 'signalCatch', label: 'Sig', x: 0, y: 0, props: {} },
        { id: 'esc', type: 'escalationThrow', label: 'Esc', x: 0, y: 0, props: {} },
        { id: 'cond', type: 'conditionalCatch', label: 'Cond', x: 0, y: 0, props: {} },
        { id: 'lt', type: 'linkThrow', label: 'LT', x: 0, y: 0, props: { linkName: 'nowhere' } },
        { id: 'lc', type: 'linkCatch', label: 'LC', x: 0, y: 0, props: { linkName: 'fromNowhere' } },
        { id: 'e', type: 'endEvent', label: 'E', x: 0, y: 0, props: {} },
      ],
      edges: [
        { id: 'f1', source: 's', target: 'sig' },
        { id: 'f2', source: 'sig', target: 'cond' },
        { id: 'f3', source: 'cond', target: 'lt' },
        { id: 'f4', source: 'lc', target: 'esc' },
        { id: 'f5', source: 'esc', target: 'e' },
      ],
    });
    expect(problems.some((p) => p.includes('"Sig"') && p.includes('signal'))).toBe(true);
    expect(problems.some((p) => p.includes('"Esc"') && p.includes('escalation'))).toBe(true);
    expect(problems.some((p) => p.includes('"Cond"') && p.includes('điều kiện'))).toBe(true);
    expect(problems.some((p) => p.includes('link catch cùng tên'))).toBe(true);
    expect(problems.some((p) => p.includes('link throw cùng tên'))).toBe(true);
    // Graph đầy đủ ở trên không có problem nào.
    expect(bpmnLocalProblems(graph)).toEqual([]);
  });
});


describe('complex/data/group/task/businessRule/cancel', () => {
  const graph: BpmnGraph = {
    nodes: [
      { id: 'start', type: 'startEvent', label: 'Start', x: 60, y: 160, props: {} },
      { id: 'generic', type: 'task', label: 'Generic', x: 160, y: 140, props: {} },
      { id: 'complex', type: 'complexGateway', label: 'Complex join', x: 340, y: 155, props: { activationCondition: '${done >= 2}' } },
      { id: 'rules', type: 'businessRuleTask', label: 'Rules', x: 460, y: 140, props: { decisionKey: 'loanRules', resultVariable: 'ruleResult' } },
      { id: 'tx', type: 'subProcess', label: 'Payment tx', x: 640, y: 90, w: 320, h: 200, props: { expanded: true, transaction: true } },
      { id: 'txStart', type: 'startEvent', label: 'Tx start', x: 680, y: 160, props: { parentId: 'tx' } },
      { id: 'txTask', type: 'userTask', label: 'Charge', x: 760, y: 140, props: { parentId: 'tx' } },
      { id: 'txCancel', type: 'cancelEnd', label: 'Cancel tx', x: 900, y: 160, props: { parentId: 'tx' } },
      { id: 'bCancel', type: 'boundaryCancel', label: 'Cancelled', x: 780, y: 275, props: { hostId: 'tx' } },
      { id: 'store', type: 'dataStore', label: 'Loan store', x: 160, y: 300, props: { dataName: 'loanStore', dataState: 'archived', capacity: '1000' } },
      { id: 'input', type: 'dataInput', label: 'Application', x: 320, y: 300, props: { dataName: 'application', isCollection: true } },
      { id: 'output', type: 'dataOutput', label: 'Decision', x: 460, y: 300, props: { dataName: 'decision' } },
      { id: 'grp', type: 'group', label: 'Review group', x: 140, y: 110, w: 300, h: 160, props: { groupCategory: 'Review' } },
      { id: 'end', type: 'endEvent', label: 'End', x: 1020, y: 160, props: {} },
      { id: 'cancelledEnd', type: 'endEvent', label: 'Cancelled end', x: 900, y: 320, props: {} },
    ],
    edges: [
      { id: 'f1', source: 'start', target: 'generic' },
      { id: 'f2', source: 'generic', target: 'complex' },
      { id: 'f3', source: 'complex', target: 'rules' },
      { id: 'f4', source: 'rules', target: 'tx' },
      { id: 'f5', source: 'tx', target: 'end' },
      { id: 'f6', source: 'txStart', target: 'txTask' },
      { id: 'f7', source: 'txTask', target: 'txCancel' },
      { id: 'f8', source: 'bCancel', target: 'cancelledEnd' },
      { id: 'a1', source: 'input', target: 'generic', kind: 'association' },
      { id: 'a2', source: 'generic', target: 'output', kind: 'association' },
      { id: 'a3', source: 'store', target: 'rules', kind: 'association' },
      { id: 'a4', source: 'grp', target: 'generic', kind: 'association' },
    ],
  };

  it('XML có complex/task/businessRule/dataStore/io/group/cancel/data association', async () => {
    const xml = await bpmnGraphToXml(graph, 'extended2', 'Extended 2');
    for (const needle of ['complexGateway', 'activationCondition', '${done &gt;= 2}',
      '<bpmn:task id="generic"', 'businessRuleTask', 'implementation="loanRules"',
      'dataStoreReference', '<bpmn:dataStore id="store_store"',
      'capacity="1000"', 'ioSpecification', 'dataInput id="input"',
      'isCollection="true"', 'dataOutput id="output"', 'inputSet', 'outputSet',
      '<bpmn:group id="grp"', 'categoryValue', 'value="Review"',
      'transaction id="tx"', 'dataInputAssociation', 'dataOutputAssociation']) {
      expect(xml).toContain(needle);
    }
    expect(xml.match(/cancelEventDefinition/g)).toHaveLength(2);
  });

  it('roundtrip giữ type/props/parent/data association', async () => {
    const parsed = await bpmnXmlToGraph(
      await bpmnGraphToXml(graph, 'extended2', 'Extended 2'),
    );
    const byId = Object.fromEntries(parsed.nodes.map((n) => [n.id, n]));
    expect(byId.generic.type).toBe('task');
    expect(byId.complex).toMatchObject({
      type: 'complexGateway', props: { activationCondition: '${done >= 2}' },
    });
    expect(byId.rules).toMatchObject({
      type: 'businessRuleTask', props: { decisionKey: 'loanRules' },
    });
    expect(byId.store).toMatchObject({
      type: 'dataStore',
      props: { dataName: 'loanStore', dataState: 'archived', capacity: '1000' },
    });
    expect(byId.input).toMatchObject({
      type: 'dataInput', props: { dataName: 'application', isCollection: true },
    });
    expect(byId.output).toMatchObject({
      type: 'dataOutput', props: { dataName: 'decision' },
    });
    expect(byId.grp).toMatchObject({
      type: 'group', props: { groupCategory: 'Review' }, w: 300, h: 160,
    });
    expect(byId.tx.props.transaction).toBe(true);
    expect(byId.txCancel).toMatchObject({
      type: 'cancelEnd', props: { parentId: 'tx' },
    });
    expect(byId.bCancel).toMatchObject({
      type: 'boundaryCancel', props: { hostId: 'tx' },
    });
    const associations = parsed.edges.filter((e) => e.kind === 'association');
    expect(associations.map((e) => `${e.source}->${e.target}`).sort()).toEqual([
      'grp->generic', 'input->generic', 'generic->output', 'store->rules',
    ].sort());
  });

  it('problems: chỉ cảnh báo engine không execute complex gateway (businessRule chạy thật qua DMN)', () => {
    const problems = bpmnLocalProblems(graph);
    expect(problems).toHaveLength(1);
    expect(problems[0]).toContain('Complex join');
    expect(problems.every((p) => p.includes('engine không'))).toBe(true);
    const bad = structuredClone(graph);
    bad.nodes.find((n) => n.id === 'tx')!.props.transaction = false;
    bad.nodes.find((n) => n.id === 'store')!.props.dataName = undefined;
    const badProblems = bpmnLocalProblems(bad);
    expect(badProblems.some((p) => p.includes('transaction subprocess'))).toBe(true);
    expect(badProblems.some((p) => p.includes('chưa có tên dữ liệu'))).toBe(true);
  });
});

describe('multiple event + choreography/conversation (compile ở deploy)', () => {
  const graph: BpmnGraph = {
    nodes: [
      { id: 'mStart', type: 'multipleStart', label: 'Multi start', x: 60, y: 60, props: { eventDefinitions: 'message:loanRequested; timer:PT1H' } },
      { id: 'work', type: 'userTask', label: 'Work', x: 160, y: 40, props: {} },
      { id: 'bMulti', type: 'multipleBoundary', label: 'Multi boundary', x: 210, y: 105, props: { hostId: 'work', eventDefinitions: 'signal:cancel; error:FAILED', cancelActivity: false } },
      { id: 'mCatch', type: 'multipleCatch', label: 'Multi catch', x: 360, y: 60, props: { eventDefinitions: 'message:docs; signal:ready' } },
      { id: 'pmCatch', type: 'parallelMultipleCatch', label: 'Parallel multi', x: 460, y: 60, props: { eventDefinitions: 'message:a; message:b; timer:P1D' } },
      { id: 'end', type: 'endEvent', label: 'End', x: 560, y: 60, props: {} },
      { id: 'choreo1', type: 'choreographyTask', label: 'Request loan', x: 60, y: 220, props: { participantName: 'Customer', messageName: 'loanRequested' } },
      { id: 'subChoreo', type: 'subChoreography', label: 'Review choreo', x: 260, y: 190, w: 340, h: 200, props: { participantName: 'Bank', expanded: true } },
      { id: 'choreo2', type: 'choreographyTask', label: 'Approve', x: 320, y: 250, props: { parentId: 'subChoreo', participantName: 'Bank' } },
      { id: 'callChoreo', type: 'callChoreography', label: 'Call payment', x: 660, y: 220, props: { participantName: 'Bank', calledElement: 'paymentChoreography' } },
      { id: 'conv1', type: 'conversation', label: 'Loan conversation', x: 60, y: 460, props: { participantName: 'Bank', messageFlowRefs: 'mf1' } },
      { id: 'subConv', type: 'subConversation', label: 'Docs conversation', x: 240, y: 430, w: 300, h: 180, props: { expanded: true } },
      { id: 'conv2', type: 'conversation', label: 'Upload docs', x: 320, y: 490, props: { parentId: 'subConv' } },
      { id: 'callConv', type: 'callConversation', label: 'Call support', x: 620, y: 460, props: { calledElement: 'supportCollaboration' } },
    ],
    edges: [
      { id: 'f1', source: 'mStart', target: 'work' },
      { id: 'f2', source: 'work', target: 'mCatch' },
      { id: 'f3', source: 'mCatch', target: 'pmCatch' },
      { id: 'f4', source: 'pmCatch', target: 'end' },
      { id: 'f5', source: 'bMulti', target: 'end' },
      { id: 'c1', source: 'choreo1', target: 'subChoreo' },
      { id: 'c2', source: 'subChoreo', target: 'callChoreo' },
      { id: 'v1', source: 'conv1', target: 'callConv', kind: 'association' },
      { id: 'mf1', source: 'work', target: 'end', kind: 'message', messageName: 'loanApproved' },
    ],
  };

  it('XML có choreography/conversation root riêng + multiple definitions', async () => {
    const xml = await bpmnGraphToXml(graph, 'modelingOnly', 'Modeling only');
    for (const needle of ['<bpmn:choreography id="modelingOnly_choreography"',
      'choreographyTask', 'subChoreography', 'callChoreography',
      'calledChoreographyRef="paymentChoreography"',
      '<bpmn:participantRef>', 'initiatingParticipantRef=',
      '<bpmn:conversation id="conv1"', 'subConversation', 'callConversation',
      'calledCollaborationRef="supportCollaboration"', 'conversationLink',
      '<bpmn:messageFlowRefs>mf1</bpmn:messageFlowRefs>',
      'parallelMultiple="true"', 'cancelActivity="false"']) {
      expect(xml).toContain(needle);
    }
    // mStart 2 + bMulti 2 + mCatch 2 + pmCatch 3 = 9 event definition.
    expect(xml.match(/EventDefinition/g)?.length).toBeGreaterThanOrEqual(9);
  });

  it('roundtrip giữ type/parent/props/link', async () => {
    const parsed = await bpmnXmlToGraph(
      await bpmnGraphToXml(graph, 'modelingOnly', 'Modeling only'),
    );
    const byId = Object.fromEntries(parsed.nodes.map((n) => [n.id, n]));
    expect(byId.mStart).toMatchObject({
      type: 'multipleStart',
      props: { eventDefinitions: 'message:loanRequested; timer:PT1H' },
    });
    expect(byId.mCatch.type).toBe('multipleCatch');
    expect(byId.pmCatch).toMatchObject({
      type: 'parallelMultipleCatch',
      props: { eventDefinitions: 'message:a; message:b; timer:P1D' },
    });
    expect(byId.bMulti).toMatchObject({
      type: 'multipleBoundary',
      props: {
        hostId: 'work', cancelActivity: false,
        eventDefinitions: 'signal:cancel; error:FAILED',
      },
    });
    expect(byId.choreo1).toMatchObject({
      type: 'choreographyTask', props: { participantName: 'Customer' },
    });
    expect(byId.subChoreo.type).toBe('subChoreography');
    expect(byId.choreo2).toMatchObject({
      type: 'choreographyTask', props: { parentId: 'subChoreo' },
    });
    expect(byId.callChoreo).toMatchObject({
      type: 'callChoreography', props: { calledElement: 'paymentChoreography' },
    });
    expect(byId.conv1).toMatchObject({
      type: 'conversation', props: { messageFlowRefs: 'mf1' },
    });
    expect(byId.subConv.type).toBe('subConversation');
    expect(byId.conv2).toMatchObject({
      type: 'conversation', props: { parentId: 'subConv' },
    });
    expect(byId.callConv).toMatchObject({
      type: 'callConversation', props: { calledElement: 'supportCollaboration' },
    });
    expect(parsed.edges.find((e) => e.id === 'v1')).toMatchObject({
      source: 'conv1', target: 'callConv', kind: 'conversationLink',
    });
    expect(parsed.edges.filter((e) => e.id.startsWith('c'))).toHaveLength(2);
  });

  it('problems: compile được khi overlay + multiple thiếu definition', () => {
    const problems = bpmnLocalProblems(graph);
    expect(problems.filter((p) => p.includes('modeling-only'))).toHaveLength(0);
    expect(problems.filter((p) => p.includes('pure conversation')))
      .toHaveLength(0);
    const pure: BpmnGraph = {
      nodes: [{ id: 'conv', type: 'conversation', label: 'Talk', x: 0, y: 0, props: {} }],
      edges: [],
    };
    expect(bpmnLocalProblems(pure)
      .some((p) => p.includes('pure conversation diagram'))).toBe(true);
    const bad = structuredClone(graph);
    bad.nodes.find((n) => n.id === 'mCatch')!.props.eventDefinitions = 'message:only';
    expect(bpmnLocalProblems(bad)
      .some((p) => p.includes('ít nhất 2 event definition'))).toBe(true);
  });
});

describe('import choreography-only XML', () => {
  it('không có process vẫn đọc được choreography task', async () => {
    const parsed = await bpmnXmlToGraph(`<?xml version="1.0" encoding="UTF-8"?>
<bpmn:definitions xmlns:bpmn="http://www.omg.org/spec/BPMN/20100524/MODEL"
  id="Defs" targetNamespace="http://example">
  <bpmn:choreography id="Choreo_1">
    <bpmn:participant id="P1" name="Bank" />
    <bpmn:choreographyTask id="ct1" name="Approve"
      initiatingParticipantRef="P1">
      <bpmn:participantRef>P1</bpmn:participantRef>
    </bpmn:choreographyTask>
  </bpmn:choreography>
</bpmn:definitions>`);
    expect(parsed.nodes).toHaveLength(1);
    expect(parsed.nodes[0]).toMatchObject({
      type: 'choreographyTask', props: { participantName: 'Bank' },
    });
  });
});

describe('ad-hoc subprocess + standard loop', () => {
  const graph: BpmnGraph = {
    nodes: [
      { id: 'start', type: 'startEvent', label: 'Start', x: 60, y: 180, props: {} },
      {
        id: 'adhoc', type: 'adHocSubProcess', label: 'Ad hoc', x: 160, y: 90,
        w: 420, h: 260,
        props: {
          adHoc: true, adHocOrdering: 'sequential',
          adHocCompletionCondition: '${done}',
          adHocCancelRemainingInstances: false, expanded: true,
        },
      },
      {
        id: 'review', type: 'userTask', label: 'Review', x: 200, y: 140,
        props: { parentId: 'adhoc', assignee: 'olivia' },
      },
      {
        id: 'approve', type: 'userTask', label: 'Approve', x: 380, y: 140,
        props: { parentId: 'adhoc' },
      },
      {
        id: 'retry', type: 'serviceTask', label: 'Retry call', x: 660, y: 160,
        props: {
          serviceKey: 'customerService', loopType: 'standard',
          loopCondition: '${retry < 3}', loopMaximum: '3',
          loopTestBefore: true,
        },
      },
      { id: 'end', type: 'endEvent', label: 'End', x: 860, y: 180, props: {} },
    ],
    edges: [
      { id: 'f1', source: 'start', target: 'adhoc' },
      { id: 'f2', source: 'adhoc', target: 'retry' },
      { id: 'f3', source: 'retry', target: 'end' },
    ],
  };

  it('export bpmn:adHocSubProcess + standardLoopCharacteristics', async () => {
    const xml = await bpmnGraphToXml(graph, 'adhocProcess', 'Ad hoc');
    expect(xml).toContain('<bpmn:adHocSubProcess id="adhoc"');
    expect(xml).toContain('ordering="Sequential"');
    expect(xml).toContain('cancelRemainingInstances="false"');
    expect(xml).toContain('<bpmn:completionCondition');
    expect(xml).toContain('${done}');
    expect(xml).toContain('<bpmn:standardLoopCharacteristics');
    expect(xml).toContain('testBefore="true"');
    expect(xml).toContain('loopMaximum="3"');
    expect(xml).toContain('<bpmn:loopCondition');
    expect(xml).toContain('${retry &lt; 3}');
    expect(xml).not.toContain('multiInstanceLoopCharacteristics');
  });

  it('roundtrip xml -> graph giữ ad-hoc props, con và loop props', async () => {
    const parsed = await bpmnXmlToGraph(
      await bpmnGraphToXml(graph, 'adhocProcess', 'Ad hoc'),
    );
    const adhoc = parsed.nodes.find((n) => n.id === 'adhoc');
    expect(adhoc?.type).toBe('adHocSubProcess');
    expect(adhoc?.props).toMatchObject({
      adHoc: true, adHocOrdering: 'sequential',
      adHocCompletionCondition: '${done}',
      adHocCancelRemainingInstances: false,
    });
    expect(parsed.nodes.find((n) => n.id === 'review')?.props.parentId)
      .toBe('adhoc');
    const retry = parsed.nodes.find((n) => n.id === 'retry');
    expect(retry?.props).toMatchObject({
      loopType: 'standard', loopCondition: '${retry < 3}',
      loopMaximum: '3', loopTestBefore: true,
    });
    expect(retry?.props.multiInstance).toBeUndefined();
  });

  it('import XML ngoài: adHocSubProcess mặc định parallel + loop testBefore=false', async () => {
    const parsed = await bpmnXmlToGraph(`<?xml version="1.0" encoding="UTF-8"?>
<bpmn:definitions xmlns:bpmn="http://www.omg.org/spec/BPMN/20100524/MODEL"
  id="Defs" targetNamespace="http://example">
  <bpmn:process id="p" isExecutable="true">
    <bpmn:adHocSubProcess id="ah" name="AH">
      <bpmn:userTask id="t1" name="T1" />
    </bpmn:adHocSubProcess>
    <bpmn:userTask id="loopTask" name="Loop">
      <bpmn:standardLoopCharacteristics testBefore="false" loopMaximum="5">
        <bpmn:loopCondition xsi:type="bpmn:tFormalExpression"
          xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance">\${again}</bpmn:loopCondition>
      </bpmn:standardLoopCharacteristics>
    </bpmn:userTask>
  </bpmn:process>
</bpmn:definitions>`);
    expect(parsed.nodes.find((n) => n.id === 'ah')?.props).toMatchObject({
      adHoc: true, adHocOrdering: 'parallel',
    });
    expect(parsed.nodes.find((n) => n.id === 't1')?.props.parentId).toBe('ah');
    expect(parsed.nodes.find((n) => n.id === 'loopTask')?.props)
      .toMatchObject({
        loopType: 'standard', loopMaximum: '5', loopTestBefore: false,
        loopCondition: '${again}',
      });
  });

  it('normalize: subProcess + adHoc=true thành type adHocSubProcess', () => {
    const normalized = normalizeBpmnGraph({
      nodes: [{
        id: 'ah', type: 'subProcess', label: 'AH', x: 0, y: 0,
        props: { adHoc: true, adHocOrdering: 'sequential' },
      }],
      edges: [],
    });
    expect(normalized?.nodes[0].type).toBe('adHocSubProcess');
    expect(normalized?.nodes[0].props.adHocOrdering).toBe('sequential');
  });

  it('validate: ad-hoc rỗng, loop+MI, loopMaximum sai, loop thiếu điều kiện', () => {
    const bad: BpmnGraph = {
      nodes: [
        { id: 's', type: 'startEvent', label: 'S', x: 0, y: 0, props: {} },
        {
          id: 'ah', type: 'adHocSubProcess', label: 'Empty ad hoc',
          x: 100, y: 0, props: { adHoc: true },
        },
        {
          id: 't', type: 'userTask', label: 'Both loops', x: 600, y: 0,
          props: {
            loopType: 'standard', loopMaximum: '0',
            multiInstance: 'parallel', miCollection: '${items}',
          },
        },
        {
          id: 't2', type: 'userTask', label: 'No condition', x: 800, y: 0,
          props: { loopType: 'standard' },
        },
        { id: 'e', type: 'endEvent', label: 'E', x: 1000, y: 0, props: {} },
      ],
      edges: [
        { id: 'f1', source: 's', target: 'ah' },
        { id: 'f2', source: 'ah', target: 't' },
        { id: 'f3', source: 't', target: 't2' },
        { id: 'f4', source: 't2', target: 'e' },
      ],
    };
    const problems = bpmnLocalProblems(bad).join('\n');
    expect(problems).toContain('chưa có activity bên trong');
    expect(problems).toContain('cả standard loop và multi-instance');
    expect(problems).toContain('loopMaximum "0"');
    expect(problems).toContain('chưa có loop condition/maximum');
    // Graph hợp lệ: ad-hoc không cần start/end bên trong.
    expect(bpmnLocalProblems(graph)
      .filter((p) => p.includes('Ad-hoc') || p.includes('Standard loop')))
      .toEqual([]);
  });
});

describe('choreography band 2 phía + conversationLink/global + data/io/pool', () => {
  const graph: BpmnGraph = {
    nodes: [
      {
        id: 'bankPool', type: 'pool', label: 'Bank', x: 40, y: 40,
        w: 760, h: 260,
        props: {
          participantMultiplicityMin: '1', participantMultiplicityMax: '5',
          interfaceName: 'LoanService',
          interfaceOperations: 'approve(loanRequested->loanApproved); ping',
        },
      },
      {
        id: 'customerPool', type: 'pool', label: 'Customer', x: 40, y: 340,
        w: 760, h: 180, props: {},
      },
      { id: 'start', type: 'startEvent', label: 'Start', x: 90, y: 140, props: {} },
      {
        id: 'review', type: 'userTask', label: 'Review', x: 220, y: 118,
        props: {
          ioDataInputs: 'amount:xsd:double; docs:com.acme.Doc[]',
          ioDataOutputs: 'approved:xsd:boolean',
        },
      },
      { id: 'end', type: 'endEvent', label: 'End', x: 460, y: 140, props: {} },
      {
        id: 'loanRef', type: 'dataObject', label: 'Loan', x: 240, y: 300,
        props: {
          dataObjectName: 'loan', dataReference: 'loanData',
          isCollection: true, itemSubjectRef: 'com.acme.Loan',
        },
      },
      {
        id: 'loanRef2', type: 'dataObject', label: 'Loan copy', x: 360, y: 300,
        props: {
          dataObjectName: 'loan', dataReference: 'loanData',
          isCollection: true, itemSubjectRef: 'com.acme.Loan',
        },
      },
      {
        id: 'storeRef', type: 'dataStore', label: 'Loan store', x: 480, y: 300,
        props: {
          dataName: 'loanStore', dataReference: 'loanStoreData',
          isCollection: true, itemSubjectRef: 'com.acme.Loan',
        },
      },
      {
        id: 'choreo', type: 'choreographyTask', label: 'Request loan',
        x: 90, y: 560,
        props: {
          initiatingParticipantName: 'Customer',
          nonInitiatingParticipantName: 'Bank',
          messageName: 'loanRequested',
        },
      },
      {
        id: 'conv', type: 'conversation', label: 'Loan conversation',
        x: 360, y: 560,
        props: { participantName: 'Bank, Customer', globalConversation: true },
      },
      {
        id: 'callConv', type: 'callConversation', label: 'Call support',
        x: 560, y: 560,
        props: { calledElement: 'supportCollaboration', globalConversation: true },
      },
    ],
    edges: [
      { id: 'f1', source: 'start', target: 'review' },
      { id: 'f2', source: 'review', target: 'end' },
      { id: 'a1', source: 'loanRef', target: 'review', kind: 'association' },
      { id: 'a2', source: 'review', target: 'storeRef', kind: 'association' },
      { id: 'v1', source: 'conv', target: 'bankPool', kind: 'conversationLink' },
      { id: 'v2', source: 'conv', target: 'callConv', kind: 'conversationLink' },
    ],
  };

  it('XML: participantRef 2 phía + messageFlowRef + global + link tới pool', async () => {
    const xml = await bpmnGraphToXml(graph, 'shouldA', 'Should A');
    for (const needle of [
      'initiatingParticipantRef="ChoreoParticipant_Customer"',
      '<bpmn:participantRef>ChoreoParticipant_Customer</bpmn:participantRef>',
      '<bpmn:participantRef>ChoreoParticipant_Bank</bpmn:participantRef>',
      '<bpmn:messageFlowRef>choreo_messageFlow</bpmn:messageFlowRef>',
      'id="choreo_messageFlow"',
      'sourceRef="ChoreoParticipant_Customer"',
      'targetRef="ChoreoParticipant_Bank"',
      '<bpmn:globalConversation id="Collaboration_1"',
      '<bpmn:globalConversation id="supportCollaboration"',
      'conversationLink id="v1"',
      'sourceRef="conv" targetRef="bankPool"',
      'participantMultiplicity',
      'minimum="1" maximum="5"',
      '<bpmn:interface id="Interface_LoanService" name="LoanService">',
      '<bpmn:interfaceRef>Interface_LoanService</bpmn:interfaceRef>',
      '<bpmn:operation id="Operation_LoanService_approve" name="approve"',
      '<bpmn:inMessageRef>Message_loanRequested</bpmn:inMessageRef>',
      '<bpmn:outMessageRef>Message_loanApproved</bpmn:outMessageRef>',
      '<bpmn:itemDefinition',
      'structureRef="com.acme.Loan"',
      'itemSubjectRef="Item_com_acme_Loan_collection"',
      'dataObjectRef="loanData"',
      'dataStoreRef="loanStoreData"',
      'ioSpecification id="review_ioSpecification"',
      'dataInput id="review_in_amount"',
      'dataInput id="review_in_docs"', 'name="docs" isCollection="true"',
      'dataOutput id="review_out_approved"',
      '<bpmn:dataInputRefs>review_in_amount</bpmn:dataInputRefs>',
      '<bpmn:dataInputRefs>review_in_docs</bpmn:dataInputRefs>',
      '<bpmn:dataOutputRefs>review_out_approved</bpmn:dataOutputRefs>',
    ]) expect(xml).toContain(needle);
    // Hai reference dùng chung một DataObject loanData.
    expect(xml.match(/<bpmn:dataObject id="loanData"/g)).toHaveLength(1);
    expect(xml.match(/dataObjectReference/g)?.length).toBeGreaterThanOrEqual(2);
  });

  it('roundtrip giữ band/message/global/link/data/io/pool props', async () => {
    const parsed = await bpmnXmlToGraph(
      await bpmnGraphToXml(graph, 'shouldA', 'Should A'),
    );
    const byId = Object.fromEntries(parsed.nodes.map((n) => [n.id, n]));
    expect(byId.choreo.props).toMatchObject({
      initiatingParticipantName: 'Customer',
      nonInitiatingParticipantName: 'Bank',
      messageName: 'loanRequested',
    });
    expect(byId.conv.props).toMatchObject({
      participantName: 'Bank, Customer', globalConversation: true,
    });
    expect(byId.callConv.props).toMatchObject({
      calledElement: 'supportCollaboration', globalConversation: true,
    });
    expect(parsed.edges.find((e) => e.id === 'v1')).toMatchObject({
      source: 'conv', target: 'bankPool', kind: 'conversationLink',
    });
    expect(byId.bankPool.props).toMatchObject({
      participantMultiplicityMin: '1', participantMultiplicityMax: '5',
      interfaceName: 'LoanService',
      interfaceOperations: 'approve(loanRequested->loanApproved); ping',
    });
    expect(byId.loanRef.props).toMatchObject({
      dataReference: 'loanData', isCollection: true,
      itemSubjectRef: 'com.acme.Loan',
    });
    expect(byId.storeRef.props).toMatchObject({
      dataReference: 'loanStoreData', isCollection: true,
      itemSubjectRef: 'com.acme.Loan',
    });
    expect(byId.review.props).toMatchObject({
      ioDataInputs: 'amount:xsd:double; docs:com.acme.Doc[]',
      ioDataOutputs: 'approved:xsd:boolean',
    });
    // Message flow tự sinh giữa participant không thành edge ma.
    expect(parsed.edges.some((e) => e.id === 'choreo_messageFlow')).toBe(false);
  });

  it('normalize graph JSON giữ props mới + kind conversationLink', () => {
    const normalized = normalizeBpmnGraph(JSON.parse(JSON.stringify(graph)));
    const choreo = normalized?.nodes.find((n) => n.id === 'choreo');
    expect(choreo?.props.initiatingParticipantName).toBe('Customer');
    expect(choreo?.props.nonInitiatingParticipantName).toBe('Bank');
    expect(normalized?.edges.find((e) => e.id === 'v1')?.kind)
      .toBe('conversationLink');
    expect(normalized?.nodes.find((n) => n.id === 'conv')
      ?.props.globalConversation).toBe(true);
  });

  it('problems: choreography thiếu band dưới + multiplicity sai + link sai', () => {
    const bad = structuredClone(graph);
    delete bad.nodes.find((n) => n.id === 'choreo')!
      .props.nonInitiatingParticipantName;
    bad.nodes.find((n) => n.id === 'bankPool')!
      .props.participantMultiplicityMin = '9';
    bad.edges.push({
      id: 'vBad', source: 'bankPool', target: 'customerPool',
      kind: 'conversationLink',
    });
    const problems = bpmnLocalProblems(bad).join('\n');
    expect(problems).toContain('non-initiating participant');
    expect(problems).toContain('minimum > maximum');
    expect(problems).toContain('Conversation link');
  });
});

describe('runtime extension elements', () => {
  it('service/user task sinh sr:service+mapping, form/sla reference, formKey', async () => {
    const graph: BpmnGraph = {
      nodes: [
        { id: 'start', type: 'startEvent', label: 'Start', x: 60, y: 100, props: {} },
        {
          id: 'calc', type: 'serviceTask', label: 'Calc', x: 200, y: 78,
          props: {
            serviceKey: 'calcService', operationKey: 'vat',
            mappingIn: 'amount=amount', mappingOut: 'total=totalWithVat',
          },
        },
        {
          id: 'approve', type: 'userTask', label: 'Approve', x: 380, y: 78,
          props: {
            assignee: 'olivia', formKey: 'loanApplication',
            slaKey: 'loanApplicationSLA',
          },
        },
        { id: 'end', type: 'endEvent', label: 'End', x: 560, y: 100, props: {} },
      ],
      edges: [
        { id: 'f1', source: 'start', target: 'calc' },
        { id: 'f2', source: 'calc', target: 'approve' },
        { id: 'f3', source: 'approve', target: 'end' },
      ],
    };
    const xml = await bpmnGraphToXml(graph, 'runtimeExt', 'Runtime Ext');
    expect(xml).toContain('<sr:service key="calcService" operation="vat"');
    expect(xml).toContain('sr:inputMapping');
    expect(xml).toContain('"name":"amount"');
    expect(xml).toContain('sr:outputMapping');
    expect(xml).toContain('"path":"total"');
    expect(xml).toContain('flowable:formKey="loanApplication"');
    expect(xml).toContain('<form:reference key="loanApplication"');
    expect(xml).toContain('<sla:reference key="loanApplicationSLA"');
    const parsed = await bpmnXmlToGraph(xml);
    expect(parsed.nodes.find((n) => n.id === 'calc')?.props).toMatchObject({
      serviceKey: 'calcService', operationKey: 'vat',
      mappingIn: 'amount=amount', mappingOut: 'total=totalWithVat',
    });
    expect(parsed.nodes.find((n) => n.id === 'approve')?.props).toMatchObject({
      formKey: 'loanApplication', slaKey: 'loanApplicationSLA',
    });
  });

  it('auditTask: serviceTask + sr audit props roundtrip, thiếu type bị flag', async () => {
    const graph: BpmnGraph = {
      nodes: [
        { id: 'start', type: 'startEvent', label: 'Start', x: 0, y: 0,
          props: {} },
        { id: 'auditLoan', type: 'auditTask', label: 'Audit loan',
          x: 100, y: 0, props: {
            auditType: 'approval', auditSubType: 'approved',
            auditContent: 'Approved ${customerName}',
            auditCategory: 'loan',
            auditPayload: 'amount=${amount}; status',
            auditCreator: 'initiator',
          } },
        { id: 'end', type: 'endEvent', label: 'End', x: 260, y: 0,
          props: {} },
      ],
      edges: [
        { id: 'f1', source: 'start', target: 'auditLoan' },
        { id: 'f2', source: 'auditLoan', target: 'end' },
      ],
    };
    const xml = await bpmnGraphToXml(graph, 'auditProcess', 'Audit');
    expect(xml).toContain('delegateExpression="${auditTask}"');
    expect(xml).toContain('auditTask="true"');
    expect(xml).toContain('auditType="approval"');
    expect(xml).toContain('auditPayload="amount=${amount}; status"');
    const back = await bpmnXmlToGraph(xml);
    const node = back.nodes.find((n) => n.id === 'auditLoan');
    expect(node?.type).toBe('auditTask');
    expect(node?.props).toMatchObject({
      auditType: 'approval', auditSubType: 'approved',
      auditContent: 'Approved ${customerName}', auditCategory: 'loan',
      auditPayload: 'amount=${amount}; status', auditCreator: 'initiator',
    });
    expect(bpmnLocalProblems(graph).join(' ')).not.toContain('loại kiểm toán');
    const bad: BpmnGraph = {
      ...graph,
      nodes: graph.nodes.map((n) => (n.id === 'auditLoan'
        ? { ...n, props: {} } : n)),
    };
    expect(bpmnLocalProblems(bad).join(' ')).toContain('loại kiểm toán');
  });
});

describe('wave2 dev round1 local problems', () => {
  it('condition sai cú pháp và service task thiếu implementation bị bắt tại chỗ', () => {
    expect(bpmnConditionSyntaxOk('${amount >>== }')).toBe(false);
    expect(bpmnConditionSyntaxOk('${amount > }')).toBe(false);
    expect(bpmnConditionSyntaxOk('${amount > 100}')).toBe(true);
    expect(bpmnConditionSyntaxOk("${outcome == 'approve'}")).toBe(true);
    const graph: BpmnGraph = {
      nodes: [
        { id: 'start', type: 'startEvent', label: 'Start', x: 0, y: 0, props: {} },
        { id: 'svc', type: 'serviceTask', label: 'Svc', x: 100, y: 0, props: {} },
        { id: 'end', type: 'endEvent', label: 'End', x: 260, y: 0, props: {} },
      ],
      edges: [
        { id: 'f1', source: 'start', target: 'svc', condition: '${amount >>== }' },
        { id: 'f2', source: 'svc', target: 'end' },
      ],
    };
    const problems = bpmnLocalProblems(graph).join('\n');
    expect(problems).toContain('chưa đúng cú pháp');
    expect(problems).toContain('chưa chọn dịch vụ');
  });
});
