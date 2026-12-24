import { t as tr } from '../../i18n';
// CMMN graph model của editor (content lưu versioned) + moddle extension
// schemas sr:/flowable:. Sentry không phải node: nó là edge kind entry|exit
// (source --onPart/standardEvent + ifPart/condition--> target criterion),
// vẽ dashed + diamond nhỏ ở đầu target. Graph JSON là schema của mình;
// XML (xml.ts) là bản deploy cho engine.

export type CmmnNodeType =
  | 'stage' | 'humanTask' | 'processTask' | 'caseTask' | 'decisionTask'
  | 'userEventListener' | 'milestone' | 'timerEvent' | 'planFragment'
  // Task không phân loại (cmmn:Task) + biến thể Flowable qua flowable:type
  // (service=java, script, http); listener Flowable là cmmn:eventListener
  // + attr/extension flowable:; caseFileItem là OMG case file (engine OSS
  // không chạy — modeling/XML round-trip, deploy bị chặn rõ).
  | 'task' | 'serviceTask' | 'scriptTask' | 'httpTask' | 'auditTask'
  | 'signalEventListener' | 'variableEventListener' | 'genericEventListener'
  | 'caseFileItem';

export interface CmmnNodeProps {
  assignee?: string;
  /** AssignmentTarget JSON string (picker); compile -> assignee/candidates.
   *  Diagram/Lifecycle/XML cùng đọc/ghi field này. */
  assignmentTarget?: string;
  /** Authority: chặn complete khi approver vượt hạn mức. */
  authorityEnforce?: boolean;
  authorityAmountVariable?: string;
  /** Segregation of duties: initiator không tự duyệt. */
  segregationOfDuties?: boolean;
  /** Candidate users/groups (text, phân tách dấu phẩy) cho humanTask. */
  candidates?: string;
  formKey?: string;
  slaKey?: string;
  serviceKey?: string;
  /** serviceTask: operation của Service Registry service. */
  operationKey?: string;
  /** Lát B2 field-first: hành động khai báo core generic trên
   *  serviceTask hiện có (sr:recordAction), không builder riêng. */
  recordActionKey?: string;
  recordTargetVariable?: string;
  recordResultVariable?: string;
  recordInputVariables?: string;
  recordIdempotency?: string;
  eventKey?: string;
  dataObjectKey?: string;
  /** processTask: key của BPMN process đích (cmmn processRef). */
  processKey?: string;
  /** caseTask: key của CMMN case đích (cmmn caseRef). */
  caseKey?: string;
  /** decisionTask: key của DMN decision đích (cmmn decisionRef). */
  decisionKey?: string;
  /** Decision service model (loại trừ decisionKey). */
  decisionServiceKey?: string;
  /** Notification model cho service/task. */
  notificationKey?: string;
  customEventKey?: string;
  /** Audit task: ghi business audit entry theo scope instance. */
  auditType?: string;
  auditSubType?: string;
  /** Nội dung audit, hỗ trợ ${biến}; trống = tên node. */
  auditContent?: string;
  auditCategory?: string;
  /** Payload "amount=${amount}; status" (biến trần = cùng tên). */
  auditPayload?: string;
  /** Biến chứa người tạo entry; trống = initiator, không có = system. */
  auditCreator?: string;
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
  /**
   * PlanItemControl completionNeutralRule: điều kiện ${...} mà khi đúng
   * item không chặn stage/case hoàn thành (completion-neutral).
   */
  completionNeutralRule?: string;
  /**
   * Applicability rule của discretionary item trong planning table:
   * điều kiện ${...} quyết định item có hiện/áp dụng được không
   * (cmmn:applicabilityRule + applicabilityRuleRefs trên table item).
   * Chỉ có nghĩa khi discretionary=true.
   */
  applicabilityRule?: string;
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
  /** Security policy key áp cho stage/task (sr:reference). */
  securityPolicyKey?: string;
  /** Sequence key (đánh số thứ tự case/task, sr:reference). */
  sequenceKey?: string;
  /** Business status khi item đạt trạng thái này (sr:reference). */
  businessStatus?: string;
  /** Page key hiển thị case view cho stage/task (sr:reference). */
  caseViewPageKey?: string;
  category?: string;
  /**
   * Chủ planning table chứa discretionary item: stage hoặc humanTask
   * (planningTable lồng trong humanTask). Khác parentId (container
   * hình học trên canvas).
   */
  discretionaryParentId?: string;
  /**
   * Nhóm planning table lồng chứa discretionary item: id của
   * cmmn:PlanningTable con (tableItems của table cha). Trống = item
   * nằm trực tiếp trong planningTable của owner (stage/humanTask).
   */
  planningTableId?: string;
  /**
   * Parent chain của nhóm: planningTableId của nhóm cha, hoặc id
   * owner (stage/humanTask) nếu nhóm ở cấp đầu trong owner. Trống =
   * nhóm cấp đầu của discretionaryParentId/stage bao.
   */
  planningTableParentId?: string;
  /** Task blocking (cmmn isBlocking, mặc định true); false = non-blocking. */
  blocking?: boolean;
  /** serviceTask: flowable:delegateExpression, vd ${myDelegate}. */
  delegateExpression?: string;
  /** serviceTask: flowable:class (FQCN PlanItemJavaDelegate). */
  className?: string;
  /** serviceTask: flowable:expression. */
  expression?: string;
  /** scriptTask: ngôn ngữ script (groovy/javascript/...). */
  scriptFormat?: string;
  /** scriptTask: nội dung script. */
  script?: string;
  /** httpTask: GET/POST/PUT/DELETE/PATCH. */
  httpMethod?: string;
  /** httpTask: URL (có thể chứa ${biến}). */
  httpUrl?: string;
  /** httpTask: headers, mỗi dòng "Name: value". */
  httpHeaders?: string;
  /** httpTask: request body (có thể chứa ${biến}). */
  httpBody?: string;
  /** signalEventListener: tên signal (flowable:signalRef). */
  signalRef?: string;
  /** variableEventListener: tên biến theo dõi (flowable:variableName). */
  variableName?: string;
  /** variableEventListener: create|update|createAndUpdate (trống = mọi). */
  variableChangeType?: string;
  /** genericEventListener: channel key inbound (flowable:channelKey). */
  channelKey?: string;
  /** genericEventListener correlation: "name=${expr}; a=${b}". */
  correlation?: string;
  /** caseFileItem: definitionType (vd CMISDocument/xsd type). */
  definitionType?: string;
  /** caseFileItem: ExactlyOne|ZeroOrOne|ZeroOrMore|OneOrMore|Unspecified. */
  multiplicity?: string;
  /** timerEvent: chu kỳ lặp ISO-8601 (vd R3/PT1H), sr:reference giữ. */
  timerCycle?: string;
  /** Lifecycle projection: primary stage trên chevron / alternate stage. */
  lifecycleKind?: 'primary' | 'alternate';
  /** Thứ tự stage/step trong Lifecycle (không đổi semantics CMMN). */
  lifecycleOrder?: number;
  /** Nhóm process hiển thị trong Lifecycle; planFragment vẫn là container thật. */
  lifecycleProcess?: string;
  /** Điều kiện vào step; đồng bộ vào sentry generated của Lifecycle. */
  lifecycleCondition?: string;
  /** Alternate stage: điều kiện rẽ nhánh vào alternate. */
  lifecycleEntryCondition?: string;
  /** Alternate stage: primary stage quay lại sau khi alternate xong. */
  lifecycleReturnStageId?: string;
  /** Alternate stage: điều kiện kết thúc/quay lại. */
  lifecycleReturnCondition?: string;
  /** Preset Lifecycle chỉ để hiển thị; node/sentry chuẩn là nguồn sự thật. */
  lifecyclePreset?: LifecyclePreset;
  approvalApproveStageId?: string;
  approvalRejectStageId?: string;
  /** Stage transition: auto khi step xong, user chờ user event, resolve kết thúc case. */
  lifecycleTransition?: 'auto' | 'user' | 'resolve';
  emailTo?: string;
  emailSubject?: string;
  emailBody?: string;
  /** Approval routing: cách xác định assignee (sr:reference). */
  assigneeType?: 'user' | 'group' | 'expression' | 'decision' | 'initiator';
  /** Biểu thức gốc khi assigneeType=expression; assignee = ${...} của nó. */
  assigneeExpression?: string;
  /** DMN decision key khi assigneeType=decision; assignee=${routingAssignee}. */
  routingDecisionKey?: string;
  /** Automation preset chạy qua delegate ${lifecycleAutomationTask}. */
  automationKind?: 'email' | 'generateDocument' | 'searchDuplicate' | 'updateVariables';
  /** automationKind=generateDocument: document template key (legacy). */
  documentTemplate?: string;
  /** DOC-09 generateDocument: template model key. */
  documentTemplateKey?: string;
  documentOutputFormat?: 'word' | 'pdf' | 'text';
  documentOutputVariable?: string;
  documentName?: string;
  /** automationKind=searchDuplicate: field khóa, cách nhau dấu phẩy. */
  duplicateKeyFields?: string;
  /** automationKind=updateVariables: "name=value; a=b" (value có thể ${...}). */
  updateVariables?: string;
  /** Approval: cho duyệt qua link email/mobile (sr:reference). */
  approvalLinkEnabled?: boolean;
  /** Case task: chờ case con hoàn thành (= blocking). */
  waitForChild?: boolean;
}

export type LifecyclePreset =
  | 'humanForm' | 'approval' | 'service' | 'decision' | 'email'
  | 'generateDocument' | 'searchDuplicate' | 'updateVariables'
  | 'process' | 'case' | 'wait'
  | 'milestone' | 'userEvent' | 'discretionary';

/** Thuộc tính cấp case (panel Case khi không chọn element). */
export interface CmmnCaseProps {
  securityPolicyKey?: string;
  /** Security policy rules JSON: [{action, target}] (picker). */
  securityPolicyRules?: string;
  sequenceKey?: string;
  /** Biến nhận giá trị sequence đã format khi start case. */
  sequenceVariable?: string;
  businessStatus?: string;
  caseViewPageKey?: string;
  /** Biến lưu người khởi tạo case, vd initiator. */
  initiator?: string;
  /** Group được start case, phân tách dấu phẩy. */
  candidateStarterGroups?: string;
  /**
   * Case roles, format "roleName:group1,group2; role2:group3" — role
   * không group thì chỉ "roleName". XML chuẩn chỉ có
   * cmmn:caseRoles/cmmn:role/@name; mapping group giữ ở sr:reference
   * attr caseRoles (text gốc) để roundtrip không mất.
   */
  caseRoles?: string;
  category?: string;
  documentation?: string;
  /** Documents only on root instance [docs]: tài liệu child gắn root. */
  documentsOnlyOnRootInstance?: boolean;
  /** Folder path for uploaded content items [docs], vd "Hồ sơ/Gốc". */
  documentFolderPath?: string;
}

export interface CmmnVariable {
  name: string;
  type?: string;
  required?: boolean;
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
  /** Sentry do Lifecycle sinh từ thứ tự step; sửa/xóa khi reorder. */
  generated?: boolean;
}

export interface CmmnGraph {
  nodes: CmmnNode[];
  edges: CmmnEdge[];
  caseProps?: CmmnCaseProps;
  /** Data contract cấp case: biến name:type (* = bắt buộc). */
  variables?: CmmnVariable[];
}

export const CMMN_CASE_PROP_FIELDS = [
  'securityPolicyKey', 'securityPolicyRules', 'sequenceKey', 'sequenceVariable',
  'businessStatus', 'caseViewPageKey',
  'initiator', 'candidateStarterGroups', 'caseRoles', 'category',
  'documentation', 'documentsOnlyOnRootInstance', 'documentFolderPath',
] as const;

export interface CmmnCaseRole {
  name: string;
  groups: string[];
}

/** "role:group1,group2; role2" -> [{name, groups}]; mục rỗng/trùng bỏ. */
export function parseCaseRoles(text?: string): CmmnCaseRole[] {
  const roles: CmmnCaseRole[] = [];
  const seen = new Set<string>();
  for (const part of (text || '').split(';')) {
    const [rawName, ...rest] = part.split(':');
    const name = rawName.trim();
    if (!name || seen.has(name)) continue;
    seen.add(name);
    roles.push({
      name,
      groups: rest.join(':').split(',').map((g) => g.trim()).filter(Boolean),
    });
  }
  return roles;
}

/** Ngược parseCaseRoles; rỗng -> undefined. */
export function formatCaseRoles(roles: CmmnCaseRole[]): string | undefined {
  const text = roles
    .map((role) => (role.groups.length
      ? `${role.name}:${role.groups.join(',')}` : role.name))
    .join('; ');
  return text || undefined;
}

/** "name:type*" mỗi dòng <-> variables (data contract cấp case). */
export function parseDataContract(text: string): CmmnVariable[] {
  return text.split('\n').map((line) => line.trim()).filter(Boolean)
    .map((line) => {
      const required = line.endsWith('*');
      const [name, type] = line.replace(/\*$/, '').split(':');
      return {
        name: name.trim(), type: type?.trim() || undefined,
        required: required || undefined,
      };
    }).filter((v) => v.name);
}

export function formatDataContract(variables?: CmmnVariable[]): string {
  return (variables || []).map((v) => `${v.name}${v.type ? `:${v.type}` : ''}`
    + `${v.required ? '*' : ''}`).join('\n');
}

export const CMMN_NODE_TYPES: Record<CmmnNodeType, {
  label: string; w: number; h: number;
  group: 'Containers' | 'Tasks' | 'Events' | 'Milestones' | 'Data';
}> = {
  stage: { get label() { return tr('cmmn.stage'); }, w: 460, h: 300, group: 'Containers' },
  planFragment: { get label() { return tr('cmmn.planFragment'); }, w: 380, h: 240, group: 'Containers' },
  humanTask: { get label() { return tr('cmmn.humanTask'); }, w: 140, h: 80, group: 'Tasks' },
  task: { get label() { return tr('common.task'); }, w: 140, h: 80, group: 'Tasks' },
  serviceTask: { get label() { return tr('common.serviceTask'); }, w: 140, h: 80, group: 'Tasks' },
  scriptTask: { get label() { return tr('common.scriptTask'); }, w: 140, h: 80, group: 'Tasks' },
  httpTask: { get label() { return tr('cmmn.hTTPTask'); }, w: 140, h: 80, group: 'Tasks' },
  processTask: { get label() { return tr('cmmn.processTask'); }, w: 140, h: 80, group: 'Tasks' },
  caseTask: { get label() { return tr('cmmn.caseTask'); }, w: 140, h: 80, group: 'Tasks' },
  decisionTask: { get label() { return tr('cmmn.decisionTask'); }, w: 140, h: 80, group: 'Tasks' },
  auditTask: { get label() { return tr('common.auditTask'); }, w: 140, h: 80, group: 'Tasks' },
  userEventListener: { get label() { return tr('cmmn.userEvent'); }, w: 130, h: 80, group: 'Events' },
  timerEvent: { get label() { return tr('cmmn.timerEvent'); }, w: 130, h: 80, group: 'Events' },
  signalEventListener: { get label() { return tr('cmmn.signalEvent'); }, w: 130, h: 80, group: 'Events' },
  variableEventListener: { get label() { return tr('cmmn.variableEvent'); }, w: 130, h: 80, group: 'Events' },
  genericEventListener: { get label() { return tr('cmmn.eventListener'); }, w: 130, h: 80, group: 'Events' },
  milestone: { get label() { return tr('cmmn.milestone'); }, w: 140, h: 56, group: 'Milestones' },
  caseFileItem: { get label() { return tr('cmmn.caseFileItem'); }, w: 140, h: 64, group: 'Data' },
};

export const CMMN_PALETTE_GROUPS: (
  'Containers' | 'Tasks' | 'Events' | 'Milestones' | 'Data'
)[] = ['Containers', 'Tasks', 'Events', 'Milestones', 'Data'];

/** Listener (occur) — gồm cả biến thể Flowable. */
export function isListener(type: CmmnNodeType): boolean {
  return type === 'userEventListener' || type === 'timerEvent'
    || type === 'signalEventListener' || type === 'variableEventListener'
    || type === 'genericEventListener';
}

/** standardEvent hợp lệ cho PlanItemOnPart (CMMN 1.1). */
export const CMMN_STANDARD_EVENTS = [
  'create', 'enable', 'disable', 'reenable', 'start', 'manualStart',
  'suspend', 'resume', 'complete', 'terminate', 'exit', 'fault',
  'parentSuspend', 'parentResume', 'occur', 'close',
  // CaseFileItemTransition (onPart của caseFileItem).
  'update', 'delete', 'addChild', 'removeChild', 'addReference',
  'removeReference', 'replace',
] as const;

export function isContainer(type: CmmnNodeType): boolean {
  return type === 'stage' || type === 'planFragment';
}

/** standardEvent chọn được theo loại nguồn: listener/milestone chỉ
 * phát 'occur' (chọn 'complete' là sentry chết lặng), caseFileItem
 * dùng transition riêng, còn lại là vòng đời plan item. */
export function standardEventsFor(type: CmmnNodeType): string[] {
  if (isListener(type) || type === 'milestone') return ['occur'];
  if (type === 'caseFileItem') {
    return ['create', 'update', 'delete', 'addChild', 'removeChild',
      'addReference', 'removeReference', 'replace'];
  }
  return CMMN_STANDARD_EVENTS.filter((event) => ![
    'occur', 'update', 'delete', 'addChild', 'removeChild',
    'addReference', 'removeReference', 'replace',
  ].includes(event));
}

/** standardEvent mặc định khi connect: listener/milestone occur, còn lại complete. */
export function defaultStandardEvent(type: CmmnNodeType): string {
  if (isListener(type) || type === 'milestone') return 'occur';
  // CaseFileItemOnPart transition mặc định khi item được tạo.
  if (type === 'caseFileItem') return 'create';
  return 'complete';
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

/** Case mới: plan model trống, người dùng tự thêm stage đầu tiên. */
export function emptyCmmnGraph(): CmmnGraph {
  return { nodes: [], edges: [] };
}

/** Mẫu case vay (chỉ dùng cho test/sample, không seed khi tạo mới). */
export function defaultCmmnGraph(): CmmnGraph {
  return {
    nodes: [
      {
        id: 'reviewStage', type: 'stage', label: tr('cmmn.review'), x: 90, y: 80,
        w: 560, h: 320, props: { autoComplete: false },
      },
      {
        id: 'startReview', type: 'userEventListener', label: tr('cmmn.startReview'),
        x: 140, y: 190, props: { parentId: 'reviewStage', required: true },
      },
      {
        id: 'reviewLoan', type: 'humanTask', label: tr('cmmn.reviewLoan'),
        x: 340, y: 190,
        props: {
          parentId: 'reviewStage', assignee: 'olivia',
          formKey: 'loanApplication', slaKey: 'loanApplicationSLA',
        },
      },
      {
        id: 'reviewed', type: 'milestone', label: tr('cmmn.reviewed'),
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
  'assignee', 'candidates', 'formKey', 'slaKey', 'serviceKey', 'operationKey', 'eventKey',
  'dataObjectKey', 'processKey', 'caseKey', 'decisionKey',
  'decisionServiceKey', 'notificationKey', 'customEventKey',
  'auditType', 'auditSubType', 'auditContent', 'auditCategory',
  'auditPayload', 'auditCreator', 'mappingIn',
  'mappingOut', 'completionCondition', 'completionNeutralRule',
  'applicabilityRule', 'timerDuration', 'parentId',
  'documentation', 'securityPolicyKey', 'sequenceKey', 'businessStatus',
  'caseViewPageKey', 'category', 'discretionaryParentId',
  'planningTableId', 'planningTableParentId',
  'delegateExpression', 'className', 'expression', 'scriptFormat', 'script',
  'httpMethod', 'httpUrl', 'httpHeaders', 'httpBody', 'signalRef',
  'variableName', 'variableChangeType', 'channelKey', 'correlation',
  'definitionType', 'multiplicity', 'timerCycle', 'lifecycleKind',
  'lifecycleProcess', 'lifecycleCondition', 'lifecycleEntryCondition',
  'lifecycleReturnStageId', 'lifecycleReturnCondition', 'lifecyclePreset',
  'approvalApproveStageId', 'approvalRejectStageId', 'lifecycleTransition',
  'emailTo', 'emailSubject', 'emailBody', 'assigneeType',
  'assigneeExpression', 'routingDecisionKey', 'automationKind',
  'documentTemplate', 'documentTemplateKey', 'documentOutputFormat',
  'documentOutputVariable', 'documentName',
  'duplicateKeyFields', 'updateVariables',
  'assignmentTarget', 'authorityAmountVariable',
] as const;
const PROP_FLAGS = [
  'repeatable', 'required', 'manualActivation', 'discretionary', 'autoComplete',
  'blocking', 'approvalLinkEnabled', 'waitForChild',
  'authorityEnforce', 'segregationOfDuties',
] as const;

/** Chuẩn hoá content đọc từ backend; null nếu không phải graph. */
export function normalizeCmmnGraph(raw: unknown): CmmnGraph | null {
  if (!raw || typeof raw !== 'object') return null;
  const record = raw as Record<string, unknown>;
  if (!Array.isArray(record.nodes) || !Array.isArray(record.edges)) return null;
  const nodes: CmmnNode[] = [];
  const isRecord = (v: unknown): v is Record<string, unknown> =>
    Boolean(v) && typeof v === 'object' && !Array.isArray(v);
  // Finite coordinate or the default: 'abc'/{} must not become NaN,
  // which poisons layout, XML export and every later save.
  const coord = (v: unknown, fallback: number): number => {
    const n = typeof v === 'number' || typeof v === 'string'
      ? Number(v) : NaN;
    return Number.isFinite(n) ? n : fallback;
  };
  for (const rawItem of record.nodes as unknown[]) {
    // Partially corrupt content (null/scalar entries from a bad save
    // or import) degrades to the valid nodes, never a crash.
    if (!isRecord(rawItem)) continue;
    const item = rawItem;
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
    if (Number.isFinite(Number(item.lifecycleOrder))) {
      flat.lifecycleOrder = Number(item.lifecycleOrder);
    }
    const props = {
      ...flat,
      // An array props ([1,2]) is junk, not {0:1,1:2} graph data.
      ...(isRecord(item.props) ? item.props : {}),
    } as CmmnNodeProps;
    // Email preset bản cũ là scriptTask xếp hàng; nay là serviceTask
    // automationKind=email qua delegate lifecycleAutomationTask.
    let nodeType = type;
    if (nodeType === 'scriptTask' && props.lifecyclePreset === 'email') {
      nodeType = 'serviceTask';
      props.automationKind = 'email';
      props.delegateExpression = props.delegateExpression
        || '${lifecycleAutomationTask}';
      delete props.script;
      delete props.scriptFormat;
    }
    nodes.push({
      id: String(item.id),
      type: nodeType,
      label: typeof item.label === 'string' && item.label
        ? item.label : CMMN_NODE_TYPES[type].label,
      x: coord(item.x, 100),
      y: coord(item.y, 100),
      w: coord(item.w, 0) > 0 ? coord(item.w, 0) : undefined,
      h: coord(item.h, 0) > 0 ? coord(item.h, 0) : undefined,
      props,
    });
  }
  // An explicitly saved empty graph is a real (empty) model, not a
  // missing one: keep it empty so the editor shows the empty state
  // instead of resurrecting a template from stale XML.
  if (nodes.length === 0) {
    return (record.nodes as unknown[]).length === 0
      ? { nodes: [], edges: [] } : null;
  }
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
  for (const rawEdge of record.edges as unknown[]) {
    if (!isRecord(rawEdge)) continue;
    const item = rawEdge;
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
      generated: item.generated ? true : undefined,
    });
  }
  // Backend seed tách sentries[] khỏi edges[]: gộp standardEvent/condition
  // vào edge tương ứng để graph chuẩn hoá khớp canvas (không dirty giả).
  if (Array.isArray(record.sentries)) {
    for (const rawSentry of record.sentries as unknown[]) {
      if (!isRecord(rawSentry)) continue;
      const item = rawSentry;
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
  const caseProps: CmmnCaseProps = {};
  const rawCase = (isRecord(record.caseProps)
    ? record.caseProps : {}) as Record<string, unknown>;
  for (const field of CMMN_CASE_PROP_FIELDS) {
    if (rawCase[field]) {
      (caseProps as Record<string, unknown>)[field] = String(rawCase[field]);
    }
  }
  const variables = Array.isArray(record.variables)
    ? (record.variables as Record<string, unknown>[])
      .filter((v) => v?.name)
      .map((v) => ({
        name: String(v.name),
        type: v.type ? String(v.type) : undefined,
        required: v.required ? true : undefined,
      }))
    : undefined;
  return {
    nodes, edges,
    caseProps: Object.keys(caseProps).length ? caseProps : undefined,
    variables: variables?.length ? variables : undefined,
  };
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
      { name: 'decisionServiceKey', isAttr: true, type: 'String' },
      { name: 'notificationKey', isAttr: true, type: 'String' },
      { name: 'customEventKey', isAttr: true, type: 'String' },
      { name: 'auditTask', isAttr: true, type: 'String' },
      { name: 'auditType', isAttr: true, type: 'String' },
      { name: 'auditSubType', isAttr: true, type: 'String' },
      { name: 'auditContent', isAttr: true, type: 'String' },
      { name: 'auditCategory', isAttr: true, type: 'String' },
      { name: 'auditPayload', isAttr: true, type: 'String' },
      { name: 'auditCreator', isAttr: true, type: 'String' },
      { name: 'mappingIn', isAttr: true, type: 'String' },
      { name: 'mappingOut', isAttr: true, type: 'String' },
      { name: 'completionCondition', isAttr: true, type: 'String' },
      { name: 'parentId', isAttr: true, type: 'String' },
      { name: 'securityPolicyKey', isAttr: true, type: 'String' },
      { name: 'sequenceKey', isAttr: true, type: 'String' },
      { name: 'sequenceVariable', isAttr: true, type: 'String' },
      { name: 'businessStatus', isAttr: true, type: 'String' },
      { name: 'caseViewPageKey', isAttr: true, type: 'String' },
      { name: 'category', isAttr: true, type: 'String' },
      { name: 'discretionaryParentId', isAttr: true, type: 'String' },
      { name: 'planningTableId', isAttr: true, type: 'String' },
      { name: 'planningTableParentId', isAttr: true, type: 'String' },
      { name: 'initiator', isAttr: true, type: 'String' },
      { name: 'candidateStarterGroups', isAttr: true, type: 'String' },
      { name: 'caseRoles', isAttr: true, type: 'String' },
      { name: 'dataContract', isAttr: true, type: 'String' },
      { name: 'delegateExpression', isAttr: true, type: 'String' },
      { name: 'className', isAttr: true, type: 'String' },
      { name: 'expression', isAttr: true, type: 'String' },
      { name: 'scriptFormat', isAttr: true, type: 'String' },
      { name: 'script', isAttr: true, type: 'String' },
      { name: 'httpMethod', isAttr: true, type: 'String' },
      { name: 'httpUrl', isAttr: true, type: 'String' },
      { name: 'httpHeaders', isAttr: true, type: 'String' },
      { name: 'httpBody', isAttr: true, type: 'String' },
      { name: 'signalRef', isAttr: true, type: 'String' },
      { name: 'variableName', isAttr: true, type: 'String' },
      { name: 'variableChangeType', isAttr: true, type: 'String' },
      { name: 'channelKey', isAttr: true, type: 'String' },
      { name: 'correlation', isAttr: true, type: 'String' },
      { name: 'definitionType', isAttr: true, type: 'String' },
      { name: 'multiplicity', isAttr: true, type: 'String' },
      { name: 'timerCycle', isAttr: true, type: 'String' },
      { name: 'sentrySourceId', isAttr: true, type: 'String' },
      { name: 'sentryStandardEvent', isAttr: true, type: 'String' },
      { name: 'sentryTargetId', isAttr: true, type: 'String' },
      { name: 'operationKey', isAttr: true, type: 'String' },
      { name: 'lifecycleKind', isAttr: true, type: 'String' },
      { name: 'lifecycleOrder', isAttr: true, type: 'String' },
      { name: 'lifecycleProcess', isAttr: true, type: 'String' },
      { name: 'lifecycleCondition', isAttr: true, type: 'String' },
      { name: 'lifecycleEntryCondition', isAttr: true, type: 'String' },
      { name: 'lifecycleReturnStageId', isAttr: true, type: 'String' },
      { name: 'lifecycleReturnCondition', isAttr: true, type: 'String' },
      { name: 'lifecyclePreset', isAttr: true, type: 'String' },
      { name: 'approvalApproveStageId', isAttr: true, type: 'String' },
      { name: 'approvalRejectStageId', isAttr: true, type: 'String' },
      { name: 'lifecycleTransition', isAttr: true, type: 'String' },
      { name: 'emailTo', isAttr: true, type: 'String' },
      { name: 'emailSubject', isAttr: true, type: 'String' },
      { name: 'emailBody', isAttr: true, type: 'String' },
      { name: 'assigneeType', isAttr: true, type: 'String' },
      { name: 'assigneeExpression', isAttr: true, type: 'String' },
      { name: 'routingDecisionKey', isAttr: true, type: 'String' },
      { name: 'automationKind', isAttr: true, type: 'String' },
      { name: 'documentTemplate', isAttr: true, type: 'String' },
      { name: 'documentTemplateKey', isAttr: true, type: 'String' },
      { name: 'documentOutputFormat', isAttr: true, type: 'String' },
      { name: 'documentOutputVariable', isAttr: true, type: 'String' },
      { name: 'documentName', isAttr: true, type: 'String' },
      { name: 'duplicateKeyFields', isAttr: true, type: 'String' },
      { name: 'updateVariables', isAttr: true, type: 'String' },
      { name: 'approvalLinkEnabled', isAttr: true, type: 'String' },
      { name: 'assignmentTarget', isAttr: true, type: 'String' },
      { name: 'authorityEnforce', isAttr: true, type: 'String' },
      { name: 'authorityAmountVariable', isAttr: true, type: 'String' },
      { name: 'segregationOfDuties', isAttr: true, type: 'String' },
      { name: 'securityPolicyRules', isAttr: true, type: 'String' },
      { name: 'waitForChild', isAttr: true, type: 'String' },
      { name: 'sentryGenerated', isAttr: true, type: 'String' },
    ],
  }, {
    // Extension delegate serviceRegistryTask đọc thật khi chạy.
    // Tên type moddle là literal XML, không i18n (sr:Service).
    name: 'Service', superClass: ['Element'],
    properties: [
      { name: 'key', isAttr: true, type: 'String' },
      { name: 'operation', isAttr: true, type: 'String' },
      { name: 'version', isAttr: true, type: 'String' },
    ],
  }, {
    name: 'RecordAction', superClass: ['Element'],
    properties: [
      { name: 'actionKey', isAttr: true, type: 'String' },
      { name: 'targetVariable', isAttr: true, type: 'String' },
      { name: 'resultVariable', isAttr: true, type: 'String' },
      { name: 'inputVariables', isAttr: true, type: 'String' },
      { name: 'idempotency', isAttr: true, type: 'String' },
    ],
  }, {
    name: 'InputMapping', superClass: ['Element'],
    properties: [{ name: 'body', isBody: true, type: 'String' }],
  }, {
    name: 'OutputMapping', superClass: ['Element'],
    properties: [{ name: 'body', isBody: true, type: 'String' }],
  }],
};

// form:reference / sla:reference là extension form + SLA runtime đọc.
export const FORM_CMMN_MODDLE = {
  name: 'Form', prefix: 'form', uri: 'http://example.com/form',
  xml: { tagAlias: 'lowerCase' }, associations: [],
  types: [{
    name: 'Reference', superClass: ['Element'],
    properties: [
      { name: 'key', isAttr: true, type: 'String' },
      { name: 'version', isAttr: true, type: 'String' },
    ],
  }],
};

export const SLA_CMMN_MODDLE = {
  name: 'Sla', prefix: 'sla', uri: 'http://example.com/sla',
  xml: { tagAlias: 'lowerCase' }, associations: [],
  types: [{
    name: 'Reference', superClass: ['Element'],
    properties: [
      { name: 'key', isAttr: true, type: 'String' },
      { name: 'version', isAttr: true, type: 'String' },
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
      // Case deploy tenant tường minh, process deploy tenant trống
      // (default): fallback để process task resolve được process.
      name: 'ProcessTask', extends: ['cmmn:ProcessTask'],
      properties: [
        { name: 'fallbackToDefaultTenant', isAttr: true, type: 'Boolean' },
      ],
    },
    {
      // cmmn:Task + flowable:type phân biệt service/script/http task.
      name: 'Task', extends: ['cmmn:Task'],
      properties: [
        { name: 'type', isAttr: true, type: 'String' },
        { name: 'class', isAttr: true, type: 'String' },
        { name: 'delegateExpression', isAttr: true, type: 'String' },
        { name: 'expression', isAttr: true, type: 'String' },
        { name: 'scriptFormat', isAttr: true, type: 'String' },
      ],
    },
    {
      // cmmn:eventListener + attr phân biệt signal/variable listener.
      name: 'EventListener', extends: ['cmmn:EventListener'],
      properties: [
        { name: 'signalRef', isAttr: true, type: 'String' },
        { name: 'variableName', isAttr: true, type: 'String' },
        { name: 'variableChangeType', isAttr: true, type: 'String' },
      ],
    },
    {
      name: 'EventType', superClass: ['Element'],
      properties: [{ name: 'body', isBody: true, type: 'String' }],
    },
    {
      name: 'ChannelKey', superClass: ['Element'],
      properties: [{ name: 'body', isBody: true, type: 'String' }],
    },
    {
      name: 'Script', superClass: ['Element'],
      properties: [{ name: 'body', isBody: true, type: 'String' }],
    },
    {
      name: 'EventCorrelationParameter', superClass: ['Element'],
      properties: [
        { name: 'name', isAttr: true, type: 'String' },
        { name: 'type', isAttr: true, type: 'String' },
        { name: 'value', isAttr: true, type: 'String' },
      ],
    },
    {
      name: 'EventOutParameter', superClass: ['Element'],
      properties: [
        { name: 'source', isAttr: true, type: 'String' },
        { name: 'sourceType', isAttr: true, type: 'String' },
        { name: 'target', isAttr: true, type: 'String' },
      ],
    },
    {
      // flowable:field của http task (requestMethod/requestUrl/...),
      // dạng attr stringValue/expression mà converter engine đọc.
      name: 'Field', superClass: ['Element'],
      properties: [
        { name: 'name', isAttr: true, type: 'String' },
        { name: 'stringValue', isAttr: true, type: 'String' },
        { name: 'expression', isAttr: true, type: 'String' },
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
