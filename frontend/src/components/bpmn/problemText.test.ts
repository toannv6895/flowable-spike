import { describe, expect, it } from 'vitest';
import {
  bpmnProblemElementId, bpmnProblemText, bpmnServerProblemsNotInLocal,
} from './problemText';
import type { BpmnGraph } from './model';

const graph: BpmnGraph = {
  nodes: [
    { id: 'start', type: 'startEvent', label: 'Start', x: 0, y: 0, props: {} },
    {
      id: 'audit1', type: 'auditTask', label: 'Ghi kiểm toán',
      x: 0, y: 0, props: {},
    },
  ],
  edges: [{
    id: 'flowApprove', source: 'start', target: 'audit1',
    label: 'Duyệt', condition: "${outcome == 'approve'}",
  }],
};

describe('bpmnProblemText (adv-7: no raw code / English in VI panel)', () => {
  it('maps audit-type problem to plain language with element label', () => {
    const text = bpmnProblemText({
      id: 'BPMN_AUDIT_TYPE_MISSING', severity: 'error',
      message: "Audit task 'audit1' has no audit type; deploy is blocked",
    }, graph);
    expect(text).toContain('Ghi kiểm toán');
    expect(text).not.toContain('BPMN_');
    expect(text).not.toContain('has no audit type');
    expect(text).not.toContain('audit1');
  });

  it('maps SLA reference problem without raw key or code', () => {
    const text = bpmnProblemText({
      id: 'BPMN_SLA_REFERENCE_NOT_FOUND', severity: 'error',
      message: "Node 'audit1' SLA reference 'loanApplicationSLA' "
        + 'does not exist in this tenant',
    }, graph);
    expect(text).toContain('SLA');
    expect(text).not.toContain('loanApplicationSLA');
    expect(text).not.toContain('BPMN_');
  });

  it('maps data-object name problem to plain language', () => {
    const text = bpmnProblemText({
      id: 'BPMN_DATA_OBJECT_NAME_MISSING', severity: 'error',
      message: "Data object 'audit1' has no name; deploy is blocked",
    }, graph);
    expect(text).toContain('Ghi kiểm toán');
    expect(text).toContain('tên biến');
    expect(text).not.toContain('BPMN_');
    expect(text).not.toContain('has no name');
  });

  it('unknown problem still renders plain language, never the code', () => {
    const text = bpmnProblemText({
      id: 'BPMN_SOMETHING_NEW', severity: 'warning',
      message: "Node 'audit1' has some engine wording",
    }, graph);
    expect(text).not.toContain('BPMN_');
    expect(text).not.toContain('engine wording');
  });

  it('resolves the element to jump to (node and edge)', () => {
    expect(bpmnProblemElementId({
      id: 'BPMN_AUDIT_TYPE_MISSING', severity: 'error',
      message: "Audit task 'audit1' has no audit type",
    }, graph)).toBe('audit1');
    expect(bpmnProblemElementId({
      id: 'BPMN_CONDITION_INVALID', severity: 'error',
      message: "Sequence flow 'flowApprove' condition is invalid",
    }, graph)).toBe('flowApprove');
  });
  it('dedupes diagram+XML copies of the same server problem', () => {
    const problem = {
      id: 'BPMN_CONDITION_INVALID', severity: 'error',
      message: "Sequence flow 'flowApprove' condition "
        + "'${amount >>== }' is not a valid expression",
    };
    const deduped = bpmnServerProblemsNotInLocal(
      ['Điều kiện "${amount >>== }" chưa đúng cú pháp.'],
      [problem, { ...problem }], graph);
    expect(deduped).toHaveLength(0);
    expect(bpmnServerProblemsNotInLocal([], [problem, { ...problem }],
      graph)).toHaveLength(1);
  });
});

describe('adversarial-1: duplicate XML id in plain language', () => {
  it('names the element, never the raw code', () => {
    const text = bpmnProblemText({
      id: 'BPMN_NODE_ID_DUPLICATE', severity: 'error',
      message: "XML element id 'start' is used by both a startEvent "
        + 'and a userTask; element ids must be unique',
    }, graph);
    expect(text).toContain('Start');
    expect(text).not.toContain('BPMN_');
    expect(text).not.toContain('startEvent');
  });
});

describe('IDREF12/10/13: loop, XML structure, sr conflict, interface', () => {
  it('loop without condition names the fix, not generic problem', () => {
    const text = bpmnProblemText({
      id: 'BPMN_LOOP_CONDITION_MISSING', severity: 'error',
      message: "Standard loop on activity 'audit1' has neither a "
        + 'loop condition nor a loop maximum; deploy is blocked',
    }, graph);
    expect(text).toContain('Ghi kiểm toán');
    expect(text).toContain('điều kiện lặp');
    expect(text).not.toContain('còn vấn đề');
    expect(text).not.toContain('BPMN_');
  });

  it('XML structure text does not tell XML-only models to re-save', () => {
    const text = bpmnProblemText({
      id: 'BPMN_XML_STRUCTURE_INVALID', severity: 'error',
      message: "XML performer 'audit1' is declared after the "
        + 'artifact in subProcess; deploy is blocked',
    }, graph);
    expect(text).toContain('Ghi kiểm toán');
    expect(text).not.toContain('lưu lại từ sơ đồ');
    expect(text).not.toContain('BPMN_');
  });

  it('sr reference conflict and incomplete interface are plain', () => {
    const conflict = bpmnProblemText({
      id: 'BPMN_TASK_REFERENCE_CONFLICT', severity: 'error',
      message: "Task 'audit1' is both a notification task and a "
        + 'decision task; choose one',
    }, graph);
    expect(conflict).toContain('một loại');
    expect(conflict).not.toContain('BPMN_');
    const iface = bpmnProblemText({
      id: 'BPMN_INTERFACE_INCOMPLETE', severity: 'error',
      message: "Interface 'audit1' has no operation; deploy is "
        + 'blocked',
    }, graph);
    expect(iface).toContain('thao tác');
    expect(iface).not.toContain('BPMN_');
    // Blank key: the fix is to pick a notification/decision,
    // not to drop a second kind (IDREF17).
    const blank = bpmnProblemText({
      id: 'BPMN_TASK_REFERENCE_KEY_BLANK', severity: 'error',
      message: "Task 'audit1' has a blank notification key; set "
        + 'the notification or remove the reference',
    }, graph);
    expect(blank).toContain('chưa chọn');
    expect(blank).not.toContain('hai loại');
    expect(blank).not.toContain('BPMN_');
    // IDREF18/22/23: expression syntax, unsupported element and
    // decision table vs service each name their own fix.
    const expr = bpmnProblemText({
      id: 'BPMN_TASK_REFERENCE_EXPRESSION_INVALID',
      severity: 'error',
      message: "Task 'audit1' notification key '${notifKey' is "
        + 'not a valid expression',
    }, graph);
    expect(expr).toContain('biểu thức');
    expect(expr).not.toContain('BPMN_');
    const unsupported = bpmnProblemText({
      id: 'BPMN_TASK_REFERENCE_UNSUPPORTED_ELEMENT',
      severity: 'error',
      message: "Task 'audit1' (userTask) carries a reference",
    }, graph);
    expect(unsupported).toContain('chuyển tham chiếu');
    expect(unsupported).not.toContain('BPMN_');
    const decisionConflict = bpmnProblemText({
      id: 'BPMN_DECISION_REFERENCE_CONFLICT', severity: 'error',
      message: "Task 'audit1' references both a decision table "
        + 'and a decision service; choose one',
    }, graph);
    expect(decisionConflict).toContain('bảng quyết định');
    expect(decisionConflict).toContain('dịch vụ quyết định');
    expect(decisionConflict).not.toContain('(kiểm toán');
  });
});

describe('REG-RAWCODE: decision service + tên kỹ thuật', () => {
  it('ca gốc decision-service nêu đúng cách sửa, không mã/EN thô', () => {
    const text = bpmnProblemText({
      id: 'BPMN_DECISION_SERVICE_REFERENCE_NOT_FOUND', severity: 'error',
      message: "DMN task 'audit1' decision service 'ghostService' "
        + 'does not exist in this tenant',
    }, graph);
    expect(text).toContain('Ghi kiểm toán');
    expect(text).toContain('dịch vụ quyết định');
    expect(text).not.toContain('BPMN_');
    expect(text).not.toContain('does not exist');
    expect(text).not.toContain('ghostService');
  });

  it('message trích UUID/mã thô thì tên hiển thị không lộ token kỹ thuật', () => {
    const uuid = '550e8400-e29b-41d4-a716-446655440000';
    const text = bpmnProblemText({
      id: 'BPMN_SOMETHING_NEW', severity: 'error',
      message: `Node '${uuid}' failed with HTTP 500`,
    });
    expect(text).not.toContain(uuid);
    expect(text).not.toContain('550e8400');
    expect(text).not.toContain('HTTP');
    expect(text).not.toContain('BPMN_');
  });
});
