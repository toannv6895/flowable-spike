import { describe, expect, it } from 'vitest';
import {
  DmnContent, dmnContentToXml, dmnLocalProblems, dmnXmlToContent,
  normalizeDmnContent,
} from './dmnLogic';

// Lát B2 field-first: DMN input binding loại bản ghi/recordId/
// field round-trip content + XML; thiếu một phần bị báo.
describe('dmn record field binding', () => {
  const content: DmnContent = {
    hitPolicy: 'FIRST',
    inputs: [{
      id: 'in_amount', label: 'Số tiền', expression: 'amount',
      typeRef: 'number', recordType: 'order',
      recordIdVariable: 'orderId', recordField: 'total',
    }],
    outputs: [{
      id: 'out', label: 'Duyệt', name: 'approved',
      typeRef: 'boolean',
    }],
    rules: [{
      id: 'r1', inputEntries: ['> 100'], outputEntries: ['true'],
    }],
  };

  it('serialize sr:recordField và parse lại đủ binding', () => {
    const xml = dmnContentToXml(content, 'approve', 'Approve');
    expect(xml).toContain('sr:recordField');
    expect(xml).toContain('typeKey="order"');
    expect(xml).toContain('recordIdVariable="orderId"');
    expect(xml).toContain('field="total"');
    const parsed = dmnXmlToContent(xml);
    expect(parsed?.inputs[0].recordType).toBe('order');
    expect(parsed?.inputs[0].recordIdVariable).toBe('orderId');
    expect(parsed?.inputs[0].recordField).toBe('total');
    const normalized = normalizeDmnContent(content);
    expect(normalized?.inputs[0].recordField).toBe('total');
  });

  it('binding thiếu field bị báo lỗi cục bộ', () => {
    const incomplete: DmnContent = {
      ...content,
      inputs: [{ ...content.inputs[0], recordField: undefined }],
    };
    expect(dmnLocalProblems(incomplete).length)
      .toBeGreaterThan(dmnLocalProblems(content).length);
  });
});
