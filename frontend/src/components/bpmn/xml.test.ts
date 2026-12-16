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
