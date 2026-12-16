import { describe, expect, it } from 'vitest';
import { defaultBpmnGraph, normalizeBpmnGraph } from './model';
import { bpmnGraphToXml, bpmnLocalProblems, bpmnXmlToGraph } from './xml';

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
        { id: 'x', type: 'subProcess', label: 'X', x: 0, y: 0, props: {} },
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
