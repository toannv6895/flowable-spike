import { describe, expect, it } from 'vitest';
import { DesignModel } from '../api/design';
import {
  findReferences, normalizeVersionRows, whereUsedInApp,
} from './whereUsed';

function model(type: DesignModel['type'], key: string): DesignModel {
  return {
    key, name: key, type, workspaceKey: 'ws', appKey: 'app',
    refKey: key, version: 1, tenantId: 'default',
    createdAt: '', updatedAt: '',
  };
}

describe('whereUsed', () => {
  it('tìm tham chiếu field lồng nhau, bỏ key/name của chính definition', () => {
    const content = {
      key: 'loanProcess',
      name: 'loanApplication',
      nodes: [
        { id: 't1', props: { formKey: 'loanApplication' } },
        { id: 't2', props: { formKey: 'otherForm', slaKey: 'loanSLA' } },
      ],
    };
    expect(findReferences(content, ['loanApplication']))
      .toEqual(['nodes[0].props.formKey']);
    expect(findReferences(
      '<userTask flowable:formKey="loanApplication"/>', ['loanApplication']))
      .toEqual(['(xml/text)']);
    expect(findReferences('loanApplicationExtra', ['loanApplication']))
      .toEqual([]);
  });

  it('quét toàn app, trừ chính model đích', () => {
    const target = model('form', 'loanApplication');
    const bpmn = model('bpmn', 'loanProcess');
    const cmmn = model('cmmn', 'loanCase');
    const contents = new Map<string, unknown>([
      ['form/loanApplication', { key: 'loanApplication', components: [] }],
      ['bpmn/loanProcess', {
        nodes: [{ props: { formKey: 'loanApplication' } }],
      }],
      ['cmmn/loanCase', { nodes: [{ props: { formKey: 'other' } }] }],
    ]);
    const hits = whereUsedInApp(target, [target, bpmn, cmmn], contents);
    expect(hits).toHaveLength(1);
    expect(hits[0].model.key).toBe('loanProcess');
    expect(hits[0].refs).toEqual(['nodes[0].props.formKey']);
  });

  it('version rows: author/time khi có, thiếu -> —, fallback metadata', () => {
    expect(normalizeVersionRows([
      { version: 1, updatedAt: '2026-12-01' },
      { version: 2, createdBy: 'olivia', updatedAt: '2026-12-02' },
    ], { version: 2 })).toEqual([
      { version: 2, author: 'olivia', time: '2026-12-02' },
      { version: 1, author: '—', time: '2026-12-01' },
    ]);
    expect(normalizeVersionRows(null, { version: 3, updatedAt: 't' }))
      .toEqual([{ version: 3, author: '—', time: 't' }]);
  });
});
