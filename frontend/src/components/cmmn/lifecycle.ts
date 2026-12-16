// Lifecycle projection (kiểu Pega Stage/Process/Step) trên CMMN graph.
// Graph vẫn là source of truth: stage -> chevron, planFragment -> process
// group, plan item con -> step card. Phần tử không chiếu gọn được vẫn hiện
// card/badge Advanced và giữ nguyên trong graph; chỉ sửa sâu ở Diagram.
// Thứ tự step sinh sentry entry generated (đánh dấu generated=true) nối
// step trước -> step sau; sentry tay (không generated) không bị đụng.
import {
  CmmnEdge, CmmnGraph, CmmnNode, CmmnNodeProps, CmmnNodeType,
  defaultStandardEvent, isContainer, nextCmmnId,
} from './model';

export interface LifecycleStep {
  node: CmmnNode;
  process: string;
  advanced: boolean;
  condition?: string;
}
export interface LifecycleProcess {
  id: string;
  label: string;
  fragment?: CmmnNode;
  steps: LifecycleStep[];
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
  'processTask', 'caseTask', 'decisionTask', 'milestone',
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

function stepOf(graph: CmmnGraph, node: CmmnNode, process: string): LifecycleStep {
  const generated = graph.edges.find((e) => e.generated && e.target === node.id);
  return {
    node, process,
    advanced: isAdvancedNode(graph, node),
    condition: node.props.lifecycleCondition || generated?.condition,
  };
}

/** Chiếu graph -> stage/step; không sửa graph. */
export function projectLifecycle(graph: CmmnGraph): LifecycleProjection {
  const stages = graph.nodes.filter((n) => n.type === 'stage').sort(byOrder);
  const stageIds = new Set(stages.map((n) => n.id));
  const childrenOf = (parentId?: string) => graph.nodes
    .filter((n) => n.props.parentId === parentId).sort(byOrder);
  const collectProcesses = (stage: CmmnNode): LifecycleProcess[] => {
    const processes: LifecycleProcess[] = [];
    const direct: LifecycleStep[] = [];
    for (const child of childrenOf(stage.id)) {
      if (child.type === 'planFragment') {
        processes.push({
          id: child.id, label: child.label, fragment: child,
          steps: childrenOf(child.id)
            .filter((inner) => !isContainer(inner.type))
            .map((inner) => stepOf(graph, inner, child.label)),
        });
      } else if (child.type !== 'stage') {
        direct.push(stepOf(graph, child, child.props.lifecycleProcess || 'Steps'));
      }
    }
    if (direct.length > 0 || processes.length === 0) {
      processes.unshift({ id: `${stage.id}:steps`, label: 'Steps', steps: direct });
    }
    return processes.sort((a, b) => (
      (a.fragment?.props.lifecycleOrder ?? -1)
      - (b.fragment?.props.lifecycleOrder ?? -1)));
  };
  const primary: LifecycleStage[] = [];
  const alternate: LifecycleStage[] = [];
  for (const stage of stages) {
    const processes = collectProcesses(stage);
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
    .filter((n) => !isContainer(n.type) && !inStage.has(n.id)
      && !(n.props.parentId && stageIds.has(n.props.parentId)))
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
  next.edges = next.edges.filter((e) => !e.generated);
  const projection = projectLifecycle(next);
  for (const stage of [...projection.primary, ...projection.alternate]) {
    const chain = stage.steps.filter((s) => !s.node.props.discretionary);
    chain.forEach((step, index) => {
      const condition = step.node.props.lifecycleCondition || undefined;
      if (index === 0 && !condition) return;
      const source = index === 0 ? stage.node : chain[index - 1].node;
      const edge: CmmnEdge = {
        id: `lifecycle_${source.id}_${step.node.id}`,
        kind: 'entry', source: source.id, target: step.node.id,
        standardEvent: index === 0 ? 'start' : defaultStandardEvent(source.type),
        condition, label: 'Lifecycle', generated: true,
      };
      next.edges.push(edge);
    });
  }
  for (const stage of projection.alternate) {
    const entry = stage.node.props.lifecycleEntryCondition;
    const returnId = stage.node.props.lifecycleReturnStageId;
    const returnStage = next.nodes.find((n) => n.id === returnId);
    if (entry && returnStage) {
      next.edges.push({
        id: `lifecycle_alt_entry_${stage.node.id}`, kind: 'entry',
        source: returnStage.id, target: stage.node.id,
        standardEvent: 'start', condition: entry,
        label: 'Alternate entry', generated: true,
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
    id, type, label: type === 'humanTask' ? 'Step mới' : type === 'processTask' ? 'Process task' : 'Automation step',
    x: stage.x + 40, y: stage.y + 70 + siblings.length * 95,
    props: { parentId: stageId, lifecycleOrder: siblings.length },
  });
  return { graph: regenerateLifecycleSentries(renumber(next)), id };
}

export function deleteLifecycleNode(graph: CmmnGraph, id: string): CmmnGraph {
  const next = clone(graph);
  const target = next.nodes.find((n) => n.id === id);
  if (!target) return graph;
  if (target.type === 'stage') {
    // Xóa stage không xóa step: step thành orphan để không mất dữ liệu.
    for (const node of next.nodes) {
      if (node.props.parentId === id) delete node.props.parentId;
      if (node.props.discretionaryParentId === id) {
        delete node.props.discretionaryParentId;
        node.props.discretionary = false;
      }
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
  next.edges.push({
    id: nextCmmnId('sentry'), kind: 'entry', source, target,
    standardEvent: defaultStandardEvent(sourceNode.type),
  });
  return next;
}
