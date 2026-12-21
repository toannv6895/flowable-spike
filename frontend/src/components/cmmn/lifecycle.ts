// Lifecycle projection (kiểu Pega Stage/Process/Step) trên CMMN graph.
// Graph vẫn là source of truth: stage -> chevron, planFragment -> process
// group, plan item con -> step card. Phần tử không chiếu gọn được vẫn hiện
// card/badge Advanced và giữ nguyên trong graph; chỉ sửa sâu ở Diagram.
// Thứ tự step sinh sentry entry generated (đánh dấu generated=true) nối
// step trước -> step sau; sentry tay (không generated) không bị đụng.
import { t as tr } from '../../i18n';
import {
  CmmnEdge, CmmnGraph, CmmnNode, CmmnNodeProps, CmmnNodeType, LifecyclePreset,
  defaultStandardEvent, isContainer, nextCmmnId, nodeSize,
} from './model';

export interface LifecycleStep {
  node: CmmnNode;
  process: string;
  advanced: boolean;
  condition?: string;
  /** Độ sâu container so với stage cột: 0 trực tiếp, 1 trong fragment/
   *  stage con, >=2 lồng sâu hơn (badge Advanced, sửa sâu ở Diagram). */
  depth?: number;
}
export interface LifecycleProcess {
  id: string;
  label: string;
  fragment?: CmmnNode;
  steps: LifecycleStep[];
  /** 0 = nhóm trực tiếp của stage; >0 = stage/fragment lồng nhau. */
  depth?: number;
  nestedStage?: boolean;
}
export interface LifecycleStage {
  node: CmmnNode;
  alternate: boolean;
  processes: LifecycleProcess[];
  steps: LifecycleStep[];
}
export interface LifecycleProjection {
  primary: LifecycleStage[];
  alternate: LifecycleStage[];
  orphans: LifecycleStep[];
  advancedCount: number;
}

const SIMPLE_TYPES = new Set<CmmnNodeType>([
  'humanTask', 'task', 'serviceTask', 'scriptTask', 'httpTask',
  'processTask', 'caseTask', 'decisionTask', 'auditTask', 'milestone',
  'userEventListener', 'timerEvent',
]);

export function isAdvancedNode(graph: CmmnGraph, node: CmmnNode): boolean {
  if (!SIMPLE_TYPES.has(node.type)) return true;
  const p = node.props;
  if (p.applicabilityRule || p.completionNeutralRule || p.manualActivation
    || p.required || p.planningTableId || p.securityPolicyKey
    || p.completionCondition) return true;
  // Sentry tay / exit sentry là semantics Diagram, Lifecycle không sửa.
  return graph.edges.some((e) => !e.generated
    && (e.target === node.id || e.source === node.id)
    && (e.kind === 'exit' || Boolean(e.condition)));
}

const byOrder = (a: CmmnNode, b: CmmnNode) => (
  (a.props.lifecycleOrder ?? Number.MAX_SAFE_INTEGER)
  - (b.props.lifecycleOrder ?? Number.MAX_SAFE_INTEGER)
  || a.x - b.x || a.y - b.y || a.label.localeCompare(b.label));

function stepOf(
  graph: CmmnGraph, node: CmmnNode, process: string, depth = 0,
): LifecycleStep {
  const generated = graph.edges.find((e) => e.generated && e.target === node.id);
  return {
    node, process, depth,
    // Lồng sâu hơn một cấp container: Lifecycle chỉ chiếu + badge
    // Advanced, không giấu step và không biến thành orphan.
    advanced: depth >= 2 || isAdvancedNode(graph, node),
    condition: node.props.lifecycleCondition || generated?.condition,
  };
}

/** Chiếu graph -> stage/step; không sửa graph.
 * Chỉ stage cấp cao nhất thành cột chevron; stage con và planFragment
 * lồng nhau thành nhóm thụt cấp trong cột cha, step của chúng vẫn thuộc
 * stage cha (không mất hierarchy, không thành orphan). */
export function projectLifecycle(graph: CmmnGraph): LifecycleProjection {
  const byId = new Map(graph.nodes.map((n) => [n.id, n]));
  const childrenOf = (parentId?: string) => graph.nodes
    .filter((n) => n.props.parentId === parentId).sort(byOrder);
  const isTopStage = (node: CmmnNode) => {
    const parent = node.props.parentId ? byId.get(node.props.parentId) : undefined;
    return !parent || !isContainer(parent.type);
  };
  const stages = graph.nodes
    .filter((n) => n.type === 'stage' && isTopStage(n)).sort(byOrder);
  // Nhóm đệ quy: container con (stage/fragment) thành nhóm depth+1,
  // step trực tiếp của container thuộc nhóm của container đó.
  const collectProcesses = (
    container: CmmnNode, depth: number, seen: Set<string>,
  ): LifecycleProcess[] => {
    const processes: LifecycleProcess[] = [];
    const direct: LifecycleStep[] = [];
    for (const child of childrenOf(container.id)) {
      if (seen.has(child.id)) continue;
      if (isContainer(child.type)) {
        const childSeen = new Set(seen).add(child.id);
        const inner = collectProcesses(child, depth + 1, childSeen);
        const ownSteps = inner
          .filter((group) => group.id === `${child.id}:steps`)
          .flatMap((group) => group.steps);
        processes.push({
          id: child.id, label: child.label, fragment: child,
          steps: ownSteps, depth: depth + 1,
          nestedStage: child.type === 'stage',
        });
        processes.push(...inner.filter(
          (group) => group.id !== `${child.id}:steps`));
      } else if (!child.id.startsWith('lifecycle_transition_')) {
        direct.push(stepOf(
          graph, child, child.props.lifecycleProcess || 'Steps', depth));
      }
    }
    if (direct.length > 0 || (depth === 0 && processes.length === 0)) {
      processes.unshift({
        id: `${container.id}:steps`, label: tr('cmmn.steps'),
        steps: direct, depth,
      });
    }
    return processes;
  };
  const primary: LifecycleStage[] = [];
  const alternate: LifecycleStage[] = [];
  for (const stage of stages) {
    const processes = collectProcesses(stage, 0, new Set([stage.id]));
    const item = {
      node: stage,
      alternate: stage.props.lifecycleKind === 'alternate',
      processes,
      steps: processes.flatMap((process) => process.steps)
        .sort((a, b) => byOrder(a.node, b.node)),
    };
    (item.alternate ? alternate : primary).push(item);
  }
  const inStage = new Set([...primary, ...alternate]
    .flatMap((s) => s.steps.map((step) => step.node.id)));
  const orphans = graph.nodes
    .filter((n) => !isContainer(n.type)
      && !n.id.startsWith('lifecycle_transition_') && !inStage.has(n.id))
    .sort(byOrder)
    .map((n) => stepOf(graph, n, n.props.lifecycleProcess || 'Steps'));
  const advancedCount = [...primary, ...alternate]
    .flatMap((s) => s.steps).concat(orphans)
    .filter((s) => s.advanced).length;
  return { primary, alternate, orphans, advancedCount };
}

const clone = (graph: CmmnGraph): CmmnGraph => JSON.parse(JSON.stringify(graph)) as CmmnGraph;

/**
 * Sinh lại sentry generated theo thứ tự step trong từng stage: step sau chờ
 * step trước complete/occur; step đầu chờ stage start nếu có điều kiện.
 * Step optional (discretionary) không nằm trong chuỗi. Sentry tay giữ nguyên.
 */
export function regenerateLifecycleSentries(graph: CmmnGraph): CmmnGraph {
  const next = clone(graph);
  const manual = next.edges.filter((e) => !e.generated);
  next.edges = [...manual];
  // User transition cần user event listener thật; node deterministic để
  // regenerate không nhân bản, bỏ khi transition không còn là user.
  const primaryStages = next.nodes
    .filter((n) => n.type === 'stage' && n.props.lifecycleKind !== 'alternate')
    .sort(byOrder);
  const wantedListeners = new Set(primaryStages.slice(1)
    .filter((stage) => stage.props.lifecycleTransition === 'user')
    .map((stage) => `lifecycle_transition_${stage.id}`));
  next.nodes = next.nodes.filter((node) => (
    !node.id.startsWith('lifecycle_transition_') || wantedListeners.has(node.id)));
  next.edges = next.edges.filter((edge) => (
    !edge.source.startsWith('lifecycle_transition_')
    || wantedListeners.has(edge.source)));
  primaryStages.slice(1).forEach((stage, index) => {
    if (stage.props.lifecycleTransition !== 'user') return;
    const id = `lifecycle_transition_${stage.id}`;
    if (!next.nodes.some((node) => node.id === id)) {
      const prev = primaryStages[index];
      next.nodes.push({
        id, type: 'userEventListener', label: tr('cmmn.move', [stage.label]),
        x: prev.x + 40, y: prev.y + prev.h! - 90,
        props: { parentId: prev.id, lifecycleOrder: 999 },
      });
    }
  });
  const projection = projectLifecycle(next);
  const pushGenerated = (edge: CmmnEdge) => {
    // Sentry tay cùng source/target/kind là chủ ý Diagram: không sinh trùng
    // và không ghi đè condition/standardEvent của người dùng.
    if (manual.some((e) => e.source === edge.source
      && e.target === edge.target && e.kind === edge.kind)) return;
    if (!next.edges.some((e) => e.id === edge.id)) next.edges.push(edge);
  };
  for (const stage of [...projection.primary, ...projection.alternate]) {
    const chain = stage.steps.filter((s) => !s.node.props.discretionary
      && (s.depth ?? 0) <= 1);
    chain.forEach((step, index) => {
      const condition = step.node.props.lifecycleCondition || undefined;
      if (index === 0 && !condition) return;
      const source = index === 0 ? stage.node : chain[index - 1].node;
      pushGenerated({
        id: `lifecycle_${source.id}_${step.node.id}`,
        kind: 'entry', source: source.id, target: step.node.id,
        standardEvent: index === 0 ? 'start' : defaultStandardEvent(source.type),
        condition, generated: true,
      });
    });
  }
  // Stage transition primary: auto = entry sentry stage trước complete;
  // user = user event listener occur; resolve xử lý exit ở dưới.
  projection.primary.slice(1).forEach((stage, index) => {
    const prev = projection.primary[index];
    if (stage.node.props.lifecycleTransition === 'user') {
      pushGenerated({
        id: `lifecycle_transition_entry_${stage.node.id}`, kind: 'entry',
        source: `lifecycle_transition_${stage.node.id}`,
        target: stage.node.id, standardEvent: 'occur', generated: true,
      });
      return;
    }
    const approvals = prev.steps.filter((step) => (
      step.node.props.lifecyclePreset === 'approval'
      || step.node.props.approvalApproveStageId
      || step.node.props.approvalRejectStageId));
    const routed = approvals.flatMap((step) => [
      step.node.props.approvalApproveStageId === stage.node.id
        ? { step, outcome: 'approve' } : null,
      step.node.props.approvalRejectStageId === stage.node.id
        ? { step, outcome: 'reject' } : null,
    ]).filter(Boolean) as { step: LifecycleStep; outcome: string }[];
    if (routed.length > 0) {
      routed.forEach(({ step, outcome }) => pushGenerated({
        id: `lifecycle_approval_${outcome}_${step.node.id}_${stage.node.id}`,
        kind: 'entry', source: step.node.id, target: stage.node.id,
        standardEvent: 'complete',
        condition: `\${outcome == '${outcome}'}`,
        label: outcome === 'approve' ? 'On approve' : 'On reject',
        generated: true,
      }));
    } else if (approvals.length === 0) {
      pushGenerated({
        id: `lifecycle_stage_entry_${stage.node.id}`, kind: 'entry',
        source: prev.node.id, target: stage.node.id,
        standardEvent: 'complete', generated: true,
      });
    }
  });
  // Approval wiring tới alternate/non-next stage.
  for (const node of next.nodes) {
    if (node.props.lifecyclePreset !== 'approval'
      && !node.props.approvalApproveStageId
      && !node.props.approvalRejectStageId) continue;
    ([['approve', node.props.approvalApproveStageId],
      ['reject', node.props.approvalRejectStageId]] as const)
      .forEach(([outcome, stageId]) => {
        if (!stageId || !next.nodes.some((n) => n.id === stageId && n.type === 'stage')) return;
        pushGenerated({
          id: `lifecycle_approval_${outcome}_${node.id}_${stageId}`,
          kind: 'entry', source: node.id, target: stageId,
          standardEvent: 'complete',
          condition: `\${outcome == '${outcome}'}`,
          label: outcome === 'approve' ? 'On approve' : 'On reject',
          generated: true,
        });
      });
  }
  // Resolve: stage complete thì exit các primary stage còn lại để case kết thúc.
  for (const stage of projection.primary) {
    if (stage.node.props.lifecycleTransition !== 'resolve') continue;
    stage.node.props.autoComplete = true;
    for (const other of projection.primary) {
      if (other.node.id === stage.node.id) continue;
      pushGenerated({
        id: `lifecycle_resolve_exit_${stage.node.id}_${other.node.id}`,
        kind: 'exit', source: stage.node.id, target: other.node.id,
        standardEvent: 'complete', label: tr('common.resolve'), generated: true,
      });
    }
  }
  for (const stage of projection.alternate) {
    const entry = stage.node.props.lifecycleEntryCondition;
    const returnId = stage.node.props.lifecycleReturnStageId;
    const returnStage = next.nodes.find((n) => n.id === returnId);
    if (entry && returnStage) {
      pushGenerated({
        id: `lifecycle_alt_entry_${stage.node.id}`, kind: 'entry',
        source: returnStage.id, target: stage.node.id,
        standardEvent: 'start', condition: entry,
        label: tr('cmmn.alternateEntry'), generated: true,
      });
    }
  }
  return next;
}

function renumber(graph: CmmnGraph): CmmnGraph {
  const projection = projectLifecycle(graph);
  [...projection.primary, ...projection.alternate].forEach((stage, i) => {
    const node = graph.nodes.find((n) => n.id === stage.node.id);
    if (node) node.props.lifecycleOrder = i;
    stage.steps.forEach((step, j) => {
      const stepNode = graph.nodes.find((n) => n.id === step.node.id);
      if (stepNode) stepNode.props.lifecycleOrder = j;
    });
  });
  return graph;
}

const STEP_TOP = 70;
const STEP_ROW = 95;
const STEP_LEFT = 40;
const STAGE_BOTTOM_PAD = 36;

/** Stage giãn chiều cao ôm step mới (chỉ lớn thêm) để Diagram không
 *  hiện node nửa ngoài biên khi thêm từ Lifecycle. */
function growStageForStep(
  stage: CmmnNode, siblingCount: number, type: CmmnNodeType,
): void {
  const needed = STEP_TOP + siblingCount * STEP_ROW
    + nodeSize({ id: '', type, label: '', x: 0, y: 0, props: {} }).h
    + STAGE_BOTTOM_PAD;
  stage.h = Math.max(stage.h ?? 0, needed);
}

export function addLifecycleStage(
  graph: CmmnGraph, alternate = false,
): { graph: CmmnGraph; id: string } {
  const next = clone(graph);
  const stages = next.nodes.filter((n) => n.type === 'stage');
  const id = nextCmmnId('stage');
  next.nodes.push({
    id, type: 'stage',
    label: alternate ? 'Alternate stage' : `Stage ${stages.length + 1}`,
    x: 90 + stages.length * 500, y: alternate ? 520 : 80, w: 460, h: 320,
    props: {
      autoComplete: true,
      lifecycleKind: alternate ? 'alternate' : 'primary',
      lifecycleOrder: stages.length,
    },
  });
  return { graph: renumber(next), id };
}

export function addLifecycleStep(
  graph: CmmnGraph, stageId: string, type: CmmnNodeType = 'humanTask',
): { graph: CmmnGraph; id: string } {
  const next = clone(graph);
  const stage = next.nodes.find((n) => n.id === stageId && isContainer(n.type));
  if (!stage) return { graph, id: '' };
  const siblings = next.nodes.filter((n) => n.props.parentId === stageId);
  const id = nextCmmnId(type);
  next.nodes.push({
    id, type, label: type === 'humanTask' ? tr('cmmn.newStep') : type === 'processTask' ? 'Process task' : 'Automation step',
    x: stage.x + STEP_LEFT, y: stage.y + STEP_TOP + siblings.length * STEP_ROW,
    props: { parentId: stageId, lifecycleOrder: siblings.length },
  });
  growStageForStep(stage, siblings.length, type);
  return { graph: regenerateLifecycleSentries(renumber(next)), id };
}

/** Delegate backend chạy mọi automation preset (email/document/...). */
export const LIFECYCLE_AUTOMATION_DELEGATE = '${lifecycleAutomationTask}';

export type AssigneeType = NonNullable<CmmnNodeProps['assigneeType']>;

/** "managerId" -> "${managerId}"; đã có ${...} thì giữ nguyên. */
export function expressionAssignee(expression?: string): string | undefined {
  const value = (expression || '').trim();
  if (!value) return undefined;
  return value.startsWith('${') && value.endsWith('}') ? value : `\${${value}}`;
}

/**
 * Đổi cách routing assignee của approval/human task. value là giá trị
 * nhập kèm theo loại (user/group/expression/routing decision key);
 * trống thì giữ giá trị cũ tương ứng. Initiator đồng thời đặt
 * caseProps.initiator='initiator' để engine ghi người khởi tạo.
 */
export function patchAssigneeRouting(
  graph: CmmnGraph, id: string, type: AssigneeType, value?: string,
): CmmnGraph {
  const node = graph.nodes.find((n) => n.id === id);
  if (!node) return graph;
  const plainAssignee = node.props.assignee
    && !node.props.assignee.startsWith('${') ? node.props.assignee : undefined;
  const patch: Partial<CmmnNodeProps> = { assigneeType: type };
  if (type === 'user') {
    patch.assignee = value ?? plainAssignee;
  } else if (type === 'group') {
    patch.candidates = value ?? node.props.candidates;
    patch.assignee = undefined;
  } else if (type === 'expression') {
    patch.assigneeExpression = value ?? node.props.assigneeExpression;
    patch.assignee = expressionAssignee(patch.assigneeExpression);
  } else if (type === 'decision') {
    patch.routingDecisionKey = value ?? node.props.routingDecisionKey;
    patch.assignee = '${routingAssignee}';
  } else {
    patch.assignee = '${initiator}';
  }
  const next = patchLifecycleNode(graph, id, patch);
  if (type === 'initiator') {
    next.caseProps = { ...next.caseProps, initiator: 'initiator' };
  }
  return next;
}

/** Biến chèn được vào email: data contract + biến hệ thống, không trùng. */
export function emailVariables(graph: CmmnGraph): string[] {
  const names = (graph.variables || []).map((v) => v.name).filter(Boolean);
  for (const name of ['caseInstanceId', 'initiator', 'outcome']) {
    if (!names.includes(name)) names.push(name);
  }
  return names;
}

/** Chèn ${variable} vào cuối text (giữ khoảng trắng phân cách nếu cần). */
export function insertEmailVariable(text: string | undefined, variable: string): string {
  const current = text || '';
  const token = `\${${variable}}`;
  if (!current) return token;
  return /\s$/.test(current) ? `${current}${token}` : `${current} ${token}`;
}

const LIFECYCLE_PRESETS: Record<LifecyclePreset, {
  type: CmmnNodeType; label: string; props: Partial<CmmnNodeProps>;
}> = {
  // No silent default form: a new human task starts unattached and
  // the modeller picks a form explicitly (error prevention).
  humanForm: { type: 'humanTask', label: tr('cmmn.humanTask'), props: {} },
  approval: { type: 'humanTask', label: tr('common.approval'), props: { assigneeType: 'user' } },
  service: { type: 'serviceTask', label: tr('common.serviceTask'), props: { serviceKey: 'customerService' } },
  decision: { type: 'decisionTask', label: tr('cmmn.decisionTask'), props: { decisionKey: 'loanDecision' } },
  email: {
    type: 'serviceTask', label: tr('cmmn.sendEmail'),
    props: {
      automationKind: 'email',
      delegateExpression: LIFECYCLE_AUTOMATION_DELEGATE,
      emailSubject: 'Case update', emailBody: 'Case ${caseInstanceId}',
    },
  },
  generateDocument: {
    type: 'serviceTask', label: tr('cmmn.generateDocument'),
    props: {
      automationKind: 'generateDocument',
      delegateExpression: LIFECYCLE_AUTOMATION_DELEGATE,
      documentTemplateKey: 'acceptanceLetter',
      documentOutputFormat: 'word',
    },
  },
  searchDuplicate: {
    type: 'serviceTask', label: tr('cmmn.searchDuplicate'),
    props: {
      automationKind: 'searchDuplicate',
      delegateExpression: LIFECYCLE_AUTOMATION_DELEGATE,
      duplicateKeyFields: 'customerId',
    },
  },
  updateVariables: {
    type: 'serviceTask', label: tr('cmmn.updateVariables'),
    props: {
      automationKind: 'updateVariables',
      delegateExpression: LIFECYCLE_AUTOMATION_DELEGATE,
      updateVariables: 'status=updated',
    },
  },
  process: { type: 'processTask', label: tr('cmmn.processTask'), props: { processKey: 'loanApproval' } },
  case: { type: 'caseTask', label: tr('cmmn.caseTask'), props: { caseKey: 'loanCase', waitForChild: true, blocking: true } },
  wait: { type: 'timerEvent', label: tr('cmmn.wait'), props: { timerDuration: 'PT1H' } },
  milestone: { type: 'milestone', label: tr('cmmn.milestone'), props: {} },
  userEvent: { type: 'userEventListener', label: tr('cmmn.userEvent'), props: {} },
  discretionary: {
    type: 'humanTask', label: tr('cmmn.humanTask'),
    props: { discretionary: true },
  },
};

export function addLifecyclePreset(
  graph: CmmnGraph, stageId: string, preset: LifecyclePreset,
): { graph: CmmnGraph; id: string } {
  const next = clone(graph);
  const stage = next.nodes.find((n) => n.id === stageId && n.type === 'stage');
  if (!stage) return { graph, id: '' };
  const def = LIFECYCLE_PRESETS[preset];
  const siblings = next.nodes.filter((n) => n.props.parentId === stageId
    && !n.id.startsWith('lifecycle_transition_'));
  const id = nextCmmnId(def.type);
  const stages = next.nodes.filter((n) => n.type === 'stage'
    && n.props.lifecycleKind !== 'alternate').sort(byOrder);
  const stageIndex = stages.findIndex((n) => n.id === stageId);
  next.nodes.push({
    id, type: def.type, label: def.label,
    x: stage.x + STEP_LEFT, y: stage.y + STEP_TOP + siblings.length * STEP_ROW,
    props: {
      parentId: stageId, lifecycleOrder: siblings.length,
      lifecyclePreset: preset, ...def.props,
      ...(preset === 'discretionary'
        ? { discretionaryParentId: stageId } : {}),
      ...(preset === 'approval' ? {
        approvalApproveStageId: stages[stageIndex + 1]?.id,
        approvalRejectStageId: next.nodes.find((n) => n.type === 'stage'
          && n.props.lifecycleKind === 'alternate')?.id,
      } : {}),
    },
  });
  growStageForStep(stage, siblings.length, def.type);
  return { graph: regenerateLifecycleSentries(renumber(next)), id };
}

export function deleteLifecycleNode(graph: CmmnGraph, id: string): CmmnGraph {
  const next = clone(graph);
  const target = next.nodes.find((n) => n.id === id);
  if (!target) return graph;
  if (target.type === 'stage' || target.type === 'planFragment') {
    // Xóa container không xóa step: step reparent về container cha của
    // fragment (hoặc orphan khi xóa stage) để không mất dữ liệu và
    // không để parentId treo. Discretionary của container bị xóa thì
    // tắt discretionary thay vì giữ owner treo.
    const grandParent = target.type === 'planFragment'
      ? target.props.parentId : undefined;
    for (const node of next.nodes) {
      if (node.props.parentId === id) {
        if (grandParent && grandParent !== node.id) {
          node.props.parentId = grandParent;
        } else {
          delete node.props.parentId;
        }
      }
      if (node.props.discretionaryParentId === id) {
        delete node.props.discretionaryParentId;
        node.props.discretionary = false;
      }
    }
  }
  // Xóa planning-table owner (human task/stage): discretionary item
  // không giữ discretionaryParentId treo — tắt discretionary, giữ step.
  for (const node of next.nodes) {
    if (node.props.discretionaryParentId === id) {
      delete node.props.discretionaryParentId;
      node.props.discretionary = false;
    }
    if (node.props.planningTableParentId === id) {
      delete node.props.planningTableParentId;
    }
  }
  // Không để ref treo tới stage vừa xoá: approval routing + alternate
  // return phải bị xoá cùng lúc, không im lặng mất routing khi regenerate.
  for (const node of next.nodes) {
    if (node.props.approvalApproveStageId === id) {
      delete node.props.approvalApproveStageId;
    }
    if (node.props.approvalRejectStageId === id) {
      delete node.props.approvalRejectStageId;
    }
    if (node.props.lifecycleReturnStageId === id) {
      delete node.props.lifecycleReturnStageId;
    }
  }
  next.nodes = next.nodes.filter((n) => n.id !== id);
  next.edges = next.edges.filter((e) => e.source !== id && e.target !== id);
  return regenerateLifecycleSentries(renumber(next));
}

export function renameLifecycleNode(
  graph: CmmnGraph, id: string, label: string,
): CmmnGraph {
  const next = clone(graph);
  const node = next.nodes.find((n) => n.id === id);
  if (node && label.trim()) node.label = label.trim();
  return next;
}

export function patchLifecycleNode(
  graph: CmmnGraph, id: string, patch: Partial<CmmnNodeProps>,
): CmmnGraph {
  const next = clone(graph);
  const node = next.nodes.find((n) => n.id === id);
  if (!node) return graph;
  node.props = { ...node.props, ...patch };
  for (const key of Object.keys(node.props) as (keyof CmmnNodeProps)[]) {
    if (node.props[key] === '' || node.props[key] === false
      && key !== 'blocking') {
      if (key !== 'discretionary' && key !== 'repeatable') delete node.props[key];
      else if (!node.props[key]) delete node.props[key];
    }
  }
  if (patch.discretionary === true && node.props.parentId) {
    node.props.discretionaryParentId = node.props.parentId;
  }
  if (patch.discretionary === false) delete node.props.discretionaryParentId;
  // Wait for child case chính là blocking của case task.
  if (patch.waitForChild !== undefined) node.props.blocking = patch.waitForChild;
  return regenerateLifecycleSentries(next);
}

/** Kéo step sang stage/vị trí khác (beforeId trống = cuối stage). */
export function moveLifecycleStep(
  graph: CmmnGraph, stepId: string, stageId: string, beforeId?: string,
): CmmnGraph {
  const next = clone(graph);
  const step = next.nodes.find((n) => n.id === stepId);
  const stage = next.nodes.find((n) => n.id === stageId && n.type === 'stage');
  if (!step || !stage || step.type === 'stage') return graph;
  step.props.parentId = stageId;
  if (step.props.discretionary) step.props.discretionaryParentId = stageId;
  const projection = projectLifecycle(next);
  const target = [...projection.primary, ...projection.alternate]
    .find((s) => s.node.id === stageId);
  const ids = (target?.steps.map((s) => s.node.id) || [])
    .filter((id) => id !== stepId);
  const at = beforeId ? ids.indexOf(beforeId) : -1;
  ids.splice(at >= 0 ? at : ids.length, 0, stepId);
  ids.forEach((id, index) => {
    const node = next.nodes.find((n) => n.id === id);
    if (node) {
      node.props.lifecycleOrder = index;
      node.x = stage.x + 40;
      node.y = stage.y + 70 + index * 95;
    }
  });
  return regenerateLifecycleSentries(renumber(next));
}

/** Kéo stage đổi thứ tự trên chevron (alternate giữ nhóm riêng). */
export function moveLifecycleStage(
  graph: CmmnGraph, stageId: string, beforeId?: string,
): CmmnGraph {
  const next = clone(graph);
  const projection = projectLifecycle(next);
  const group = [...projection.primary, ...projection.alternate]
    .filter((s) => s.alternate
      === (next.nodes.find((n) => n.id === stageId)
        ?.props.lifecycleKind === 'alternate'));
  const ids = group.map((s) => s.node.id).filter((id) => id !== stageId);
  const at = beforeId ? ids.indexOf(beforeId) : -1;
  ids.splice(at >= 0 ? at : ids.length, 0, stageId);
  const base = group[0]?.alternate ? projection.primary.length : 0;
  ids.forEach((id, index) => {
    const node = next.nodes.find((n) => n.id === id);
    if (node) node.props.lifecycleOrder = base + index;
  });
  return regenerateLifecycleSentries(next);
}


/** Thêm process (planFragment thật) vào stage. */
export function addLifecycleProcess(
  graph: CmmnGraph, stageId: string,
): { graph: CmmnGraph; id: string } {
  const next = clone(graph);
  const stage = next.nodes.find((n) => n.id === stageId && n.type === 'stage');
  if (!stage) return { graph, id: '' };
  const count = next.nodes.filter((n) => n.props.parentId === stageId
    && n.type === 'planFragment').length;
  const id = nextCmmnId('planFragment');
  next.nodes.push({
    id, type: 'planFragment', label: `Process ${count + 1}`,
    x: stage.x + 30, y: stage.y + 60 + count * 260, w: 380, h: 240,
    props: { parentId: stageId, lifecycleOrder: count },
  });
  return { graph: next, id };
}

/** Xóa process không xóa step: step về trực tiếp stage cha. */
export function deleteLifecycleProcess(graph: CmmnGraph, processId: string): CmmnGraph {
  const next = clone(graph);
  const fragment = next.nodes.find((n) => n.id === processId
    && n.type === 'planFragment');
  if (!fragment) return graph;
  for (const node of next.nodes) {
    if (node.props.parentId === processId) node.props.parentId = fragment.props.parentId;
  }
  next.nodes = next.nodes.filter((n) => n.id !== processId);
  next.edges = next.edges.filter((e) => e.source !== processId && e.target !== processId);
  return regenerateLifecycleSentries(next);
}

export function moveLifecycleProcess(
  graph: CmmnGraph, processId: string, beforeId?: string,
): CmmnGraph {
  const next = clone(graph);
  const fragment = next.nodes.find((n) => n.id === processId);
  if (!fragment?.props.parentId) return graph;
  const siblings = next.nodes.filter((n) => n.type === 'planFragment'
    && n.props.parentId === fragment.props.parentId).sort(byOrder);
  const ids = siblings.map((n) => n.id).filter((id) => id !== processId);
  const at = beforeId ? ids.indexOf(beforeId) : -1;
  ids.splice(at >= 0 ? at : ids.length, 0, processId);
  ids.forEach((id, index) => {
    const node = next.nodes.find((n) => n.id === id);
    if (node) node.props.lifecycleOrder = index;
  });
  return next;
}

/** Kéo step vào process (planFragment) hoặc về stage trực tiếp. */
export function moveLifecycleStepToProcess(
  graph: CmmnGraph, stepId: string, processId: string, beforeId?: string,
): CmmnGraph {
  const next = clone(graph);
  const step = next.nodes.find((n) => n.id === stepId);
  const fragment = next.nodes.find((n) => n.id === processId
    && n.type === 'planFragment');
  if (!step || !fragment) return graph;
  step.props.parentId = processId;
  if (step.props.discretionary) {
    step.props.discretionaryParentId = fragment.props.parentId;
  }
  const siblings = next.nodes.filter((n) => n.props.parentId === processId
    && !isContainer(n.type)).sort(byOrder);
  const ids = siblings.map((n) => n.id).filter((id) => id !== stepId);
  const at = beforeId ? ids.indexOf(beforeId) : -1;
  ids.splice(at >= 0 ? at : ids.length, 0, stepId);
  ids.forEach((id, index) => {
    const node = next.nodes.find((n) => n.id === id);
    if (node) node.props.lifecycleOrder = index;
  });
  return regenerateLifecycleSentries(next);
}

/** Sửa sentry tay/generated từ panel Lifecycle đầy đủ. */
export function patchLifecycleSentry(
  graph: CmmnGraph, edgeId: string, patch: Partial<CmmnEdge>,
): CmmnGraph {
  const next = clone(graph);
  const edge = next.edges.find((e) => e.id === edgeId);
  if (edge) Object.assign(edge, patch);
  return next;
}
/** Board Lifecycle: cột stage giãn hết chiều ngang board (1 stage không
 * bỏ trống nửa phải), tối thiểu 220px/cột để nhiều stage cuộn ngang;
 * cột nút thêm stage cố định 120px. Ellipsis nhãn giữ nguyên ở CSS. */
export const LIFECYCLE_STAGE_MIN_WIDTH = 220;
export const LIFECYCLE_ADD_STAGE_WIDTH = 120;
export const LIFECYCLE_BOARD_GAP = 12;
export function lifecycleStageColumns(stageCount: number): string {
  const count = Math.max(stageCount, 1);
  // Few stages: columns widen so the board is not mostly empty;
  // many stages keep the compact 280px column (ellipsis long names).
  // Columns share the full board width (1fr) so a single stage does
  // not leave half the board white; many stages overflow into the
  // board's horizontal scroll at the 220px minimum. Long names still
  // ellipsis via CSS min-width:0 on the chevron label.
  // One stage fills the board; step cards lay out in a 2-3 column
  // grid inside it (styles.css) so the wide column is used, not a
  // pale empty half (wave1b ui-3).
  if (count === 1) {
    return `minmax(320px, 1fr) ${LIFECYCLE_ADD_STAGE_WIDTH}px`;
  }
  return `repeat(${count}, minmax(${LIFECYCLE_STAGE_MIN_WIDTH}px, 1fr)) `
    + `${LIFECYCLE_ADD_STAGE_WIDTH}px`;
}
/** Chiều rộng tối thiểu của board-inner: đủ cho mọi cột ở mức tối thiểu
 * (+ gap + padding ngang 32px); board rộng hơn thì inner = 100% và cột giãn. */
export function lifecycleBoardMinWidth(stageCount: number): number {
  const count = Math.max(stageCount, 1);
  return count * LIFECYCLE_STAGE_MIN_WIDTH + LIFECYCLE_ADD_STAGE_WIDTH
    + count * LIFECYCLE_BOARD_GAP + 32;
}

export function deleteLifecycleSentry(graph: CmmnGraph, edgeId: string): CmmnGraph {
  const next = clone(graph);
  next.edges = next.edges.filter((e) => e.id !== edgeId);
  return next;
}
export function addLifecycleSentry(
  graph: CmmnGraph, source: string, target: string,
): CmmnGraph {
  const next = clone(graph);
  const sourceNode = next.nodes.find((n) => n.id === source);
  if (!sourceNode || source === target) return graph;
  // Chặn sentry trùng ngay khi thêm (cùng source/target/kind entry),
  // không để validator báo problem sau.
  if (next.edges.some((e) => e.kind === 'entry'
    && e.source === source && e.target === target)) return graph;
  next.edges.push({
    id: nextCmmnId('sentry'), kind: 'entry', source, target,
    standardEvent: defaultStandardEvent(sourceNode.type),
  });
  return next;
}
