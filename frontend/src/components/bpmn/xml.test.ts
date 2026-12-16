import { describe, expect, it } from 'vitest';
import { BpmnGraph, defaultBpmnGraph, normalizeBpmnGraph } from './model';
import {
  bpmnGraphDiff, bpmnGraphToXml, bpmnLocalProblemItems, bpmnLocalProblems,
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
