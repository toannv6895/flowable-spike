import { describe, expect, it } from 'vitest';
import { BpmnGraph } from './model';
import { bpmnGraphToXml, bpmnLocalProblems, bpmnXmlToGraph } from './xml';

// Lát B2 field-first: field hành động bản ghi trên serviceTask
// hiện có round-trip XML, không builder/element riêng.
describe('bpmn record action field', () => {
  const graph: BpmnGraph = {
    nodes: [
      { id: 'start', type: 'startEvent', label: 'Start', x: 0, y: 0, props: {} },
      {
        id: 'act', type: 'serviceTask', label: 'Xuất kho', x: 140, y: 0,
        props: {
          recordActionKey: 'stock.issue',
          recordTargetVariable: 'orderId',
          recordInputVariables: 'quantity, reason',
          recordResultVariable: 'issueResult',
          recordIdempotency: '{processInstanceId}:{activityId}',
        },
      },
      { id: 'end', type: 'endEvent', label: 'End', x: 300, y: 0, props: {} },
    ],
    edges: [
      { id: 'f1', source: 'start', target: 'act' },
      { id: 'f2', source: 'act', target: 'end' },
    ],
  };

  it('serialize sr:recordAction + delegate và parse lại đủ field', async () => {
    const xml = await bpmnGraphToXml(graph, 'stockProcess', 'Stock');
    expect(xml).toContain('sr:recordAction');
    expect(xml).toContain('actionKey="stock.issue"');
    expect(xml).toContain('delegateExpression="${recordActionTask}"');
    const parsed = await bpmnXmlToGraph(xml);
    const act = parsed.nodes.find((node) => node.id === 'act');
    expect(act?.props.recordActionKey).toBe('stock.issue');
    expect(act?.props.recordTargetVariable).toBe('orderId');
    expect(act?.props.recordInputVariables).toBe('quantity, reason');
    expect(act?.props.recordResultVariable).toBe('issueResult');
    expect(act?.props.recordIdempotency)
      .toBe('{processInstanceId}:{activityId}');
  });

  it('không báo thiếu implementation, tranh chấp service thì báo', () => {
    expect(bpmnLocalProblems(graph)
      .some((problem) => problem.includes('Xuất kho'))).toBe(false);
    const conflict: BpmnGraph = {
      ...graph,
      nodes: graph.nodes.map((node) => (node.id === 'act'
        ? { ...node, props: { ...node.props, serviceKey: 'svc' } }
        : node)),
    };
    expect(bpmnLocalProblems(conflict).length)
      .toBeGreaterThan(bpmnLocalProblems(graph).length);
  });
});
