import { describe, expect, it } from 'vitest';
import {
  assignmentTargetProblem, bpmnAssignmentPatch, cmmnAssignmentPatch,
  compileAssignmentTarget, deriveAssignmentTarget,
  deriveCmmnAssignmentTarget, effectiveAssignmentTarget,
  localAssignmentPreview, normalizeAssignmentOptions,
  normalizeAssignmentPreview, normalizeSecurityPolicyRules,
  securityPolicyRuleToBackend,
  parseAssignmentTarget, serializeAssignmentTarget, slaEntryFromTarget,
  targetFromSlaEntry,
} from './assignmentTarget';
import {
  addSlaAssignment, listSlaAssignments, removeSlaAssignment,
  setSlaAssignment,
} from './slaAssignment';
import { bpmnGraphToXml, bpmnXmlToGraph } from '../bpmn/xml';
import { defaultBpmnGraph } from '../bpmn/model';
import { cmmnGraphToXml, cmmnXmlToGraph } from '../cmmn/xml';
import { defaultCmmnGraph } from '../cmmn/model';
import { patchLifecycleNode } from '../cmmn/lifecycle';

describe('compile AssignmentTarget', () => {
  it('queue -> candidateGroups theo prefix', () => {
    expect(compileAssignmentTarget({ type: 'group', key: 'approvers' }))
      .toEqual({ candidateGroups: 'approvers' });
    expect(compileAssignmentTarget({ type: 'role', key: 'credit' }))
      .toEqual({ candidateGroups: 'role:credit' });
    expect(compileAssignmentTarget({ type: 'orgUnit', key: 'retail' }))
      .toEqual({ candidateGroups: 'org:unit:retail' });
    expect(compileAssignmentTarget({ type: 'position', key: 'manager' }))
      .toEqual({ candidateGroups: 'org:position:manager' });
  });

  it('personal -> assignee / orgRouting expression', () => {
    expect(compileAssignmentTarget({ type: 'user', key: 'olivia' }))
      .toEqual({ assignee: 'olivia' });
    expect(compileAssignmentTarget({ type: 'managerOf' }))
      .toEqual({ assignee: '${orgRouting.managerOf(initiator)}' });
    expect(compileAssignmentTarget({ type: 'managerOf', key: 'officer1' }))
      .toEqual({ assignee: "${orgRouting.managerOf('officer1')}" });
    expect(compileAssignmentTarget({ type: 'orgUnitManager' }))
      .toEqual({ assignee: '${orgRouting.orgUnitManagerOf(initiator)}' });
    // key = unit code -> bean riêng, không phải orgUnitManagerOf(userId)
    expect(compileAssignmentTarget({ type: 'orgUnitManager', key: 'retail' }))
      .toEqual({ assignee: "${orgRouting.orgUnitManagerOfUnit('retail')}" });
    expect(deriveAssignmentTarget({
      assignee: "${orgRouting.orgUnitManagerOfUnit('retail')}",
    })).toEqual({ type: 'orgUnitManager', key: 'retail' });
    expect(deriveAssignmentTarget({
      assignee: "${orgRouting.orgUnitManagerOf('officer1')}",
    })).toEqual({ type: 'orgUnitManager' });
    expect(compileAssignmentTarget({
      type: 'authority', amountVariable: 'loanAmount',
    })).toEqual({
      assignee: '${orgRouting.authorityFor(loanAmount, initiator)}',
    });
    expect(compileAssignmentTarget({ type: 'authority', amount: 500 }))
      .toEqual({ assignee: '${orgRouting.authorityFor(500, initiator)}' });
    expect(compileAssignmentTarget({ type: 'caseRole', key: 'reviewer' }))
      .toEqual({ assignee: '${caseRole_reviewer}' });
    expect(compileAssignmentTarget({
      type: 'expression', expression: 'managerId',
    })).toEqual({ assignee: '${managerId}' });
    expect(compileAssignmentTarget({
      type: 'expression', expression: '${managerId}',
    })).toEqual({ assignee: '${managerId}' });
  });

  it('fallback personal -> ternary; queue giữ candidateGroups', () => {
    expect(compileAssignmentTarget({
      type: 'managerOf',
      fallback: { type: 'user', key: 'fallbackUser' },
    })).toEqual({
      assignee: "${orgRouting.managerOf(initiator) != null"
        + " ? orgRouting.managerOf(initiator) : 'fallbackUser'}",
    });
    expect(compileAssignmentTarget({
      type: 'group', key: 'approvers',
      fallback: { type: 'user', key: 'fallbackUser' },
    })).toEqual({ candidateGroups: 'approvers' });
  });

  it('thiếu key -> không compile + problem', () => {
    expect(compileAssignmentTarget({ type: 'group' })).toEqual({});
    expect(assignmentTargetProblem('{"type":"group"}'))
      .toContain('chưa chọn');
    expect(assignmentTargetProblem('not-json')).toContain('không hợp lệ');
    expect(assignmentTargetProblem(undefined)).toBeNull();
  });
});

describe('derive từ legacy', () => {
  it('assignee/candidates đơn -> target', () => {
    expect(deriveAssignmentTarget({ assignee: 'olivia' }))
      .toEqual({ type: 'user', key: 'olivia' });
    expect(deriveAssignmentTarget({ candidateGroups: 'role:credit' }))
      .toEqual({ type: 'role', key: 'credit' });
    expect(deriveAssignmentTarget({ candidateGroups: 'org:unit:retail' }))
      .toEqual({ type: 'orgUnit', key: 'retail' });
    expect(deriveAssignmentTarget({ candidateGroups: 'org:position:manager' }))
      .toEqual({ type: 'position', key: 'manager' });
    expect(deriveAssignmentTarget({ candidateUsers: 'olivia' }))
      .toEqual({ type: 'user', key: 'olivia' });
    expect(deriveAssignmentTarget({
      assignee: '${orgRouting.managerOf(initiator)}',
    })).toEqual({ type: 'managerOf' });
    expect(deriveAssignmentTarget({
      assignee: '${orgRouting.authorityFor(amount, initiator)}',
    })).toEqual({ type: 'authority', amountVariable: 'amount' });
    expect(deriveAssignmentTarget({ assignee: '${initiator}' }))
      .toEqual({ type: 'expression', expression: 'initiator' });
  });

  it('nhiều candidate hoặc cả hai -> giữ legacy, không suy', () => {
    expect(deriveAssignmentTarget({ candidateGroups: 'a,b' })).toBeNull();
    expect(deriveAssignmentTarget({
      assignee: 'olivia', candidateGroups: 'approvers',
    })).toBeNull();
    expect(effectiveAssignmentTarget(undefined, { candidateGroups: 'a,b' }))
      .toBeNull();
  });

  it('CMMN legacy assigneeType -> target', () => {
    expect(deriveCmmnAssignmentTarget({
      assigneeType: 'group', candidates: 'approvers',
    })).toEqual({ type: 'group', key: 'approvers' });
    expect(deriveCmmnAssignmentTarget({ assigneeType: 'initiator' }))
      .toEqual({ type: 'expression', expression: 'initiator' });
    expect(deriveCmmnAssignmentTarget({
      assigneeType: 'decision', routingDecisionKey: 'routing',
    })).toEqual({ type: 'expression', expression: 'routingAssignee' });
  });

  it('JSON string round-trip, fallback một cấp', () => {
    const json = serializeAssignmentTarget({
      type: 'managerOf',
      fallback: { type: 'user', key: 'fb', fallback: { type: 'user', key: 'x' } },
    });
    expect(parseAssignmentTarget(json)).toEqual({
      type: 'managerOf', fallback: { type: 'user', key: 'fb' },
    });
    expect(parseAssignmentTarget('{"type":"bogus"}')).toBeNull();
  });
});

describe('patch props', () => {
  it('BPMN patch: JSON + legacy compile, xoá thì xoá cả hai', () => {
    const patch = bpmnAssignmentPatch({ type: 'role', key: 'credit' });
    expect(parseAssignmentTarget(patch.assignmentTarget))
      .toEqual({ type: 'role', key: 'credit' });
    expect(patch.candidateGroups).toBe('role:credit');
    expect(patch.assignee).toBeUndefined();
    expect(bpmnAssignmentPatch(null)).toEqual({
      assignmentTarget: undefined, assignee: undefined,
      candidateUsers: undefined, candidateGroups: undefined,
    });
  });

  it('CMMN patch đồng bộ assigneeType/candidates', () => {
    const patch = cmmnAssignmentPatch({ type: 'orgUnit', key: 'retail' });
    expect(patch.candidates).toBe('org:unit:retail');
    expect(patch.assigneeType).toBe('group');
    expect(cmmnAssignmentPatch({ type: 'managerOf' }).assigneeType)
      .toBe('expression');
    expect(cmmnAssignmentPatch({ type: 'user', key: 'olivia' }).assigneeType)
      .toBe('user');
  });
});

describe('options/preview contract', () => {
  it('normalize options kèm source/memberCount/empty', () => {
    expect(normalizeAssignmentOptions({
      items: [
        { type: 'group', key: 'approvers', label: 'Approvers', source: 'identity', memberCount: 3 },
        { type: 'group', key: 'empty-g', label: 'Empty', memberCount: 0 },
        { label: 'no key' },
      ],
    }, 'group')).toEqual([
      {
        type: 'group', key: 'approvers', label: 'Approvers',
        source: 'identity', memberCount: 3, empty: false,
      },
      {
        type: 'group', key: 'empty-g', label: 'Empty',
        source: undefined, memberCount: 0, empty: true,
      },
    ]);
  });

  it('normalize preview + local preview', () => {
    expect(normalizeAssignmentPreview({
      assignee: 'director1', candidateUsers: [], candidateGroups: [],
      warnings: ['delegated'], empty: false,
    })).toMatchObject({ assignee: 'director1', empty: false });
    expect(localAssignmentPreview({ type: 'group', key: 'approvers' }))
      .toMatchObject({ candidateGroups: ['approvers'], empty: false });
    expect(localAssignmentPreview({ type: 'group' }).empty).toBe(true);
  });
});

describe('SLA assignment entry', () => {
  it('target -> entry legacy đọc được + assignmentTarget giữ nguyên', () => {
    const entry = slaEntryFromTarget('assignee', { type: 'managerOf' });
    expect(entry).toMatchObject({
      type: 'assignee', selection: 'orgRule', rule: 'assigneeManager',
      assignmentTarget: { type: 'managerOf' },
    });
    expect(targetFromSlaEntry(entry)).toEqual({ type: 'managerOf' });
    expect(slaEntryFromTarget('candidateGroups', { type: 'role', key: 'credit' }))
      .toMatchObject({ selection: 'static', value: 'role:credit' });
  });

  it('entry legacy orgRule -> target kèm fallback', () => {
    expect(targetFromSlaEntry({
      type: 'assignee', selection: 'orgRule', rule: 'position',
      positionCode: 'manager', fallbackValue: 'fallbackUser',
    })).toEqual({
      type: 'position', key: 'manager',
      fallback: { type: 'user', key: 'fallbackUser' },
    });
    expect(targetFromSlaEntry({
      type: 'candidateGroups', selection: 'static', value: 'approvers',
    })).toEqual({ type: 'group', key: 'approvers' });
  });

  it('list/set/add/remove trên definition JSON', () => {
    const doc = {
      key: 'sla1',
      assignmentDefinitions: [],
      escalationDefinitions: [{
        stepId: 'esc-1', escalationType: 'completion',
        escalationRelativeType: 'before', escalationTimeValue: '1',
        escalationTimeUnit: 'hour', action: 'assignment', condition: '',
        actionConfig: {
          assignmentPayload: [{
            type: 'assignee', selection: 'orgRule', rule: 'assigneeManager',
          }],
        },
      }],
    };
    const locations = listSlaAssignments(doc);
    expect(locations).toHaveLength(1);
    expect(locations[0]).toMatchObject({
      section: 'escalationDefinitions', stepId: 'esc-1',
      target: { type: 'managerOf' },
    });
    const updated = setSlaAssignment(doc, locations[0], 'assignee',
      { type: 'group', key: 'approvers' });
    // Queue target tự đổi kind assignee -> candidateGroups.
    expect(listSlaAssignments(updated)[0]).toMatchObject({
      kind: 'candidateGroups', target: { type: 'group', key: 'approvers' },
    });
    const added = addSlaAssignment(updated, 'assignmentDefinitions',
      { type: 'authority', amountVariable: 'amount' });
    expect(listSlaAssignments(added)).toHaveLength(2);
    const removed = removeSlaAssignment(added, locations[0]);
    expect(listSlaAssignments(removed)).toHaveLength(1);
    expect((removed.escalationDefinitions as unknown[])).toHaveLength(0);
  });
});

describe('security policy rules', () => {
  it('normalize rules action -> target, bỏ mục hỏng', () => {
    expect(normalizeSecurityPolicyRules([
      { action: 'approve', target: { type: 'role', key: 'credit' } },
      { action: 'view' },
      { target: { type: 'user', key: 'olivia' } },
    ])).toEqual([
      { action: 'approve', target: { type: 'role', key: 'credit' } },
    ]);
  });

  it('ABAC relation/deny/SoD/authority + backend shape', () => {
    const rules = normalizeSecurityPolicyRules([
      { action: 'complete', relation: 'managerChain', sod: true,
        authority: true, amountVariable: 'loanAmount' },
      { effect: 'deny', actions: ['view'],
        subject: { type: 'user', key: 'officer1' } },
      { action: 'document', orgUnit: 'branch' },
    ]);
    expect(rules).toHaveLength(3);
    expect(securityPolicyRuleToBackend(rules[0])).toEqual({
      effect: 'allow', actions: ['complete'], relation: 'managerChain',
      amountVariable: 'loanAmount', sod: true, authority: true,
    });
    expect(securityPolicyRuleToBackend(rules[1])).toEqual({
      effect: 'deny', actions: ['view'],
      subject: { type: 'user', key: 'officer1' },
    });
  });
});

describe('XML round-trip sr:reference', () => {
  it('BPMN userTask: assignmentTarget + authority + compile candidateGroups', async () => {
    const graph = defaultBpmnGraph();
    const node = graph.nodes.find((n) => n.id === 'loanDetails')!;
    node.props = {
      ...node.props,
      ...bpmnAssignmentPatch({ type: 'orgUnit', key: 'retail' }),
      authorityEnforce: true,
      authorityAmountVariable: 'loanAmount',
      segregationOfDuties: true,
    };
    const xml = await bpmnGraphToXml(graph, 'loan', 'Loan');
    expect(xml).toContain('candidateGroups="org:unit:retail"');
    expect(xml).toContain('assignmentTarget=');
    expect(xml).toContain('authorityEnforce="true"');
    expect(xml).toContain('authorityAmountVariable="loanAmount"');
    expect(xml).toContain('segregationOfDuties="true"');
    const back = await bpmnXmlToGraph(xml);
    const restored = back.nodes.find((n) => n.id === 'loanDetails')!;
    expect(parseAssignmentTarget(restored.props.assignmentTarget))
      .toEqual({ type: 'orgUnit', key: 'retail' });
    expect(restored.props.candidateGroups).toBe('org:unit:retail');
    expect(restored.props.authorityEnforce).toBe(true);
    expect(restored.props.authorityAmountVariable).toBe('loanAmount');
    expect(restored.props.segregationOfDuties).toBe(true);
  });

  it('BPMN legacy không target: giữ assignee nguyên trạng', async () => {
    const xml = await bpmnGraphToXml(defaultBpmnGraph(), 'loan', 'Loan');
    expect(xml).toContain('assignee="olivia"');
    expect(xml).not.toContain('assignmentTarget=');
  });

  it('CMMN humanTask: Diagram/Lifecycle patch -> XML -> cùng data', async () => {
    const graph = defaultCmmnGraph();
    const patched = patchLifecycleNode(graph, 'reviewLoan', {
      ...cmmnAssignmentPatch({
        type: 'authority', amountVariable: 'loanAmount',
        fallback: { type: 'user', key: 'fallbackUser' },
      }),
      authorityEnforce: true,
      authorityAmountVariable: 'loanAmount',
      segregationOfDuties: true,
    });
    patched.caseProps = {
      securityPolicyKey: 'loanPolicy',
      securityPolicyRules: JSON.stringify([
        { action: 'approve', target: { type: 'role', key: 'credit' } },
      ]),
      caseRoles: 'reviewer:loan-reviewers',
    };
    const xml = await cmmnGraphToXml(patched, 'loanCase', 'Loan Case');
    expect(xml).toContain('orgRouting.authorityFor(loanAmount, initiator)');
    expect(xml).toContain('assignmentTarget=');
    expect(xml).toContain('authorityEnforce="true"');
    expect(xml).toContain('segregationOfDuties="true"');
    expect(xml).toContain('securityPolicyRules=');
    const back = await cmmnXmlToGraph(xml);
    const restored = back.nodes.find((n) => n.id === 'reviewLoan')!;
    expect(parseAssignmentTarget(restored.props.assignmentTarget)).toEqual({
      type: 'authority', amountVariable: 'loanAmount',
      fallback: { type: 'user', key: 'fallbackUser' },
    });
    expect(restored.props.authorityEnforce).toBe(true);
    expect(restored.props.segregationOfDuties).toBe(true);
    expect(back.caseProps?.securityPolicyRules)
      .toBe(patched.caseProps.securityPolicyRules);
    expect(back.caseProps?.securityPolicyKey).toBe('loanPolicy');
  });

  it('CMMN queue target compile candidateGroups, legacy giữ nguyên khi chưa có target', async () => {
    const legacyXml = await cmmnGraphToXml(defaultCmmnGraph(), 'c', 'C');
    expect(legacyXml).toContain('assignee="olivia"');
    expect(legacyXml).not.toContain('assignmentTarget=');
    const graph = defaultCmmnGraph();
    const node = graph.nodes.find((n) => n.id === 'reviewLoan')!;
    node.props = {
      ...node.props,
      ...cmmnAssignmentPatch({ type: 'position', key: 'manager' }),
    };
    const xml = await cmmnGraphToXml(graph, 'c', 'C');
    expect(xml).toContain('candidateGroups="org:position:manager"');
    const back = await cmmnXmlToGraph(xml);
    expect(back.nodes.find((n) => n.id === 'reviewLoan')?.props.candidates)
      .toBe('org:position:manager');
  });
});
