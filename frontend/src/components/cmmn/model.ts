// CMMN graph model của editor (content lưu versioned) + moddle extension
// schemas sr:/flowable:. Sentry không phải node: nó là edge kind entry|exit
// (source --onPart/standardEvent + ifPart/condition--> target criterion),
// vẽ dashed + diamond nhỏ ở đầu target. Graph JSON là schema của mình;
// XML (xml.ts) là bản deploy cho engine.

export type CmmnNodeType =
  | 'stage' | 'humanTask' | 'processTask' | 'caseTask' | 'decisionTask'
  | 'userEventListener' | 'milestone' | 'timerEvent' | 'planFragment';

export interface CmmnNodeProps {
  assignee?: string;
  /** Candidate users/groups (text, phân tách dấu phẩy) cho humanTask. */
  candidates?: string;
  formKey?: string;
  slaKey?: string;
  serviceKey?: string;
  eventKey?: string;
  dataObjectKey?: string;
  /** processTask: key của BPMN process đích (cmmn processRef). */
  processKey?: string;
  /** caseTask: key của CMMN case đích (cmmn caseRef). */
  caseKey?: string;
  /** decisionTask: key của DMN decision đích (cmmn decisionRef). */
  decisionKey?: string;
  /** Mapping biến vào, text "source=target; a=b" (flowable:in). */
  mappingIn?: string;
  /** Mapping biến ra, text "source=target; a=b" (flowable:out). */
  mappingOut?: string;
  /** PlanItemControl repetitionRule. */
  repeatable?: boolean;
  /** PlanItemControl requiredRule. */
  required?: boolean;
  /** PlanItemControl manualActivationRule. */
  manualActivation?: boolean;
  /** Discretionary item trong planning table của stage cha. */
  discretionary?: boolean;
  /** Điều kiện hoàn thành stage (lưu sr:reference; xem xml.ts). */
  completionCondition?: string;
  /** ISO-8601 duration cho timerEvent, vd PT4H. */
  timerDuration?: string;
  /** Container chứa node: stage hoặc planFragment. */
  parentId?: string;
  /** Stage autoComplete (cmmn attr chuẩn). */
  autoComplete?: boolean;
  documentation?: string;
}

export interface CmmnNode {
  id: string;
  type: CmmnNodeType;
  label: string;
  x: number;
  y: number;
  /** Kích thước container (stage/planFragment); node thường theo type. */
  w?: number;
  h?: number;
  props: CmmnNodeProps;
}

/** Sentry edge: entry = entryCriterion của target, exit = exitCriterion. */
export interface CmmnEdge {
  id: string;
  kind: 'entry' | 'exit';
  source: string;
  target: string;
  /** ifPart condition, vd ${approved}. */
  condition?: string;
  /** onPart standardEvent; mặc định theo type source (complete/occur). */
  standardEvent?: string;
  label?: string;
  /** Điểm gãy giữa của edge (không gồm 2 đầu neo vào node). */
  waypoints?: { x: number; y: number }[];
}

export interface CmmnGraph {
  nodes: CmmnNode[];
  edges: CmmnEdge[];
}

export const CMMN_NODE_TYPES: Record<CmmnNodeType, {
  label: string; w: number; h: number;
  group: 'Containers' | 'Tasks' | 'Events' | 'Milestones';
}> = {
  stage: { label: 'Stage', w: 460, h: 300, group: 'Containers' },
  planFragment: { label: 'Plan fragment', w: 380, h: 240, group: 'Containers' },
  humanTask: { label: 'Human task', w: 140, h: 80, group: 'Tasks' },
  processTask: { label: 'Process task', w: 140, h: 80, group: 'Tasks' },
  caseTask: { label: 'Case task', w: 140, h: 80, group: 'Tasks' },
  decisionTask: { label: 'Decision task', w: 140, h: 80, group: 'Tasks' },
  userEventListener: { label: 'User event', w: 130, h: 80, group: 'Events' },
  timerEvent: { label: 'Timer event', w: 130, h: 80, group: 'Events' },
  milestone: { label: 'Milestone', w: 140, h: 56, group: 'Milestones' },
};

export const CMMN_PALETTE_GROUPS: ('Containers' | 'Tasks' | 'Events' | 'Milestones')[] = [
  'Containers', 'Tasks', 'Events', 'Milestones',
];

/** standardEvent hợp lệ cho PlanItemOnPart (CMMN 1.1). */
export const CMMN_STANDARD_EVENTS = [
  'create', 'enable', 'disable', 'reenable', 'start', 'manualStart',
  'suspend', 'resume', 'complete', 'terminate', 'exit', 'fault',
  'parentSuspend', 'parentResume', 'occur', 'close',
] as const;

export function isContainer(type: CmmnNodeType): boolean {
  return type === 'stage' || type === 'planFragment';
}

/** standardEvent mặc định khi connect: listener/milestone occur, còn lại complete. */
export function defaultStandardEvent(type: CmmnNodeType): string {
  return type === 'userEventListener' || type === 'timerEvent'
    || type === 'milestone' ? 'occur' : 'complete';
}

export function nodeSize(node: CmmnNode): { w: number; h: number } {
  const def = CMMN_NODE_TYPES[node.type];
  return { w: node.w ?? def.w, h: node.h ?? def.h };
}

let uid = 0;
export function nextCmmnId(type: string): string {
  uid += 1;
  return `${type}_${Date.now().toString(36)}${uid}`;
}

/** Case vay mặc định khi model chưa có definition (404). */
export function defaultCmmnGraph(): CmmnGraph {
  return {
    nodes: [
      {
        id: 'reviewStage', type: 'stage', label: 'Review', x: 90, y: 80,
        w: 560, h: 320, props: { autoComplete: true },
      },
      {
        id: 'startReview', type: 'userEventListener', label: 'Start review',
        x: 140, y: 190, props: { parentId: 'reviewStage' },
      },
      {
        id: 'reviewLoan', type: 'humanTask', label: 'Review loan',
        x: 340, y: 190,
        props: {
          parentId: 'reviewStage', assignee: 'olivia',
          formKey: 'loanApplication', slaKey: 'loanApplicationSLA',
        },
      },
      {
        id: 'reviewed', type: 'milestone', label: 'Reviewed',
        x: 730, y: 202, props: {},
      },
    ],
    edges: [
      {
        id: 'sentry_startReview', kind: 'entry',
        source: 'startReview', target: 'reviewLoan', standardEvent: 'occur',
      },
      {
        id: 'sentry_reviewed', kind: 'entry',
        source: 'reviewLoan', target: 'reviewed', standardEvent: 'complete',
      },
    ],
  };
}

const PROP_FIELDS = [
  'assignee', 'candidates', 'formKey', 'slaKey', 'serviceKey', 'eventKey',
  'dataObjectKey', 'processKey', 'caseKey', 'decisionKey', 'mappingIn',
  'mappingOut', 'completionCondition', 'timerDuration', 'parentId',
  'documentation',
] as const;
const PROP_FLAGS = [
  'repeatable', 'required', 'manualActivation', 'discretionary', 'autoComplete',
] as const;

/** Chuẩn hoá content đọc từ backend; null nếu không phải graph. */
export function normalizeCmmnGraph(raw: unknown): CmmnGraph | null {
  if (!raw || typeof raw !== 'object') return null;
  const record = raw as Record<string, unknown>;
  if (!Array.isArray(record.nodes) || !Array.isArray(record.edges)) return null;
  const nodes: CmmnNode[] = [];
  for (const item of record.nodes as Record<string, unknown>[]) {
    const type = String(item.type ?? '') as CmmnNodeType;
    if (!(type in CMMN_NODE_TYPES) || !item.id) continue;
    // Seed backend có thể để props phẳng ở cấp node; chuẩn hoá về props.
    const flat: Record<string, unknown> = {};
    for (const field of PROP_FIELDS) {
      if (item[field]) flat[field] = item[field];
    }
    for (const field of PROP_FLAGS) {
      if (typeof item[field] === 'boolean') flat[field] = item[field];
    }
    nodes.push({
      id: String(item.id),
      type,
      label: String(item.label ?? CMMN_NODE_TYPES[type].label),
      x: Number(item.x ?? 100),
      y: Number(item.y ?? 100),
      w: item.w ? Number(item.w) : undefined,
      h: item.h ? Number(item.h) : undefined,
      props: {
        ...flat,
        ...(item.props && typeof item.props === 'object' ? item.props : {}),
      } as CmmnNodeProps,
    });
  }
  if (nodes.length === 0) return null;
  const ids = new Set(nodes.map((n) => n.id));
  // parentId trỏ node không tồn tại / không phải container thì bỏ.
  const byId = new Map(nodes.map((n) => [n.id, n]));
  for (const node of nodes) {
    const parent = node.props.parentId ? byId.get(node.props.parentId) : undefined;
    if (!parent || !isContainer(parent.type) || parent.id === node.id) {
      delete node.props.parentId;
    }
  }
  const edges: CmmnEdge[] = [];
  for (const item of record.edges as Record<string, unknown>[]) {
    if (!item.id || !ids.has(String(item.source))
      || !ids.has(String(item.target)) || item.source === item.target) {
      continue;
    }
    const waypoints = Array.isArray(item.waypoints)
      ? (item.waypoints as Record<string, unknown>[])
        .filter((point) => Number.isFinite(Number(point?.x))
          && Number.isFinite(Number(point?.y)))
        .map((point) => ({ x: Number(point.x), y: Number(point.y) }))
      : undefined;
    edges.push({
      id: String(item.id),
      kind: item.kind === 'exit' ? 'exit' : 'entry',
      source: String(item.source),
      target: String(item.target),
      condition: item.condition ? String(item.condition) : undefined,
      standardEvent: item.standardEvent ? String(item.standardEvent) : undefined,
      label: item.label ? String(item.label) : undefined,
      waypoints: waypoints?.length ? waypoints : undefined,
    });
  }
  // Backend seed tách sentries[] khỏi edges[]: gộp standardEvent/condition
  // vào edge tương ứng để graph chuẩn hoá khớp canvas (không dirty giả).
  if (Array.isArray(record.sentries)) {
    for (const item of record.sentries as Record<string, unknown>[]) {
      const edge = edges.find((e) => e.source === String(item.sourceId ?? item.source)
        && e.target === String(item.targetId ?? item.target)
        && e.kind === (item.kind === 'exit' ? 'exit' : 'entry'));
      if (!edge) continue;
      if (!edge.standardEvent && item.standardEvent) {
        edge.standardEvent = String(item.standardEvent);
      }
      if (!edge.condition && item.condition) edge.condition = String(item.condition);
    }
  }
  return { nodes, edges };
}

// Extension sr:reference mang key của module gốc (service/form/sla/event/
// data/process/case/decision + mapping/completion) vào CMMN XML để runtime
// tra cứu, không hard-code delegate. Cùng uri/prefix với bản BPMN, thêm
// attr riêng CMMN.
export const SR_CMMN_MODDLE = {
  name: 'SR', prefix: 'sr', uri: 'http://orchestrate.example/sr',
  xml: { tagAlias: 'lowerCase' }, associations: [],
  types: [{
    name: 'Reference', superClass: ['Element'],
    properties: [
      { name: 'key', isAttr: true, type: 'String' },
      { name: 'serviceKey', isAttr: true, type: 'String' },
      { name: 'formKey', isAttr: true, type: 'String' },
      { name: 'slaKey', isAttr: true, type: 'String' },
      { name: 'eventKey', isAttr: true, type: 'String' },
      { name: 'dataObjectKey', isAttr: true, type: 'String' },
      { name: 'processKey', isAttr: true, type: 'String' },
      { name: 'caseKey', isAttr: true, type: 'String' },
      { name: 'decisionKey', isAttr: true, type: 'String' },
      { name: 'mappingIn', isAttr: true, type: 'String' },
      { name: 'mappingOut', isAttr: true, type: 'String' },
      { name: 'completionCondition', isAttr: true, type: 'String' },
      { name: 'parentId', isAttr: true, type: 'String' },
    ],
  }],
};

// Attr flowable: mà engine CMMN đọc trực tiếp (human task assignment/form,
// in/out mapping của process/case/decision task).
export const FLOWABLE_CMMN_MODDLE = {
  name: 'Flowable', prefix: 'flowable', uri: 'http://flowable.org/cmmn',
  xml: { tagAlias: 'lowerCase' }, associations: [],
  types: [
    {
      name: 'HumanTask', extends: ['cmmn:HumanTask'],
      properties: [
        { name: 'assignee', isAttr: true, type: 'String' },
        { name: 'candidateUsers', isAttr: true, type: 'String' },
        { name: 'candidateGroups', isAttr: true, type: 'String' },
        { name: 'formKey', isAttr: true, type: 'String' },
      ],
    },
    {
      name: 'DecisionTask', extends: ['cmmn:DecisionTask'],
      properties: [
        { name: 'decisionTableReferenceKey', isAttr: true, type: 'String' },
      ],
    },
    {
      name: 'In', superClass: ['Element'],
      properties: [
        { name: 'source', isAttr: true, type: 'String' },
        { name: 'sourceExpression', isAttr: true, type: 'String' },
        { name: 'target', isAttr: true, type: 'String' },
      ],
    },
    {
      name: 'Out', superClass: ['Element'],
      properties: [
        { name: 'source', isAttr: true, type: 'String' },
        { name: 'sourceExpression', isAttr: true, type: 'String' },
        { name: 'target', isAttr: true, type: 'String' },
      ],
    },
  ],
};
