import { describe, expect, it } from 'vitest';
import {
  problemNodeId, problemText, serverProblemsNotInLocal,
} from './problemText';
import { friendlyErrorText } from '../errorText';
import type { CmmnGraph } from './model';

describe('cmmn problem text', () => {
  it('form reference warning is plain language, no code', () => {
    const text = problemText({
      id: 'CMMN_FORM_REFERENCE_NOT_FOUND',
      severity: 'warning',
      message: "Node 'reviewLoan' form 'nopeForm' was not found",
    });
    expect(text).toContain('nopeForm');
    expect(text).not.toContain('CMMN_FORM_REFERENCE_NOT_FOUND');
    expect(text).not.toContain('was not found');
  });

  it('undeployed reference error says deploy it first, no code', () => {
    const text = problemText({
      id: 'CMMN_PROCESS_REFERENCE_NOT_DEPLOYED',
      severity: 'error',
      message: "Node 'task1' process reference 'draftProc' exists in "
        + "this tenant but is not deployed yet; deploy 'draftProc' first",
    });
    expect(text).toContain('draftProc');
    expect(text).not.toContain('CMMN_PROCESS_REFERENCE_NOT_DEPLOYED');
    expect(text).not.toContain('not deployed yet;');
  });

  it('decision service errors name service and decision, no code', () => {
    const missing = problemText({
      id: 'CMMN_DECISION_SERVICE_NOT_FOUND',
      severity: 'error',
      message: "Node 'task1' decision service reference 'noSvc' does "
        + 'not exist in this tenant; create the decision service',
    });
    expect(missing).toContain('noSvc');
    expect(missing).not.toContain('CMMN_DECISION_SERVICE');
    expect(missing).not.toContain('does not exist in this tenant');
    const packaged = problemText({
      id: 'CMMN_DECISION_SERVICE_DECISION_NOT_FOUND',
      severity: 'error',
      message: "Node 'task1' decision service 'loanDecisionService' "
        + "uses decision 'loanDecision' which does not exist",
    });
    expect(packaged).toContain('loanDecisionService');
    expect(packaged).toContain('loanDecision');
    expect(packaged).not.toContain('task1');
    const empty = problemText({
      id: 'CMMN_DECISION_SERVICE_EMPTY',
      severity: 'error',
      message: "Node 'task1' decision service 'emptySvc' has no "
        + "decisions; add a decision to 'emptySvc'",
    });
    expect(empty).toContain('emptySvc');
    expect(empty).not.toContain('has no decisions;');
  });

  it('case self-reference warning says recursion, no code', () => {
    const text = problemText({
      id: 'CMMN_CASE_SELF_REFERENCE',
      severity: 'warning',
      message: "Node 'task1' case reference 'selfCase' points at this "
        + 'case itself; it starts a nested case',
    });
    expect(text).toContain('selfCase');
    expect(text).not.toContain('CMMN_CASE_SELF_REFERENCE');
    expect(text).not.toContain('points at this case itself');
  });

  it('problem node id resolves from message', () => {
    const graph = {
      nodes: [{ id: 'reviewLoan', type: 'humanTask', label: 'Review', x: 0, y: 0, props: {} }],
      edges: [],
    } as CmmnGraph;
    expect(problemNodeId({
      id: 'X', severity: 'warning',
      message: "Node 'reviewLoan' form 'nope' was not found",
    }, graph)).toBe('reviewLoan');
  });

  it('applicability warning names element, no engine jargon', () => {
    const graph = {
      nodes: [{ id: 'disc1', type: 'humanTask', label: 'Kiểm tra bổ sung',
        x: 0, y: 0, props: {} }],
      edges: [],
    } as CmmnGraph;
    const text = problemText({
      id: 'CMMN_APPLICABILITY_ENGINE_IGNORED', severity: 'warning',
      message: "Node 'disc1' applicability rule decides when planned",
    }, graph);
    expect(text).toContain('Kiểm tra bổ sung');
    expect(text).not.toContain('OSS');
    expect(text).not.toContain('partial');
    expect(text).not.toContain('disc1');
  });

  it('empty plan fragment is not called a stage', () => {
    const text = problemText({
      id: 'CMMN_PLAN_FRAGMENT_EMPTY', severity: 'warning',
      message: "Plan fragment 'frag1' is empty",
    });
    expect(text.toLowerCase()).toContain('đoạn kế hoạch');
  });

  it('dangling XML references are plain language, no raw ids', () => {
    for (const [id, message] of [
      ['CMMN_DEFINITION_REF_UNKNOWN',
        "Plan item 'pi2' definitionRef 'ghostTask' is not a definition"],
      ['CMMN_SENTRY_REF_UNKNOWN',
        "Criterion 'crit2' sentryRef 'ghostSentry' is not a sentry"],
      ['CMMN_XML_ID_DUPLICATE',
        "Element id 'pi_main' is used more than once in the XML"],
    ] as const) {
      const text = problemText({ id, severity: 'error', message });
      expect(text).not.toContain(id);
      expect(text).not.toContain('ghost');
      expect(text).not.toContain('pi_main');
      expect(text).not.toContain('definitionRef');
      expect(text).not.toContain('sentryRef');
    }
  });

  it('sr conflict, blank key and audit type are plain language', () => {
    const conflict = problemText({
      id: 'CMMN_TASK_REFERENCE_CONFLICT', severity: 'error',
      message: "Task 't1' is both a notification task and a "
        + 'decision task; choose one',
    });
    expect(conflict).toContain('một loại');
    expect(conflict).not.toContain('CMMN_');
    const blank = problemText({
      id: 'CMMN_TASK_REFERENCE_KEY_BLANK', severity: 'error',
      message: "Task 't1' has a blank notification key",
    });
    expect(blank).toContain('chưa chọn');
    expect(blank).not.toContain('hai loại');
    const audit = problemText({
      id: 'CMMN_AUDIT_TYPE_MISSING', severity: 'error',
      message: "Audit task 't1' has no audit type",
    });
    expect(audit).toContain('loại kiểm toán');
    expect(audit).not.toContain('CMMN_');
    // IDREF18/22/23 + raw key humanized without a graph label.
    const expr = problemText({
      id: 'CMMN_TASK_REFERENCE_EXPRESSION_INVALID',
      severity: 'error',
      message: "Task 't1' notification key '${notifKey' is not "
        + 'a valid expression',
    });
    expect(expr).toContain('biểu thức');
    expect(expr).not.toContain('CMMN_');
    const unsupported = problemText({
      id: 'CMMN_TASK_REFERENCE_UNSUPPORTED_ELEMENT',
      severity: 'error',
      message: "Task 't1' (humanTask) carries a reference",
    });
    expect(unsupported).toContain('chuyển tham chiếu');
    const decisionConflict = problemText({
      id: 'CMMN_DECISION_REFERENCE_CONFLICT', severity: 'error',
      message: "Task 't1' references both a decision table and "
        + 'a decision service; choose one',
    });
    expect(decisionConflict).toContain('bảng quyết định');
    expect(decisionConflict).not.toContain('kiểm toán');
    const ghost = problemText({
      id: 'CMMN_NOTIFICATION_REFERENCE_NOT_FOUND',
      severity: 'error',
      message: "Task 't1' notification 'missingNotification' "
        + 'does not exist in this tenant',
    });
    expect(ghost).not.toContain('missingNotification');
    expect(ghost).toContain('Missing Notification');
  });

  it('xml parser error becomes plain language with position', () => {
    const text = friendlyErrorText(
      'unparsable content <broken detected line: 0 column: 18 nested error: unclosed tag');
    expect(text).not.toContain('unparsable');
    expect(text).not.toContain('nested error');
    // Parser 0-based (line 0, column 18) -> người dùng thấy 1-based.
    expect(text).toContain('dòng 1');
    expect(text).toContain('cột 19');
  });
  it('sentry variable and SLA warnings are plain language', () => {
    const sentry = problemText({
      id: 'CMMN_SENTRY_VARIABLE_UNDECLARED', severity: 'warning',
      message: "Sentry condition variable 'approved' is not declared",
    });
    expect(sentry).toContain('approved');
    expect(sentry).not.toContain('CMMN_SENTRY');
    const sla = problemText({
      id: 'CMMN_SLA_REFERENCE_NOT_FOUND', severity: 'warning',
      message: "Node 'reviewLoan' SLA reference 'loanSLA' does not exist",
    });
    expect(sla).toContain('loanSLA');
    expect(sla).not.toContain('does not exist');
    const bean = problemText({
      id: 'CMMN_SENTRY_BEAN_UNKNOWN', severity: 'warning',
      message: "Sentry condition calls 'noSuchBeanXyz.check()'",
    });
    expect(bean).toContain('noSuchBeanXyz');
    expect(bean).not.toContain('CMMN_SENTRY');
    expect(bean).not.toContain('${');
  });

  it('nodes-empty matches local wording so panel dedupes to one line', () => {
    const text = problemText({
      id: 'CMMN_NODES_EMPTY', severity: 'error',
      message: 'At least one plan item node is required',
    });
    expect(text).toBe('Hồ sơ chưa có plan item nào.');
  });

  it('sentry condition syntax error is plain language', () => {
    const text = problemText({
      id: 'CMMN_SENTRY_CONDITION_INVALID', severity: 'error',
      message: "Sentry condition '${approved &&}' is not a valid expression",
    });
    expect(text).toContain('sai cú pháp');
    expect(text).not.toContain('CMMN_SENTRY');
    const toast = friendlyErrorText(
      "Case start failed: Error parsing '${approved &&}': syntax error at position 13");
    expect(toast).not.toContain('Error parsing');
    expect(toast).not.toContain('position 13');
  });

  it('assignee-missing warning says what is missing, not generic', () => {
    const graph = {
      nodes: [{ id: 'discApp', type: 'humanTask', label: 'Disc app',
        x: 0, y: 0, props: {} }],
      edges: [],
    } as CmmnGraph;
    const text = problemText({
      id: 'CMMN_HUMAN_TASK_ASSIGNEE_MISSING', severity: 'warning',
      message: "Human task 'discApp' has no assignee or candidates",
    }, graph);
    expect(text).toContain('Disc app');
    expect(text).toContain('chưa có người xử lý');
    expect(text).not.toContain('cần kiểm tra lại cấu hình');
  });

  it('server sentry-condition error dedupes against the local row', () => {
    const local = ['"Việc người" entry "${approved &&}" sai format '
      + 'điều kiện (vd ${approved}).'];
    const kept = serverProblemsNotInLocal(local, [
      { id: 'CMMN_SENTRY_CONDITION_INVALID', severity: 'error',
        message: "Sentry condition '${approved &&}' is not a valid "
          + 'expression: unexpected end' },
      { id: 'CMMN_SENTRY_VARIABLE_UNDECLARED', severity: 'warning',
        message: "Sentry condition variable 'approved' is not declared" },
    ]);
    expect(kept.map((p) => p.id))
      .toEqual(['CMMN_SENTRY_VARIABLE_UNDECLARED']);
  });
});
