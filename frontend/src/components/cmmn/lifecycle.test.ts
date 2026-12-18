import { describe, expect, it } from 'vitest';
import { CmmnGraph, defaultCmmnGraph, normalizeCmmnGraph } from './model';
import {
  LIFECYCLE_AUTOMATION_DELEGATE, addLifecyclePreset, addLifecycleProcess,
  addLifecycleSentry, addLifecycleStage, addLifecycleStep,
  deleteLifecycleNode, deleteLifecycleProcess, emailVariables,
  expressionAssignee, insertEmailVariable, moveLifecycleProcess,
  moveLifecycleStep, moveLifecycleStepToProcess, patchAssigneeRouting,
  patchLifecycleNode, patchLifecycleSentry, projectLifecycle,
  regenerateLifecycleSentries, renameLifecycleNode,
} from './lifecycle';
import { cmmnGraphToXml, cmmnXmlToGraph } from './xml';

const graph = (): CmmnGraph => ({
  nodes: [
    { id: 'intake', type: 'stage', label: 'Tiếp nhận', x: 0, y: 0, w: 460, h: 320, props: { lifecycleOrder: 0 } },
    { id: 'approveStage', type: 'stage', label: 'Phê duyệt', x: 520, y: 0, w: 460, h: 320, props: { lifecycleOrder: 1 } },
    { id: 'alt', type: 'stage', label: 'Bổ sung', x: 0, y: 420, w: 460, h: 320, props: { lifecycleKind: 'alternate', lifecycleOrder: 2 } },
    { id: 'collect', type: 'humanTask', label: 'Nhập hồ sơ', x: 40, y: 70, props: { parentId: 'intake', lifecycleOrder: 0, assignee: 'olivia', formKey: 'loanApplication' } },
    { id: 'check', type: 'decisionTask', label: 'Chấm điểm', x: 40, y: 170, props: { parentId: 'intake', lifecycleOrder: 1, decisionKey: 'loanDecision' } },
    { id: 'approve', type: 'humanTask', label: 'Phê duyệt', x: 560, y: 70, props: { parentId: 'approveStage', slaKey: 'loanApplicationSLA' } },
    { id: 'weird', type: 'signalEventListener', label: 'Signal lạ', x: 560, y: 170, props: { parentId: 'approveStage', signalRef: 'x' } },
  ],
  edges: [
    { id: 'manual', kind: 'exit', source: 'approve', target: 'approveStage', condition: '${rejected}' },
  ],
});

describe('Lifecycle projection', () => {
  it('chiếu primary/alternate stage + step, advanced badge, giữ sentry tay', () => {
    const p = projectLifecycle(graph());
    expect(p.primary.map((s) => s.node.label)).toEqual(['Tiếp nhận', 'Phê duyệt']);
    expect(p.alternate.map((s) => s.node.label)).toEqual(['Bổ sung']);
    expect(p.primary[0].steps.map((s) => s.node.id)).toEqual(['collect', 'check']);
    expect(p.advancedCount).toBeGreaterThan(0);
  });

  it('thêm/đổi tên/xóa stage-step, reorder sinh sentry generated', () => {
    let g = graph();
    const stage = addLifecycleStage(g); g = stage.graph;
    const step = addLifecycleStep(g, stage.id); g = step.graph;
    g = renameLifecycleNode(g, step.id, 'Step mới tên');
    expect(g.nodes.find((n) => n.id === step.id)?.label).toBe('Step mới tên');
    g = moveLifecycleStep(g, 'check', 'intake', 'collect');
    const generated = g.edges.filter((e) => e.generated);
    expect(generated.some((e) => e.source === 'check' && e.target === 'collect')).toBe(true);
    expect(g.edges.some((e) => e.id === 'manual')).toBe(true);
    g = deleteLifecycleNode(g, 'intake');
    // Step của stage đã xóa thành orphan, không mất node.
    expect(g.nodes.some((n) => n.id === 'collect')).toBe(true);
    expect(projectLifecycle(g).orphans.map((s) => s.node.id)).toContain('collect');
  });

  it('patch persona/form/SLA/condition/optional/repeatable ghi graph', () => {
    let g = patchLifecycleNode(graph(), 'approve', {
      assignee: 'manager', formKey: 'loanApproval', slaKey: 'sla4h',
      lifecycleCondition: '${riskScore <= 70}', repeatable: true,
    });
    const approve = g.nodes.find((n) => n.id === 'approve');
    expect(approve?.props.assignee).toBe('manager');
    expect(approve?.props.repeatable).toBe(true);
    g = patchLifecycleNode(g, 'collect', { discretionary: true });
    expect(g.nodes.find((n) => n.id === 'collect')?.props.discretionaryParentId)
      .toBe('intake');
    expect(g.edges.filter((e) => e.generated && e.target === 'collect')).toHaveLength(0);
  });

  it('XML round-trip giữ lifecycle metadata + sentry generated + advanced', async () => {
    const g = regenerateLifecycleSentries(graph());
    const xml = await cmmnGraphToXml(g, 'loanCase', 'Loan Case');
    expect(xml).toContain('lifecycleKind="alternate"');
    expect(xml).toContain('sentryGenerated="true"');
    const back = await cmmnXmlToGraph(xml);
    expect(back.nodes.find((n) => n.id === 'alt')?.props.lifecycleKind)
      .toBe('alternate');
    expect(back.edges.some((e) => e.generated && e.target === 'check')).toBe(true);
    expect(back.nodes.some((n) => n.id === 'weird')).toBe(true);
    expect(back.edges.some((e) => e.id === 'manual')).toBe(true);
  });

  it('process thêm/xóa/sắp xếp, step kéo vào process', () => {
    let g = graph();
    const p1 = addLifecycleProcess(g, 'intake'); g = p1.graph;
    const p2 = addLifecycleProcess(g, 'intake'); g = p2.graph;
    g = moveLifecycleStepToProcess(g, 'collect', p1.id);
    let projection = projectLifecycle(g);
    expect(projection.primary[0].processes
      .find((p) => p.id === p1.id)?.steps.map((s) => s.node.id))
      .toEqual(['collect']);
    g = moveLifecycleProcess(g, p2.id, p1.id);
    projection = projectLifecycle(g);
    const fragmentOrder = projection.primary[0].processes
      .filter((p) => p.fragment).map((p) => p.id);
    expect(fragmentOrder).toEqual([p2.id, p1.id]);
    g = deleteLifecycleProcess(g, p1.id);
    expect(g.nodes.some((n) => n.id === 'collect')).toBe(true);
    expect(g.nodes.find((n) => n.id === 'collect')?.props.parentId).toBe('intake');
  });

  it('alternate entry/return + sentry config đầy đủ', async () => {
    let g = patchLifecycleNode(graph(), 'alt', {
      lifecycleEntryCondition: '${missingDocuments}',
      lifecycleReturnStageId: 'intake',
      lifecycleReturnCondition: '${documentsComplete}',
    });
    expect(g.edges.some((e) => e.generated
      && e.id === 'lifecycle_alt_entry_alt'
      && e.condition === '${missingDocuments}')).toBe(true);
    g = addLifecycleSentry(g, 'collect', 'approve');
    const sentry = g.edges.find((e) => e.source === 'collect'
      && e.target === 'approve' && !e.generated);
    expect(sentry).toBeTruthy();
    g = patchLifecycleSentry(g, sentry!.id, {
      kind: 'exit', condition: '${done}', standardEvent: 'complete',
    });
    expect(g.edges.find((e) => e.id === sentry!.id)?.kind).toBe('exit');
    const xml = await cmmnGraphToXml(g, 'loanCase', 'Loan Case');
    expect(xml).toContain('lifecycleEntryCondition="${missingDocuments}"');
    const back = await cmmnXmlToGraph(xml);
    expect(back.nodes.find((n) => n.id === 'alt')
      ?.props.lifecycleReturnStageId).toBe('intake');
  });

  it('parity 3 mode: assignee/entry criterion/plan fragment/alternate qua XML', async () => {
    let g = patchLifecycleNode(graph(), 'approve', {
      assignee: 'manager', lifecycleCondition: '${approved}',
      lifecycleProcess: 'Approval', discretionary: false, repeatable: true,
    });
    g = patchLifecycleNode(g, 'alt', {
      lifecycleKind: 'alternate', lifecycleEntryCondition: '${missing}',
      lifecycleReturnStageId: 'intake',
      lifecycleReturnCondition: '${complete}',
    });
    const xml = await cmmnGraphToXml(g, 'loanCase', 'Loan Case');
    for (const attr of ['lifecycleCondition="${approved}"',
      'lifecycleProcess="Approval"', 'lifecycleKind="alternate"',
      'lifecycleEntryCondition="${missing}"',
      'lifecycleReturnStageId="intake"',
      'lifecycleReturnCondition="${complete}"']) {
      expect(xml).toContain(attr);
    }
    expect(xml).toContain('assignee="manager"');
    const back = await cmmnXmlToGraph(xml);
    const approve = back.nodes.find((n) => n.id === 'approve');
    expect(approve?.props).toMatchObject({
      assignee: 'manager', lifecycleCondition: '${approved}',
      lifecycleProcess: 'Approval', repeatable: true,
    });
    expect(back.nodes.find((n) => n.id === 'alt')?.props).toMatchObject({
      lifecycleKind: 'alternate', lifecycleEntryCondition: '${missing}',
      lifecycleReturnStageId: 'intake',
      lifecycleReturnCondition: '${complete}',
    });
    expect(projectLifecycle(back).primary.flatMap((stage) => stage.steps)
      .map((step) => step.node.id)).toContain('weird');
  });


  it('case mẫu 8 stage gồm alternate, nhiều step/plan fragment, parity XML', async () => {
    const stageNames = ['Tiếp nhận', 'Kiểm tra', 'Thẩm định', 'Phê duyệt',
      'Ký hợp đồng', 'Giải ngân', 'Theo dõi', 'Đóng hồ sơ'];
    const nodes: CmmnGraph['nodes'] = stageNames.map((label, i) => ({
      id: `stage${i}`, type: 'stage' as const, label,
      x: i * 520, y: 0, w: 460, h: 340, props: { lifecycleOrder: i },
    }));
    nodes.push({ id: 'altDocs', type: 'stage', label: 'Bổ sung hồ sơ',
      x: 0, y: 420, w: 460, h: 340,
      props: { lifecycleKind: 'alternate', lifecycleOrder: 8,
        lifecycleEntryCondition: '${missingDocuments}',
        lifecycleReturnStageId: 'stage1',
        lifecycleReturnCondition: '${documentsComplete}' } });
    stageNames.forEach((_, i) => {
      nodes.push({ id: `frag${i}`, type: 'planFragment', label: `Nhóm ${i + 1}`,
        x: i * 520 + 20, y: 60, w: 420, h: 240,
        props: { parentId: `stage${i}`, lifecycleOrder: 0 } });
      nodes.push({ id: `task${i}a`, type: 'humanTask', label: `Việc ${i + 1}.1`,
        x: i * 520 + 40, y: 110,
        props: { parentId: `frag${i}`, lifecycleOrder: 0,
          assignee: 'olivia', candidates: 'loan-reviewers',
          lifecycleCondition: i ? '${approved}' : undefined,
          discretionary: i === 2 } });
      nodes.push({ id: `task${i}b`, type: 'humanTask', label: `Việc ${i + 1}.2`,
        x: i * 520 + 40, y: 210,
        props: { parentId: `stage${i}`, lifecycleOrder: 1, repeatable: i === 6 } });
    });
    nodes.push({ id: 'altTask', type: 'humanTask', label: 'Thu thập giấy tờ',
      x: 40, y: 500, props: { parentId: 'altDocs', assignee: 'olivia' } });
    const g = regenerateLifecycleSentries({ nodes, edges: [],
      caseProps: { caseRoles: 'reviewer:loan-reviewers; approver' } });
    const p = projectLifecycle(g);
    expect(p.primary.map((s) => s.node.label)).toEqual(stageNames);
    expect(p.alternate.map((s) => s.node.label)).toEqual(['Bổ sung hồ sơ']);
    expect(p.primary.flatMap((s) => s.steps)).toHaveLength(16);
    expect(p.primary.every((s) => s.processes.some((x) => x.fragment))).toBe(true);
    const xml = await cmmnGraphToXml(g, 'loanCase8Stage', 'Loan Case 8 Stage');
    expect(xml).toContain('candidateGroups="loan-reviewers"');
    expect(xml).toContain('<cmmn:caseRoles>');
    const back = await cmmnXmlToGraph(xml);
    const p2 = projectLifecycle(back);
    expect(p2.primary.map((s) => s.node.label)).toEqual(stageNames);
    expect(p2.alternate[0].node.props).toMatchObject({
      lifecycleKind: 'alternate',
      lifecycleEntryCondition: '${missingDocuments}',
      lifecycleReturnStageId: 'stage1' });
    expect(back.nodes.find((n) => n.id === 'task2a')?.props)
      .toMatchObject({ assignee: 'olivia', candidates: 'loan-reviewers',
        lifecycleCondition: '${approved}', discretionary: true });
    expect(back.caseProps?.caseRoles).toContain('reviewer');
  });

  it('preset Người/Tự động sinh node chuẩn + approval wiring + transition', async () => {
    let g = graph();
    for (const preset of ['humanForm', 'approval', 'service', 'decision',
      'email', 'generateDocument', 'searchDuplicate', 'updateVariables',
      'process', 'case', 'wait'] as const) {
      const added = addLifecyclePreset(g, 'intake', preset);
      g = added.graph;
      expect(g.nodes.find((n) => n.id === added.id)?.props.lifecyclePreset)
        .toBe(preset);
    }
    const approval = g.nodes.find((n) => n.props.lifecyclePreset === 'approval')!;
    expect(approval.props.approvalApproveStageId).toBe('approveStage');
    expect(approval.props.approvalRejectStageId).toBe('alt');
    expect(g.edges.some((e) => e.generated && e.source === approval.id
      && e.target === 'approveStage'
      && e.condition === "${outcome == 'approve'}")).toBe(true);
    expect(g.edges.some((e) => e.generated && e.source === approval.id
      && e.target === 'alt'
      && e.condition === "${outcome == 'reject'}")).toBe(true);
    const email = g.nodes.find((n) => n.props.lifecyclePreset === 'email')!;
    expect(email.type).toBe('serviceTask');
    expect(email.props).toMatchObject({
      automationKind: 'email',
      delegateExpression: LIFECYCLE_AUTOMATION_DELEGATE,
    });
    expect(email.props.script).toBeUndefined();
    for (const [preset, field] of [
      ['generateDocument', 'documentTemplateKey'],
      ['searchDuplicate', 'duplicateKeyFields'],
      ['updateVariables', 'updateVariables'],
    ] as const) {
      const node = g.nodes.find((n) => n.props.lifecyclePreset === preset)!;
      expect(node.type).toBe('serviceTask');
      expect(node.props.automationKind).toBe(preset);
      expect(node.props.delegateExpression)
        .toBe(LIFECYCLE_AUTOMATION_DELEGATE);
      expect(node.props[field]).toBeTruthy();
    }
    const generate = g.nodes.find(
      (n) => n.props.lifecyclePreset === 'generateDocument')!;
    expect(generate.props).toMatchObject({
      documentTemplateKey: 'acceptanceLetter', documentOutputFormat: 'word',
    });
    expect(generate.props.documentTemplate).toBeUndefined();
    const caseStep = g.nodes.find((n) => n.props.lifecyclePreset === 'case')!;
    expect(caseStep.props).toMatchObject({ waitForChild: true, blocking: true });
    // Sentry tay cùng source/target không bị generated ghi đè.
    g.edges.push({ id: 'manualApproval', kind: 'entry', source: approval.id,
      target: 'approveStage', standardEvent: 'complete',
      condition: '${manualApproved}' });
    g = regenerateLifecycleSentries(g);
    expect(g.edges.find((e) => e.id === 'manualApproval')?.condition)
      .toBe('${manualApproved}');
    expect(g.edges.some((e) => e.generated && e.source === approval.id
      && e.target === 'approveStage')).toBe(false);
    // Transition user sinh user event thật; resolve sinh exit sentry.
    g = patchLifecycleNode(g, 'approveStage', { lifecycleTransition: 'user' });
    expect(g.nodes.some((n) => n.id === 'lifecycle_transition_approveStage'
      && n.type === 'userEventListener')).toBe(true);
    expect(projectLifecycle(g).primary[0].steps
      .some((step) => step.node.id.startsWith('lifecycle_transition_'))).toBe(false);
    g = patchLifecycleNode(g, 'approveStage', { lifecycleTransition: 'resolve' });
    expect(g.nodes.some((n) => n.id === 'lifecycle_transition_approveStage'))
      .toBe(false);
    expect(g.edges.some((e) => e.generated && e.kind === 'exit'
      && e.source === 'approveStage' && e.target === 'intake')).toBe(true);
    const xml = await cmmnGraphToXml(g, 'loanCase', 'Loan Case');
    expect(xml).toContain('lifecyclePreset="approval"');
    expect(xml).toContain('approvalRejectStageId="alt"');
    expect(xml).toContain('lifecycleTransition="resolve"');
    const back = await cmmnXmlToGraph(xml);
    expect(back.nodes.find((n) => n.id === approval.id)?.props)
      .toMatchObject({ lifecyclePreset: 'approval',
        approvalApproveStageId: 'approveStage', approvalRejectStageId: 'alt' });
  });


  it('approval routing user/group/expression/decision/initiator', () => {
    let g = patchAssigneeRouting(graph(), 'approve', 'user', 'manager');
    expect(g.nodes.find((n) => n.id === 'approve')?.props)
      .toMatchObject({ assigneeType: 'user', assignee: 'manager' });
    g = patchAssigneeRouting(g, 'approve', 'group', 'loan-approvers');
    expect(g.nodes.find((n) => n.id === 'approve')?.props)
      .toMatchObject({ assigneeType: 'group', candidates: 'loan-approvers' });
    expect(g.nodes.find((n) => n.id === 'approve')?.props.assignee)
      .toBeUndefined();
    g = patchAssigneeRouting(g, 'approve', 'expression', 'managerId');
    expect(g.nodes.find((n) => n.id === 'approve')?.props).toMatchObject({
      assigneeType: 'expression', assigneeExpression: 'managerId',
      assignee: '${managerId}',
    });
    expect(expressionAssignee('${already}')).toBe('${already}');
    g = patchAssigneeRouting(g, 'approve', 'decision', 'routingDecision');
    expect(g.nodes.find((n) => n.id === 'approve')?.props).toMatchObject({
      assigneeType: 'decision', routingDecisionKey: 'routingDecision',
      assignee: '${routingAssignee}',
    });
    g = patchAssigneeRouting(g, 'approve', 'initiator');
    expect(g.nodes.find((n) => n.id === 'approve')?.props).toMatchObject({
      assigneeType: 'initiator', assignee: '${initiator}',
    });
    expect(g.caseProps?.initiator).toBe('initiator');
  });

  it('email variables từ data contract + hệ thống, insert ${var}', () => {
    const g = { ...graph(), variables: [
      { name: 'customerName' }, { name: 'outcome' }, { name: 'amount' },
    ] };
    expect(emailVariables(g)).toEqual([
      'customerName', 'outcome', 'amount', 'caseInstanceId', 'initiator',
    ]);
    expect(insertEmailVariable('', 'amount')).toBe('${amount}');
    expect(insertEmailVariable('Xin chào', 'customerName'))
      .toBe('Xin chào ${customerName}');
    expect(insertEmailVariable('Case ', 'caseInstanceId'))
      .toBe('Case ${caseInstanceId}');
  });

  it('waitForChild đồng bộ blocking của case task', () => {
    let g = addLifecyclePreset(graph(), 'intake', 'case').graph;
    const caseStep = g.nodes.find((n) => n.props.lifecyclePreset === 'case')!;
    g = patchLifecycleNode(g, caseStep.id, { waitForChild: false });
    expect(g.nodes.find((n) => n.id === caseStep.id)?.props.blocking)
      .toBe(false);
    g = patchLifecycleNode(g, caseStep.id, { waitForChild: true });
    expect(g.nodes.find((n) => n.id === caseStep.id)?.props)
      .toMatchObject({ waitForChild: true, blocking: true });
  });

  it('XML parity props P2/P3: routing/automation/approval link/wait', async () => {
    let g = graph();
    g = patchAssigneeRouting(g, 'approve', 'decision', 'routingDecision');
    g = patchLifecycleNode(g, 'approve', { approvalLinkEnabled: true });
    for (const preset of ['email', 'generateDocument', 'searchDuplicate',
      'updateVariables', 'case'] as const) {
      g = addLifecyclePreset(g, 'intake', preset).graph;
    }
    const email = g.nodes.find((n) => n.props.automationKind === 'email')!;
    g = patchLifecycleNode(g, email.id, {
      emailTo: 'customer@example.com', emailSubject: 'Case ${caseInstanceId}',
      emailBody: 'Xin chào ${customerName}',
      mappingIn: 'customerId=customerId', mappingOut: 'status=status',
    });
    const xml = await cmmnGraphToXml(g, 'loanCase', 'Loan Case');
    for (const attr of [
      'assigneeType="decision"', 'routingDecisionKey="routingDecision"',
      'assignee="${routingAssignee}"', 'approvalLinkEnabled="true"',
      'automationKind="email"', 'automationKind="generateDocument"',
      'automationKind="searchDuplicate"', 'automationKind="updateVariables"',
      'documentTemplateKey="acceptanceLetter"',
      'documentOutputFormat="word"', 'duplicateKeyFields="customerId"',
      'updateVariables="status=updated"', 'waitForChild="true"',
      'delegateExpression="${lifecycleAutomationTask}"',
      'emailTo="customer@example.com"',
    ]) expect(xml).toContain(attr);
    const back = await cmmnXmlToGraph(xml);
    expect(back.nodes.find((n) => n.id === 'approve')?.props).toMatchObject({
      assigneeType: 'decision', routingDecisionKey: 'routingDecision',
      assignee: '${routingAssignee}', approvalLinkEnabled: true,
    });
    expect(back.nodes.find((n) => n.id === email.id)?.props).toMatchObject({
      automationKind: 'email',
      delegateExpression: LIFECYCLE_AUTOMATION_DELEGATE,
      emailTo: 'customer@example.com',
      emailBody: 'Xin chào ${customerName}',
    });
    expect(back.nodes.find((n) => n.props.lifecyclePreset === 'case')?.props)
      .toMatchObject({ waitForChild: true });
    for (const kind of ['generateDocument', 'searchDuplicate',
      'updateVariables'] as const) {
      expect(back.nodes.find((n) => n.props.automationKind === kind)?.type)
        .toBe('serviceTask');
    }
  });

  it('normalize migrate email preset cũ scriptTask -> serviceTask automation', () => {
    const g = normalizeCmmnGraph({ nodes: [
      { id: 'mail', type: 'scriptTask', label: 'Send email', x: 0, y: 0,
        props: { lifecyclePreset: 'email', scriptFormat: 'groovy',
          script: "execution.setVariable('emailQueued', true)",
          emailSubject: 'Hi' } },
    ], edges: [] });
    expect(g?.nodes[0].type).toBe('serviceTask');
    expect(g?.nodes[0].props).toMatchObject({
      automationKind: 'email',
      delegateExpression: LIFECYCLE_AUTOMATION_DELEGATE,
      emailSubject: 'Hi',
    });
    expect(g?.nodes[0].props.script).toBeUndefined();
  });

  it('default graph chiếu được một stage', () => {
    const p = projectLifecycle(defaultCmmnGraph());
    expect(p.primary).toHaveLength(1);
    expect(p.primary[0].steps.length).toBeGreaterThan(0);
  });
});
