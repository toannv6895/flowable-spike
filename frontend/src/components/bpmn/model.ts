import { t as tr } from '../../i18n';
// BPMN graph model của editor (content lưu versioned) + moddle extension
// schemas sr:/flowable:. Adapt từ spike diagram-js (MIT, không watermark);
// mở rộng parallel gateway, boundary error và reference event/data.

export type BpmnNodeType =
  | 'startEvent' | 'messageStart' | 'timerStart' | 'intermediateMessage'
  | 'intermediateTimer' | 'userTask' | 'serviceTask' | 'scriptTask' | 'dmnTask'
  | 'callActivity' | 'sendTask' | 'receiveTask' | 'manualTask' | 'auditTask'
  | 'exclusiveGateway' | 'parallelGateway' | 'inclusiveGateway' | 'eventGateway'
  | 'boundaryTimer' | 'boundaryError' | 'boundaryMessage'
  | 'boundaryCompensation' | 'endEvent' | 'errorEnd' | 'terminateEnd'
  | 'compensateEnd' | 'subProcess' | 'adHocSubProcess' | 'pool' | 'lane'
  | 'dataObject' | 'textAnnotation'
  | 'signalStart' | 'signalCatch' | 'signalThrow' | 'boundarySignal'
  | 'escalationStart' | 'boundaryEscalation' | 'escalationThrow'
  | 'conditionalStart' | 'conditionalCatch' | 'boundaryConditional'
  | 'linkCatch' | 'linkThrow'
  // Bổ sung: complex gateway, data store/input/output, group, generic +
  // business rule task, cancel (transaction), multiple event,
  // choreography/conversation (compile ở deploy, xem compiler backend).
  | 'complexGateway' | 'dataStore' | 'dataInput' | 'dataOutput' | 'group'
  | 'task' | 'businessRuleTask' | 'boundaryCancel' | 'cancelEnd'
  | 'multipleStart' | 'multipleCatch' | 'parallelMultipleCatch'
  | 'multipleBoundary'
  | 'choreographyTask' | 'subChoreography' | 'callChoreography'
  | 'conversation' | 'subConversation' | 'callConversation';

export interface BpmnNodeProps {
  assignee?: string;
  /** AssignmentTarget JSON string (picker); compile -> assignee/candidates. */
  assignmentTarget?: string;
  /** Authority: chặn complete khi approver vượt hạn mức. */
  authorityEnforce?: boolean;
  authorityAmountVariable?: string;
  /** Segregation of duties: initiator không tự duyệt. */
  segregationOfDuties?: boolean;
  formKey?: string;
  slaKey?: string;
  serviceKey?: string;
  operationKey?: string;
  /** Lát B2 field-first: hành động khai báo core generic trên
   *  serviceTask hiện có (sr:recordAction), không builder riêng. */
  recordActionKey?: string;
  /** Biến chứa UUID bản ghi đích chính của hành động. */
  recordTargetVariable?: string;
  /** Biến nhận kết quả thi hành; trống = actionResult. */
  recordResultVariable?: string;
  /** Tên biến nạp làm đầu vào cùng tên, phân tách dấu phẩy. */
  recordInputVariables?: string;
  /** Mẫu khóa idempotency, vd {processInstanceId}:{activityId}. */
  recordIdempotency?: string;
  /** Service task mapping biến vào/ra, text "name=variable; a=b"
   *  (sr:inputMapping/sr:outputMapping delegate đọc). */
  mappingIn?: string;
  mappingOut?: string;
  /** DOC-09 generateDocument trên serviceTask (delegate lifecycleAutomationTask). */
  automationKind?: 'generateDocument';
  documentTemplateKey?: string;
  documentOutputFormat?: 'word' | 'pdf' | 'text';
  documentOutputVariable?: string;
  documentName?: string;
  eventKey?: string;
  dataObjectKey?: string;
  /** ISO-8601 duration cho boundary timer, vd PT4H. */
  timerDuration?: string;
  /** Mã lỗi cho boundary error. */
  errorCode?: string;
  /** Node chủ của boundary event (task được gắn). */
  hostId?: string;
  /** Container chứa node: subProcess hoặc lane; lane chứa trong pool. */
  parentId?: string;
  /** Subprocess expanded (true) hay collapsed (false, ẩn node con). */
  expanded?: boolean;
  messageName?: string;
  /** Tên signal (signal start/catch/throw/boundary), khớp bpmn:Signal/@name. */
  signalName?: string;
  /** Mã escalation (start/boundary/throw), khớp bpmn:Escalation/@escalationCode. */
  escalationCode?: string;
  /** Điều kiện conditional event, vd ${amount > 1000}. */
  conditionExpression?: string;
  /** Tên link ghép cặp linkThrow -> linkCatch cùng tên. */
  linkName?: string;
  /** Boundary: true (mặc định) interrupting, false non-interrupting
   *  (signal/escalation/conditional/timer/message); start trong event
   *  subprocess: false = isInterrupting=false. */
  cancelActivity?: boolean;
  script?: string;
  scriptFormat?: string;
  decisionKey?: string;
  /** Decision service model (loại trừ decisionKey). */
  decisionServiceKey?: string;
  /** Notification model cho service/send task. */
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
  /** Mapping biến vào/ra DMN dạng text, vd salary=salary; approved=approved. */
  decisionMapping?: string;
  resultVariable?: string;
  calledElement?: string;
  candidateUsers?: string;
  candidateGroups?: string;
  dueDate?: string;
  priority?: string;
  category?: string;
  documentation?: string;
  /** Mỗi dòng event:classOrExpression, vd create:com.acme.Listener. */
  listeners?: string;
  multiInstance?: 'none' | 'parallel' | 'sequential';
  miCollection?: string;
  miElementVariable?: string;
  miCompletionCondition?: string;
  /**
   * Ad-hoc subprocess: type riêng 'adHocSubProcess' (container như
   * subProcess, XML bpmn:adHocSubProcess) là cách biểu diễn chính;
   * adHoc=true giữ kèm để graph JSON cũ (subProcess + adHoc) đọc được
   * (normalize đổi type). Ordering/completion/cancelRemainingInstances
   * là attr/element chuẩn của bpmn:AdHocSubProcess.
   */
  adHoc?: boolean;
  adHocOrdering?: 'parallel' | 'sequential';
  adHocCompletionCondition?: string;
  adHocCancelRemainingInstances?: boolean;
  /**
   * Standard loop (bpmn:standardLoopCharacteristics) cho activity;
   * loại trừ multiInstance (một activity chỉ một loopCharacteristics).
   */
  loopType?: 'none' | 'standard';
  loopCondition?: string;
  /** Số nguyên dương dạng text (XML loopMaximum là integer). */
  loopMaximum?: string;
  loopTestBefore?: boolean;
  dataObjectName?: string;
  dataState?: string;
  annotationText?: string;
  /** Subprocess: event subprocess / transaction (XML triggeredByEvent). */
  eventSubProcess?: boolean;
  transaction?: boolean;
  compensation?: boolean;
  /** Complex gateway: điều kiện kích hoạt join (activationCondition). */
  activationCondition?: string;
  /** Tên biến/kho cho dataStore/dataInput/dataOutput. */
  dataName?: string;
  /** Data input/output/store là collection. */
  isCollection?: boolean;
  /** Data store: sức chứa (số) hoặc rỗng = không giới hạn. */
  capacity?: string;
  /** Group artifact: tên category (bpmn:CategoryValue). */
  groupCategory?: string;
  /** Multiple event: mỗi mục kind:value cách nhau ';', vd
   *  "message:loanApproved; timer:PT4H; signal:go; error:CODE;
   *   escalation:CODE; conditional:${amount > 0}". */
  eventDefinitions?: string;
  /** Choreography/conversation: participant liên quan (tên).
   *  Legacy: với choreography = initiating participant nếu
   *  initiatingParticipantName trống; conversation có thể là danh sách
   *  tên cách nhau dấu phẩy (nhiều participantRef). */
  participantName?: string;
  /** Choreography band trên: participant khởi xướng (initiatingParticipantRef). */
  initiatingParticipantName?: string;
  /** Choreography band dưới: participant còn lại (participantRef thứ hai). */
  nonInitiatingParticipantName?: string;
  /** Conversation/callConversation: global conversation
   *  (bpmn:GlobalConversation) thay vì collaboration thường. */
  globalConversation?: boolean;
  /** Conversation/sub-conversation: id các message flow được nhóm
   *  (messageFlowRef), cách nhau dấu phẩy. Exchange đã vẽ trong
   *  process/collaboration chạy thật; conversation chỉ là lớp nhóm. */
  messageFlowRefs?: string;
  /** Data reference: id/tên dataObject/dataStore được tham chiếu
   *  (dataObjectRef/dataStoreRef); trống = tự sinh từ node. */
  dataReference?: string;
  /** Item definition: structureRef của bpmn:ItemDefinition
   *  (vd xsd:string, com.acme.Loan) cho data/task io. */
  itemSubjectRef?: string;
  /** ioSpecification của activity: mỗi mục "name[:itemType][[]]"
   *  cách nhau ';' ([] = isCollection), vd "amount:xsd:double; docs:Loan[]". */
  ioDataInputs?: string;
  ioDataOutputs?: string;
  /** Pool participant multiplicity (bpmn:ParticipantMultiplicity). */
  participantMultiplicityMin?: string;
  participantMultiplicityMax?: string;
  /** Pool interface (bpmn:Interface/@name) participant implement. */
  interfaceName?: string;
  /** Operations của interface: "op(inMessage->outMessage); op2" —
   *  message tùy chọn, vd "approve(loanRequested->loanApproved)". */
  interfaceOperations?: string;
}

export interface BpmnNode {
  id: string;
  type: BpmnNodeType;
  label: string;
  x: number;
  y: number;
  /** Kích thước container (subProcess/pool/lane); node thường theo type. */
  w?: number;
  h?: number;
  props: BpmnNodeProps;
}

export interface BpmnEdge {
  id: string;
  source: string;
  target: string;
  label?: string;
  condition?: string;
  /** sequence (mặc định), message flow giữa các pool, association
   *  (data/annotation), hoặc conversationLink nối conversation với
   *  participant (pool)/conversation khác. */
  kind?: 'sequence' | 'message' | 'association' | 'conversationLink';
  messageName?: string;
  /** Điểm gãy giữa của edge (không gồm 2 đầu neo vào node). */
  waypoints?: { x: number; y: number }[];
}

export interface BpmnVariable {
  name: string;
  type?: string;
  required?: boolean;
}

export interface BpmnGraph {
  nodes: BpmnNode[];
  edges: BpmnEdge[];
  /** Data contract cấp process: biến vào/ra khai báo tường minh. */
  variables?: BpmnVariable[];
}

export type BpmnPaletteGroup = 'Events' | 'Tasks' | 'Gateways' | 'Containers'
  | 'Artifacts' | 'Choreography';

export const BPMN_NODE_TYPES: Record<BpmnNodeType, {
  label: string; w: number; h: number;
  group: BpmnPaletteGroup;
}> = {
  startEvent: { get label() { return tr('common.start'); }, w: 36, h: 36, group: 'Events' },
  messageStart: { get label() { return tr('bpmn.messageStart'); }, w: 36, h: 36, group: 'Events' },
  intermediateMessage: { get label() { return tr('bpmn.messageCatch'); }, w: 36, h: 36, group: 'Events' },
  boundaryTimer: { get label() { return tr('bpmn.boundaryTimer'); }, w: 36, h: 36, group: 'Events' },
  boundaryError: { get label() { return tr('bpmn.boundaryError'); }, w: 36, h: 36, group: 'Events' },
  boundaryMessage: { get label() { return tr('bpmn.boundaryMessage'); }, w: 36, h: 36, group: 'Events' },
  endEvent: { get label() { return tr('bpmn.end'); }, w: 36, h: 36, group: 'Events' },
  userTask: { get label() { return tr('bpmn.userTask'); }, w: 130, h: 80, group: 'Tasks' },
  serviceTask: { get label() { return tr('common.serviceTask'); }, w: 130, h: 80, group: 'Tasks' },
  scriptTask: { get label() { return tr('common.scriptTask'); }, w: 130, h: 80, group: 'Tasks' },
  dmnTask: { get label() { return tr('bpmn.dMNTask'); }, w: 130, h: 80, group: 'Tasks' },
  callActivity: { get label() { return tr('bpmn.callActivity'); }, w: 130, h: 80, group: 'Tasks' },
  exclusiveGateway: { get label() { return tr('bpmn.exclusive'); }, w: 50, h: 50, group: 'Gateways' },
  parallelGateway: { get label() { return tr('bpmn.parallel'); }, w: 50, h: 50, group: 'Gateways' },
  subProcess: { get label() { return tr('bpmn.subprocess'); }, w: 360, h: 230, group: 'Containers' },
  adHocSubProcess: { get label() { return tr('bpmn.adHocSubprocess'); }, w: 360, h: 230, group: 'Containers' },
  pool: { get label() { return tr('bpmn.pool'); }, w: 760, h: 300, group: 'Containers' },
  lane: { get label() { return tr('bpmn.lane'); }, w: 720, h: 140, group: 'Containers' },
  timerStart: { get label() { return tr('bpmn.timerStart'); }, w: 36, h: 36, group: 'Events' },
  intermediateTimer: { get label() { return tr('bpmn.timerCatch'); }, w: 36, h: 36, group: 'Events' },
  boundaryCompensation: { get label() { return tr('bpmn.boundaryCompensate'); }, w: 36, h: 36, group: 'Events' },
  errorEnd: { get label() { return tr('bpmn.errorEnd'); }, w: 36, h: 36, group: 'Events' },
  terminateEnd: { get label() { return tr('bpmn.terminate'); }, w: 36, h: 36, group: 'Events' },
  compensateEnd: { get label() { return tr('bpmn.compensateEnd'); }, w: 36, h: 36, group: 'Events' },
  sendTask: { get label() { return tr('bpmn.sendTask'); }, w: 130, h: 80, group: 'Tasks' },
  auditTask: { get label() { return tr('common.auditTask'); }, w: 130, h: 80, group: 'Tasks' },
  receiveTask: { get label() { return tr('bpmn.receiveTask'); }, w: 130, h: 80, group: 'Tasks' },
  manualTask: { get label() { return tr('bpmn.manualTask'); }, w: 130, h: 80, group: 'Tasks' },
  inclusiveGateway: { get label() { return tr('bpmn.inclusive'); }, w: 50, h: 50, group: 'Gateways' },
  eventGateway: { get label() { return tr('bpmn.eventGateway'); }, w: 50, h: 50, group: 'Gateways' },
  signalStart: { get label() { return tr('bpmn.signalStart'); }, w: 36, h: 36, group: 'Events' },
  signalCatch: { get label() { return tr('bpmn.signalCatch'); }, w: 36, h: 36, group: 'Events' },
  signalThrow: { get label() { return tr('bpmn.signalThrow'); }, w: 36, h: 36, group: 'Events' },
  boundarySignal: { get label() { return tr('bpmn.boundarySignal'); }, w: 36, h: 36, group: 'Events' },
  escalationStart: { get label() { return tr('bpmn.escalationStart'); }, w: 36, h: 36, group: 'Events' },
  boundaryEscalation: { get label() { return tr('bpmn.boundaryEscalation'); }, w: 36, h: 36, group: 'Events' },
  escalationThrow: { get label() { return tr('bpmn.escalationThrow'); }, w: 36, h: 36, group: 'Events' },
  conditionalStart: { get label() { return tr('bpmn.conditionalStart'); }, w: 36, h: 36, group: 'Events' },
  conditionalCatch: { get label() { return tr('bpmn.conditionalCatch'); }, w: 36, h: 36, group: 'Events' },
  boundaryConditional: { get label() { return tr('bpmn.boundaryConditional'); }, w: 36, h: 36, group: 'Events' },
  linkCatch: { get label() { return tr('bpmn.linkCatch'); }, w: 36, h: 36, group: 'Events' },
  linkThrow: { get label() { return tr('bpmn.linkThrow'); }, w: 36, h: 36, group: 'Events' },
  dataObject: { get label() { return tr('common.dataObject'); }, w: 54, h: 72, group: 'Artifacts' },
  textAnnotation: { get label() { return tr('bpmn.annotation'); }, w: 150, h: 70, group: 'Artifacts' },
  complexGateway: { get label() { return tr('bpmn.complex'); }, w: 50, h: 50, group: 'Gateways' },
  dataStore: { get label() { return tr('bpmn.dataStore'); }, w: 70, h: 60, group: 'Artifacts' },
  dataInput: { get label() { return tr('bpmn.dataInput'); }, w: 54, h: 72, group: 'Artifacts' },
  dataOutput: { get label() { return tr('bpmn.dataOutput'); }, w: 54, h: 72, group: 'Artifacts' },
  group: { get label() { return tr('common.group'); }, w: 260, h: 160, group: 'Artifacts' },
  task: { get label() { return tr('common.task'); }, w: 130, h: 80, group: 'Tasks' },
  businessRuleTask: { get label() { return tr('bpmn.businessRule'); }, w: 130, h: 80, group: 'Tasks' },
  boundaryCancel: { get label() { return tr('bpmn.boundaryCancel'); }, w: 36, h: 36, group: 'Events' },
  cancelEnd: { get label() { return tr('bpmn.cancelEnd'); }, w: 36, h: 36, group: 'Events' },
  multipleStart: { get label() { return tr('bpmn.multipleStart'); }, w: 36, h: 36, group: 'Events' },
  multipleCatch: { get label() { return tr('bpmn.multipleCatch'); }, w: 36, h: 36, group: 'Events' },
  parallelMultipleCatch: { get label() { return tr('bpmn.parallelMultiple'); }, w: 36, h: 36, group: 'Events' },
  multipleBoundary: { get label() { return tr('bpmn.boundaryMultiple'); }, w: 36, h: 36, group: 'Events' },
  choreographyTask: { get label() { return tr('bpmn.choreographyTask'); }, w: 150, h: 90, group: 'Choreography' },
  subChoreography: { get label() { return tr('bpmn.subChoreography'); }, w: 360, h: 230, group: 'Choreography' },
  callChoreography: { get label() { return tr('bpmn.callChoreography'); }, w: 150, h: 90, group: 'Choreography' },
  conversation: { get label() { return tr('bpmn.conversation'); }, w: 110, h: 70, group: 'Choreography' },
  subConversation: { get label() { return tr('bpmn.subConversation'); }, w: 300, h: 200, group: 'Choreography' },
  callConversation: { get label() { return tr('bpmn.callConversation'); }, w: 110, h: 70, group: 'Choreography' },
};

export const BPMN_PALETTE_GROUPS: BpmnPaletteGroup[] = [
  'Events', 'Tasks', 'Gateways', 'Containers', 'Artifacts', 'Choreography',
];

export function isBoundary(type: BpmnNodeType): boolean {
  return type === 'boundaryTimer' || type === 'boundaryError'
    || type === 'boundaryMessage' || type === 'boundaryCompensation'
    || type === 'boundarySignal' || type === 'boundaryEscalation'
    || type === 'boundaryConditional' || type === 'boundaryCancel'
    || type === 'multipleBoundary';
}

/** Start event mọi loại (không có incoming sequence flow). */
export const BPMN_START_TYPES: BpmnNodeType[] = [
  'startEvent', 'messageStart', 'timerStart', 'signalStart',
  'escalationStart', 'conditionalStart', 'multipleStart',
];

/** End event mọi loại (không có outgoing sequence flow). */
export const BPMN_END_TYPES: BpmnNodeType[] = [
  'endEvent', 'errorEnd', 'terminateEnd', 'compensateEnd', 'cancelEnd',
];

/** Multiple event (nhiều event definition trên một event). */
export const BPMN_MULTIPLE_TYPES: BpmnNodeType[] = [
  'multipleStart', 'multipleCatch', 'parallelMultipleCatch',
  'multipleBoundary',
];

/** Choreography activity (sống trong bpmn:Choreography, không phải process). */
export const BPMN_CHOREOGRAPHY_TYPES: BpmnNodeType[] = [
  'choreographyTask', 'subChoreography', 'callChoreography',
];

/** Conversation node (sống trong collaboration.conversations). */
export const BPMN_CONVERSATION_TYPES: BpmnNodeType[] = [
  'conversation', 'subConversation', 'callConversation',
];

/**
 * Modeling-only: vẽ/import/export XML được nhưng deploy luôn bị
 * chặn. Hiện trống: multiple event/choreography compile sang
 * construct chạy được, conversation compile khi overlay model
 * executable (pure conversation diagram bị chặn ở backend compiler
 * + local problem riêng).
 */
export const BPMN_MODELING_ONLY_TYPES: BpmnNodeType[] = [];

/**
 * Engine không execute trực tiếp (complex gateway compile ở
 * deploy): local problem cảnh báo. businessRuleTask đã bỏ khỏi
 * danh sách (MRR-307/IDREF41): backend compiler rewrite editor
 * shape sang serviceTask type=dmn chạy thật.
 */
export const BPMN_ENGINE_UNSUPPORTED_TYPES: BpmnNodeType[] = [
  'complexGateway',
];

/** Data artifact nối bằng data association thay vì sequence flow. */
export const BPMN_DATA_TYPES: BpmnNodeType[] = [
  'dataObject', 'dataStore', 'dataInput', 'dataOutput',
];

export function isStartEvent(type: BpmnNodeType): boolean {
  return BPMN_START_TYPES.includes(type);
}

export function isEndEvent(type: BpmnNodeType): boolean {
  return BPMN_END_TYPES.includes(type);
}

export function isContainer(type: BpmnNodeType): boolean {
  return type === 'subProcess' || type === 'adHocSubProcess'
    || type === 'pool' || type === 'lane'
    || type === 'subChoreography' || type === 'subConversation';
}

/** Subprocess thường hoặc ad-hoc (cùng vai container/activity). */
export function isSubProcess(type: BpmnNodeType): boolean {
  return type === 'subProcess' || type === 'adHocSubProcess';
}

/** Container chứa flow/conversation node con (không phải pool/lane). */
export function isFlowContainer(type: BpmnNodeType): boolean {
  return isSubProcess(type) || type === 'subChoreography'
    || type === 'subConversation';
}

/** Activity gắn được loopCharacteristics (standard loop / multi-instance). */
export const BPMN_ACTIVITY_TYPES: BpmnNodeType[] = [
  'userTask', 'serviceTask', 'scriptTask', 'dmnTask', 'callActivity',
  'sendTask', 'receiveTask', 'manualTask', 'task', 'businessRuleTask',
  'auditTask', 'subProcess', 'adHocSubProcess',
];

/** Loại node nhãn nằm trong hộp (task/activity): hộp giãn theo nhãn. */
const LABEL_BOX_TYPES: BpmnNodeType[] = [
  'userTask', 'serviceTask', 'scriptTask', 'dmnTask', 'callActivity',
  'sendTask', 'receiveTask', 'manualTask', 'task', 'businessRuleTask',
  'auditTask', 'choreographyTask', 'callChoreography', 'conversation',
  'callConversation',
];

/**
 * Kích thước node: task nhãn dài tự rộng/cao hơn mặc định để nhãn
 * wrap trọn 3-4 dòng trong node thay vì cắt ellipsis (UI9C; trước
 * đây hộp 130x80 chừa gutter icon chỉ chứa ~42 ký tự). Kích thước
 * khai tường minh (DI import/seed) là sàn, không thu nhỏ dưới nó;
 * trần 216x108 để graph không phình vô hạn — nhãn dài hơn nữa vẫn
 * ellipsis + tooltip đầy đủ ở renderer.
 */
export function nodeSize(node: BpmnNode): { w: number; h: number } {
  const def = BPMN_NODE_TYPES[node.type];
  const baseW = node.w ?? def.w;
  const baseH = node.h ?? def.h;
  if (!LABEL_BOX_TYPES.includes(node.type)) return { w: baseW, h: baseH };
  const label = (node.label || '').trim();
  if (!label) return { w: baseW, h: baseH };
  // ~6,6px/ký tự ở font 12, pad ngang 20px; mục tiêu tối đa 4 dòng.
  const charsAt = (w: number) => Math.max(8, Math.floor((w - 24) / 7.4));
  let w = baseW;
  while (w < 216 && Math.ceil(label.length / charsAt(w)) > 5) w += 14;
  const lines = Math.min(5, Math.ceil(label.length / charsAt(w)));
  const h = Math.max(baseH, Math.min(124, lines * 14 + 34));
  return { w, h };
}

/** Pool chứa node (qua lane/subprocess lồng nhau), null nếu ngoài pool. */
export function poolOf(graph: BpmnGraph, nodeId: string): string | null {
  const byId = new Map(graph.nodes.map((n) => [n.id, n]));
  let current = byId.get(nodeId);
  const seen = new Set<string>();
  while (current && !seen.has(current.id)) {
    if (current.type === 'pool') return current.id;
    seen.add(current.id);
    current = current.props.parentId ? byId.get(current.props.parentId) : undefined;
  }
  return null;
}

let uid = 0;
export function nextBpmnId(type: string): string {
  uid += 1;
  return `${type}_${Date.now().toString(36)}${uid}`;
}

/**
 * Graph khởi đầu cho model mới (chưa có definition): chỉ Bắt đầu →
 * Kết thúc, không graph mẫu nghiệp vụ — người dùng tự thêm bước từ
 * palette, không phải xoá node mẫu của quy trình khác (ui-4).
 */
export function starterBpmnGraph(): BpmnGraph {
  return {
    nodes: [
      { id: 'start', type: 'startEvent', label: tr('common.start'), x: 160, y: 180, props: {} },
      { id: 'end', type: 'endEvent', label: tr('bpmn.end'), x: 420, y: 180, props: {} },
    ],
    edges: [{ id: 'flow_start_end', source: 'start', target: 'end' }],
  };
}

/** Quy trình vay mẫu (seed/demo), không dùng cho model mới. */
export function defaultBpmnGraph(): BpmnGraph {
  return {
    nodes: [
      { id: 'start', type: 'startEvent', label: tr('common.start'), x: 80, y: 162, props: {} },
      {
        id: 'loanDetails', type: 'userTask', label: tr('bpmn.loanDetails'), x: 210, y: 138,
        props: {
          assignee: 'olivia', formKey: 'loanApplication',
          slaKey: 'loanApplicationSLA',
        },
      },
      {
        id: 'slaTimer', type: 'boundaryTimer', label: tr('bpmn.sLATimer'), x: 257, y: 202,
        props: { hostId: 'loanDetails', timerDuration: 'PT4H' },
      },
      {
        id: 'approvedGateway', type: 'exclusiveGateway', label: tr('bpmn.approved'),
        x: 440, y: 155, props: {},
      },
      {
        id: 'customerServiceTask', type: 'serviceTask', label: tr('bpmn.customerService'),
        x: 580, y: 140, props: { serviceKey: 'customerService' },
      },
      { id: 'end', type: 'endEvent', label: tr('bpmn.end'), x: 780, y: 162, props: {} },
      { id: 'escalated', type: 'endEvent', label: tr('bpmn.escalated'), x: 447, y: 320, props: {} },
    ],
    edges: [
      { id: 'flow_start', source: 'start', target: 'loanDetails' },
      { id: 'flow_gateway', source: 'loanDetails', target: 'approvedGateway' },
      {
        id: 'flow_yes', source: 'approvedGateway', target: 'customerServiceTask',
        label: 'yes', condition: '${approved}',
      },
      { id: 'flow_end', source: 'customerServiceTask', target: 'end' },
      { id: 'flow_timer', source: 'slaTimer', target: 'escalated' },
      {
        id: 'flow_no', source: 'approvedGateway', target: 'escalated',
        label: 'no', condition: '${!approved}',
      },
    ],
  };
}

/** Chuẩn hoá content đọc từ backend; null nếu không phải graph. */
export function normalizeBpmnGraph(raw: unknown): BpmnGraph | null {
  if (!raw || typeof raw !== 'object') return null;
  const record = raw as Record<string, unknown>;
  if (!Array.isArray(record.nodes) || !Array.isArray(record.edges)) return null;
  const nodes: BpmnNode[] = [];
  for (const item of record.nodes as Record<string, unknown>[]) {
    // Seed backend dùng type boundaryEvent + props phẳng (assignee/formKey/
    // attachedTo/timerDuration ở cấp node); chuẩn hoá về schema editor.
    let type = String(item.type ?? '') as BpmnNodeType;
    if ((type as string) === 'boundaryEvent') {
      type = item.errorCode ? 'boundaryError'
        : item.messageName ? 'boundaryMessage'
          : item.signalName ? 'boundarySignal'
            : item.escalationCode ? 'boundaryEscalation'
              : item.conditionExpression ? 'boundaryConditional'
                : 'boundaryTimer';
    }
    if (!(type in BPMN_NODE_TYPES) || !item.id) continue;
    const flat: Record<string, unknown> = {};
    for (const field of ['assignee', 'formKey', 'slaKey', 'serviceKey',
      'operationKey', 'mappingIn', 'mappingOut', 'eventKey', 'dataObjectKey', 'timerDuration',
      'errorCode', 'parentId', 'messageName', 'script', 'scriptFormat',
      'decisionKey', 'decisionServiceKey', 'notificationKey',
      'customEventKey', 'auditType', 'auditSubType', 'auditContent',
      'auditCategory', 'auditPayload', 'auditCreator',
      'decisionMapping', 'resultVariable',
      'calledElement',
      'candidateUsers', 'candidateGroups', 'dueDate', 'priority', 'category',
      'assignmentTarget', 'authorityAmountVariable',
      'documentation', 'listeners', 'multiInstance', 'miCollection',
      'signalName', 'escalationCode', 'conditionExpression', 'linkName',
      'miElementVariable', 'miCompletionCondition', 'adHocOrdering',
      'adHocCompletionCondition', 'loopType', 'loopCondition',
      'loopMaximum', 'dataObjectName',
      'dataState', 'annotationText', 'activationCondition', 'dataName',
      'capacity', 'groupCategory', 'eventDefinitions',
      'participantName', 'initiatingParticipantName',
      'nonInitiatingParticipantName', 'dataReference', 'itemSubjectRef',
      'ioDataInputs', 'ioDataOutputs', 'participantMultiplicityMin',
      'participantMultiplicityMax', 'interfaceName',
      'interfaceOperations', 'messageFlowRefs', 'automationKind',
      'documentTemplateKey', 'documentOutputFormat',
      'documentOutputVariable', 'documentName'] as const) {
      if (item[field]) flat[field] = item[field];
    }
    if (item.attachedTo) flat.hostId = item.attachedTo;
    if (typeof item.cancelActivity === 'boolean') {
      flat.cancelActivity = item.cancelActivity;
    }
    if (typeof item.isCollection === 'boolean') {
      flat.isCollection = item.isCollection;
    }
    for (const field of ['adHoc', 'adHocCancelRemainingInstances',
      'loopTestBefore', 'globalConversation', 'authorityEnforce',
      'segregationOfDuties'] as const) {
      if (typeof item[field] === 'boolean') flat[field] = item[field];
    }
    nodes.push({
      id: String(item.id),
      type,
      label: String(item.label ?? BPMN_NODE_TYPES[type].label),
      x: Number(item.x ?? 100),
      y: Number(item.y ?? 100),
      w: item.w ? Number(item.w) : undefined,
      h: item.h ? Number(item.h) : undefined,
      props: {
        ...flat,
        ...(item.props && typeof item.props === 'object' ? item.props : {}),
      } as BpmnNodeProps,
    });
    // Graph cũ: subProcess + adHoc=true -> type riêng adHocSubProcess.
    const pushed = nodes[nodes.length - 1];
    if (pushed.type === 'subProcess' && pushed.props.adHoc) {
      pushed.type = 'adHocSubProcess';
    }
    if (pushed.type === 'adHocSubProcess') pushed.props.adHoc = true;
  }
  if (nodes.length === 0) return null;
  const ids = new Set(nodes.map((n) => n.id));
  const edges: BpmnEdge[] = [];
  for (const item of record.edges as Record<string, unknown>[]) {
    if (!item.id || !ids.has(String(item.source)) || !ids.has(String(item.target))) {
      continue;
    }
    edges.push({
      id: String(item.id),
      source: String(item.source),
      target: String(item.target),
      label: item.label ? String(item.label) : undefined,
      condition: item.condition ? String(item.condition) : undefined,
      kind: item.kind === 'message' || item.kind === 'association'
        || item.kind === 'conversationLink' ? item.kind : undefined,
      messageName: item.messageName ? String(item.messageName) : undefined,
      waypoints: Array.isArray(item.waypoints)
        ? (item.waypoints as Record<string, unknown>[])
          .filter((point) => Number.isFinite(Number(point?.x))
            && Number.isFinite(Number(point?.y)))
          .map((point) => ({ x: Number(point.x), y: Number(point.y) }))
        : undefined,
    });
  }
  for (const edge of edges) {
    if (edge.waypoints && edge.waypoints.length === 0) delete edge.waypoints;
  }
  const variables = Array.isArray(record.variables)
    ? (record.variables as Record<string, unknown>[])
      .filter((v) => v.name)
      .map((v) => ({
        name: String(v.name),
        type: v.type ? String(v.type) : undefined,
        required: v.required === true || undefined,
      }))
    : undefined;
  return { nodes, edges, variables: variables?.length ? variables : undefined };
}

export interface BpmnIoEntry {
  name: string;
  itemSubjectRef?: string;
  isCollection?: boolean;
}

/** "amount:xsd:double; docs:Loan[]" -> entries ioSpecification.
 *  Tên trùng/rỗng bỏ; [] cuối = collection. */
export function parseIoEntries(text?: string): BpmnIoEntry[] {
  const entries: BpmnIoEntry[] = [];
  const seen = new Set<string>();
  for (const part of (text || '').split(';')) {
    let entry = part.trim();
    if (!entry) continue;
    const isCollection = entry.endsWith('[]');
    if (isCollection) entry = entry.slice(0, -2).trim();
    const at = entry.indexOf(':');
    const name = (at < 0 ? entry : entry.slice(0, at)).trim();
    const itemSubjectRef = at < 0 ? undefined
      : entry.slice(at + 1).trim() || undefined;
    if (!name || seen.has(name)) continue;
    seen.add(name);
    entries.push({
      name, itemSubjectRef,
      isCollection: isCollection || undefined,
    });
  }
  return entries;
}

/** Ngược parseIoEntries; rỗng -> undefined. */
export function formatIoEntries(entries: BpmnIoEntry[]): string | undefined {
  const text = entries.map((entry) => entry.name
    + (entry.itemSubjectRef ? `:${entry.itemSubjectRef}` : '')
    + (entry.isCollection ? '[]' : '')).join('; ');
  return text || undefined;
}

export interface BpmnInterfaceOperation {
  name: string;
  inMessage?: string;
  outMessage?: string;
}

/** "approve(req->resp); ping" -> operations của bpmn:Interface. */
export function parseInterfaceOperations(
  text?: string,
): BpmnInterfaceOperation[] {
  const operations: BpmnInterfaceOperation[] = [];
  const seen = new Set<string>();
  for (const part of (text || '').split(';')) {
    const entry = part.trim();
    if (!entry) continue;
    const match = entry.match(/^([^(]+)(?:\(([^)]*)\))?$/);
    if (!match) continue;
    const name = match[1].trim();
    if (!name || seen.has(name)) continue;
    seen.add(name);
    const [inMessage, outMessage] = (match[2] || '').split('->')
      .map((value) => value.trim() || undefined);
    operations.push({ name, inMessage, outMessage });
  }
  return operations;
}

/** Ngược parseInterfaceOperations; rỗng -> undefined. */
export function formatInterfaceOperations(
  operations: BpmnInterfaceOperation[],
): string | undefined {
  const text = operations.map((operation) => operation.name
    + (operation.inMessage || operation.outMessage
      ? `(${operation.inMessage || ''}->${operation.outMessage || ''})`
      : '')).join('; ');
  return text || undefined;
}

/** Hai participant của choreography activity (initiating trước). */
export function choreographyParticipants(props: BpmnNodeProps): {
  initiating: string; nonInitiating?: string;
} {
  return {
    initiating: props.initiatingParticipantName || props.participantName
      || 'Participant',
    nonInitiating: props.nonInitiatingParticipantName || undefined,
  };
}

// Extension sr:reference mang key của module gốc (service/form/sla/
// event/data) vào BPMN XML để runtime tra cứu, không hard-code delegate.
// sr:service + sr:inputMapping/outputMapping là extension delegate
// serviceRegistryTask đọc thật khi chạy (thiếu -> SERVICE_NOT_CONFIGURED).
export const SR_MODDLE = {
  name: 'SR', prefix: 'sr', uri: 'http://orchestrate.example/sr',
  xml: { tagAlias: 'lowerCase' }, associations: [],
  types: [{
    name: 'Reference', superClass: ['Element'],
    properties: [
      { name: 'key', isAttr: true, type: 'String' },
      { name: 'serviceKey', isAttr: true, type: 'String' },
      { name: 'operationKey', isAttr: true, type: 'String' },
      { name: 'formKey', isAttr: true, type: 'String' },
      { name: 'slaKey', isAttr: true, type: 'String' },
      { name: 'eventKey', isAttr: true, type: 'String' },
      { name: 'dataObjectKey', isAttr: true, type: 'String' },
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
      { name: 'decisionMapping', isAttr: true, type: 'String' },
      { name: 'assignmentTarget', isAttr: true, type: 'String' },
      { name: 'authorityEnforce', isAttr: true, type: 'String' },
      { name: 'authorityAmountVariable', isAttr: true, type: 'String' },
      { name: 'segregationOfDuties', isAttr: true, type: 'String' },
      { name: 'automationKind', isAttr: true, type: 'String' },
      { name: 'documentTemplateKey', isAttr: true, type: 'String' },
      { name: 'documentOutputFormat', isAttr: true, type: 'String' },
      { name: 'documentOutputVariable', isAttr: true, type: 'String' },
      { name: 'documentName', isAttr: true, type: 'String' },
    ],
  }, {
    // Tên type moddle là định danh kỹ thuật cố định, không qua i18n:
    // locale VI từng cho "Dịch vụ" khiến xml.ts tạo sr:Service bị
    // moddle ném unknown type, chặn validate/deploy/save (ui-2).
    name: 'Service', superClass: ['Element'],
    properties: [
      { name: 'key', isAttr: true, type: 'String' },
      { name: 'operation', isAttr: true, type: 'String' },
      { name: 'version', isAttr: true, type: 'String' },
    ],
  }, {
    // Lát B2: field hành động khai báo trên serviceTask hiện có.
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

// form:reference / sla:reference là extension form + SLA runtime đọc
// (khác sr:reference chỉ mang key cho editor); thiếu chúng task không
// gắn form và SLA không khởi tạo.
export const FORM_MODDLE = {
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

export const SLA_MODDLE = {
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

export const FLOWABLE_BPMN_MODDLE = {
  name: 'Flowable', prefix: 'flowable', uri: 'http://flowable.org/bpmn',
  xml: { tagAlias: 'lowerCase' }, associations: [],
  types: [
    {
      name: 'UserTask', extends: ['bpmn:UserTask'],
      properties: [
        { name: 'assignee', isAttr: true, type: 'String' },
        { name: 'candidateUsers', isAttr: true, type: 'String' },
        { name: 'candidateGroups', isAttr: true, type: 'String' },
        { name: 'dueDate', isAttr: true, type: 'String' },
        { name: 'priority', isAttr: true, type: 'String' },
        { name: 'category', isAttr: true, type: 'String' },
        { name: 'formKey', isAttr: true, type: 'String' },
      ],
    },
    {
      name: 'ServiceTask', extends: ['bpmn:ServiceTask'],
      properties: [{ name: 'delegateExpression', isAttr: true, type: 'String' }],
    },
    {
      // Flowable DMN task = serviceTask flowable:type="dmn" (businessRuleTask
      // là Drools, cần kie/drools không có trong stack).
      name: 'DmnServiceTask', extends: ['bpmn:ServiceTask'],
      properties: [
        { name: 'type', isAttr: true, type: 'String' },
        { name: 'decisionTableReferenceKey', isAttr: true, type: 'String' },
        { name: 'decisionTableSameDeployment', isAttr: true, type: 'Boolean' },
        { name: 'decisionTableThrowErrorOnNoHits', isAttr: true, type: 'Boolean' },
        { name: 'resultVariable', isAttr: true, type: 'String' },
      ],
    },
    {
      name: 'TaskListener', superClass: ['Element'],
      properties: [
        { name: 'event', isAttr: true, type: 'String' },
        { name: 'class', isAttr: true, type: 'String' },
        { name: 'expression', isAttr: true, type: 'String' },
        { name: 'delegateExpression', isAttr: true, type: 'String' },
      ],
    },
    {
      name: 'ExecutionListener', superClass: ['Element'],
      properties: [
        { name: 'event', isAttr: true, type: 'String' },
        { name: 'class', isAttr: true, type: 'String' },
        { name: 'expression', isAttr: true, type: 'String' },
        { name: 'delegateExpression', isAttr: true, type: 'String' },
      ],
    },
    {
      name: 'MultiInstance', extends: ['bpmn:MultiInstanceLoopCharacteristics'],
      properties: [
        { name: 'collection', isAttr: true, type: 'String' },
        { name: 'elementVariable', isAttr: true, type: 'String' },
      ],
    },
    {
      name: 'Field', superClass: ['Element'],
      properties: [
        { name: 'name', isAttr: true, type: 'String' },
        { name: 'string', type: 'String' },
      ],
    },
  ],
};
