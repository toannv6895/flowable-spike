import { describe, expect, it } from 'vitest';
import { CmmnGraph } from './model';
import { cmmnGraphToXml, cmmnXmlToGraph } from './xml';

// Lát B2 field-first: field hành động bản ghi trên serviceTask
// CMMN hiện có round-trip XML.
describe('cmmn record action field', () => {
  it('serialize sr:recordAction + delegate và parse lại đủ field', async () => {
    const graph: CmmnGraph = {
      nodes: [
        {
          id: 'stage1', type: 'stage', label: 'Xử lý', x: 0, y: 0,
          w: 500, h: 300, props: {},
        },
        {
          id: 'act', type: 'serviceTask', label: 'Xuất kho',
          x: 60, y: 60,
          props: {
            parentId: 'stage1',
            recordActionKey: 'stock.issue',
            recordTargetVariable: 'orderId',
            recordInputVariables: 'quantity',
            recordIdempotency: '{caseInstanceId}:{activityId}',
          },
        },
      ],
      edges: [],
    };
    const xml = await cmmnGraphToXml(graph, 'stockCase', 'Stock');
    expect(xml).toContain('sr:recordAction');
    expect(xml).toContain('actionKey="stock.issue"');
    expect(xml).toContain('${recordActionTask}');
    const parsed = await cmmnXmlToGraph(xml);
    const act = parsed.nodes.find((node) => node.id === 'act');
    expect(act?.type).toBe('serviceTask');
    expect(act?.props.recordActionKey).toBe('stock.issue');
    expect(act?.props.recordTargetVariable).toBe('orderId');
    expect(act?.props.recordInputVariables).toBe('quantity');
    expect(act?.props.recordIdempotency)
      .toBe('{caseInstanceId}:{activityId}');
  });
});
