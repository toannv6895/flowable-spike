// Shared plain-graph model + BPMN/CMMN XML via bpmn-moddle / cmmn-moddle (both MIT).
// Used identically by the React app and scripts/roundtrip.mjs (Node).
import { BpmnModdle } from 'bpmn-moddle';
import CmmnModdle from 'cmmn-moddle';

export const KINDS = {
  start:        { label: 'Start',           w: 44,  h: 44,  shape: 'circle',  fill: '#e6f4ea', stroke: '#389e0d' },
  end:          { label: 'End',             w: 44,  h: 44,  shape: 'circle',  fill: '#fff1f0', stroke: '#cf1322', strokeWidth: 4 },
  userTask:     { label: 'User task',       w: 150, h: 72,  shape: 'rect',    fill: '#e6f4ff', stroke: '#1677ff' },
  serviceTask:  { label: 'Service task',    w: 150, h: 72,  shape: 'rect',    fill: '#fff7e6', stroke: '#d46b08' },
  gateway:      { label: 'Exclusive GW',    w: 56,  h: 56,  shape: 'polygon', fill: '#fffbe6', stroke: '#d4b106' },
  boundary:     { label: 'Boundary timer',  w: 36,  h: 36,  shape: 'circle',  fill: '#fff',    stroke: '#722ed1', dash: '4 2' },
  stage:        { label: 'Stage',           w: 560, h: 320, shape: 'rect',    fill: '#fafafa', stroke: '#595959', dash: '6 3', container: true },
  humanTask:    { label: 'Human task',      w: 150, h: 72,  shape: 'rect',    fill: '#e6f4ff', stroke: '#1677ff' },
  userEventListener: { label: 'User event', w: 130, h: 64,  shape: 'polygon', fill: '#f9f0ff', stroke: '#722ed1' },
  sentry:       { label: 'Sentry',          w: 34,  h: 34,  shape: 'polygon', fill: '#fff',    stroke: '#000' },
};
export const PALETTE = {
  bpmn: ['start', 'userTask', 'serviceTask', 'gateway', 'boundary', 'end'],
  cmmn: ['stage', 'humanTask', 'userEventListener', 'sentry'],
};

export function seedBpmn() {
  return {
    nodes: [
      { id: 'start', kind: 'start', x: 60, y: 190, label: 'Start', props: {} },
      { id: 'formTask', kind: 'userTask', x: 190, y: 176, label: 'Loan details',
        props: { assignee: '${initiator}', formKey: 'loanApplication', slaKey: 'loanApplicationSLA' } },
      { id: 'timerBoundary', kind: 'boundary', x: 322, y: 230, label: 'PT4H', parent: 'formTask',
        props: { timer: 'PT4H', cancelActivity: true } },
      { id: 'gw', kind: 'gateway', x: 430, y: 184, label: 'Approved?', props: {} },
      { id: 'svcTask', kind: 'serviceTask', x: 570, y: 100, label: 'Customer service',
        props: { serviceKey: 'customerService', delegateExpression: '${serviceRegistryTask}' } },
      { id: 'end', kind: 'end', x: 800, y: 190, label: 'End', props: {} },
    ],
    edges: [
      { id: 'f1', source: 'start', target: 'formTask', label: '', props: {} },
      { id: 'f2', source: 'formTask', target: 'gw', label: '', props: {} },
      { id: 'f3', source: 'gw', target: 'svcTask', label: 'amount > 1000', props: { condition: '${amount > 1000}' } },
      { id: 'f4', source: 'gw', target: 'end', label: 'else', props: { condition: '${amount <= 1000}' } },
      { id: 'f5', source: 'svcTask', target: 'end', label: '', props: {} },
      { id: 'f6', source: 'timerBoundary', target: 'end', label: 'timeout', props: {} },
    ],
  };
}
export function seedCmmn() {
  return {
    nodes: [
      { id: 'stage', kind: 'stage', x: 80, y: 70, label: 'Review stage', props: {} },
      { id: 'eventListener', kind: 'userEventListener', x: 140, y: 210, label: 'Start review', parent: 'stage', props: {} },
      { id: 'entrySentry', kind: 'sentry', x: 330, y: 225, label: '', parent: 'stage', props: { standardEvent: 'occur' } },
      { id: 'humanTask', kind: 'humanTask', x: 430, y: 206, label: 'Review loan',
        parent: 'stage', props: { assignee: 'olivia', formKey: 'loanReview' } },
    ],
    edges: [
      { id: 'a1', source: 'eventListener', target: 'entrySentry', label: 'occur', props: {} },
      { id: 'a2', source: 'entrySentry', target: 'humanTask', label: 'entry', props: {} },
    ],
  };
}

// ---------- moddle descriptors (our own Flowable/SR extension schema) ----------
const srDescriptor = {
  name: 'SR', prefix: 'sr', uri: 'http://orchestrate.example/sr', xml: { tagAlias: 'lowerCase' },
  associations: [],
  types: [{ name: 'Reference', superClass: ['Element'], properties: [
    { name: 'serviceKey', isAttr: true, type: 'String' },
    { name: 'formKey', isAttr: true, type: 'String' },
    { name: 'slaKey', isAttr: true, type: 'String' },
  ] }],
};
const flowableDescriptor = {
  name: 'Flowable', prefix: 'flowable', uri: 'http://flowable.org/bpmn', xml: { tagAlias: 'lowerCase' },
  associations: [],
  types: [
    { name: 'UserTask', extends: ['bpmn:UserTask'], properties: [
      { name: 'assignee', isAttr: true, type: 'String' },
      { name: 'formKey', isAttr: true, type: 'String' },
    ] },
    { name: 'ServiceTask', extends: ['bpmn:ServiceTask'], properties: [
      { name: 'delegateExpression', isAttr: true, type: 'String' },
    ] },
  ],
};
export const bpmnModdle = () => new BpmnModdle({ sr: srDescriptor, flowable: flowableDescriptor });
export const cmmnModdle = () => new CmmnModdle();
// cmmn-moddle@5: callback API (pre-promise moddle), unlike bpmn-moddle@10.
const cmmnToXML = (m, root) => new Promise((res, rej) =>
  m.toXML(root, { format: true }, (err, xml) => (err ? rej(err) : res(xml))));
const cmmnFromXML = (m, xml) => new Promise((res, rej) =>
  m.fromXML(xml, (err, rootElement, context) =>
    (err ? rej(err) : res({ rootElement, warnings: context?.warnings || [] }))));

const size = (n) => ({ w: n.w || KINDS[n.kind].w, h: n.h || KINDS[n.kind].h });
const center = (n) => { const s = size(n); return { x: n.x + s.w / 2, y: n.y + s.h / 2 }; };

// ---------- BPMN export ----------
export async function exportBpmn(model) {
  const m = bpmnModdle();
  const byId = new Map(model.nodes.map((n) => [n.id, n]));
  const els = new Map();
  const typeOf = { start: 'bpmn:StartEvent', end: 'bpmn:EndEvent', userTask: 'bpmn:UserTask',
    serviceTask: 'bpmn:ServiceTask', gateway: 'bpmn:ExclusiveGateway', boundary: 'bpmn:BoundaryEvent' };
  for (const n of model.nodes) {
    const el = m.create(typeOf[n.kind], { id: n.id, name: n.label || undefined });
    if (n.kind === 'userTask') {
      el.assignee = n.props.assignee || undefined;
      el.formKey = n.props.formKey || undefined;
      el.extensionElements = m.create('bpmn:ExtensionElements', { values: [
        m.create('sr:Reference', { formKey: n.props.formKey, slaKey: n.props.slaKey }) ] });
    }
    if (n.kind === 'serviceTask') {
      el.delegateExpression = n.props.delegateExpression || '${serviceRegistryTask}';
      el.extensionElements = m.create('bpmn:ExtensionElements', { values: [
        m.create('sr:Reference', { serviceKey: n.props.serviceKey }) ] });
    }
    if (n.kind === 'boundary') {
      el.cancelActivity = n.props.cancelActivity !== false;
      el.eventDefinitions = [m.create('bpmn:TimerEventDefinition', {
        timeDuration: m.create('bpmn:FormalExpression', { body: n.props.timer || 'PT4H' }) })];
    }
    els.set(n.id, el);
  }
  for (const n of model.nodes) if (n.kind === 'boundary' && n.parent) els.get(n.id).attachedToRef = els.get(n.parent);
  const flows = model.edges.map((e) => {
    const f = m.create('bpmn:SequenceFlow', { id: e.id, name: e.label || undefined,
      sourceRef: els.get(e.source), targetRef: els.get(e.target) });
    if (e.props.condition) f.conditionExpression = m.create('bpmn:FormalExpression', { body: e.props.condition });
    return f;
  });
  for (const f of flows) {
    (f.sourceRef.outgoing ||= []).push(f);
    (f.targetRef.incoming ||= []).push(f);
  }
  const process = m.create('bpmn:Process', { id: 'loanProcess', name: 'Loan process', isExecutable: true,
    flowElements: [...els.values(), ...flows] });
  const plane = m.create('bpmndi:BPMNPlane', { id: 'Plane_1', bpmnElement: process, planeElement: [
    ...model.nodes.map((n) => { const s = size(n);
      return m.create('bpmndi:BPMNShape', { id: `shape_${n.id}`, bpmnElement: els.get(n.id),
        bounds: m.create('dc:Bounds', { x: n.x, y: n.y, width: s.w, height: s.h }) }); }),
    ...model.edges.map((e) => { const a = center(byId.get(e.source)), b = center(byId.get(e.target));
      return m.create('bpmndi:BPMNEdge', { id: `edge_${e.id}`, bpmnElement: flows.find((f) => f.id === e.id),
        waypoint: [m.create('dc:Point', a), m.create('dc:Point', b)] }); }),
  ] });
  const defs = m.create('bpmn:Definitions', { id: 'Defs_1', targetNamespace: 'http://orchestrate.example/bpmn',
    rootElements: [process], diagrams: [m.create('bpmndi:BPMNDiagram', { id: 'Diagram_1', plane })] });
  const { xml } = await m.toXML(defs, { format: true });
  return xml;
}

// ---------- BPMN import ----------
export async function importBpmn(xml) {
  const m = bpmnModdle();
  const { rootElement: defs, warnings } = await m.fromXML(xml);
  const proc = defs.rootElements.find((r) => r.$type === 'bpmn:Process');
  const bounds = new Map();
  for (const d of defs.diagrams || []) for (const pe of d.plane?.planeElement || [])
    if (pe.bounds) bounds.set(pe.bpmnElement.id, pe.bounds);
  const kindOf = { 'bpmn:StartEvent': 'start', 'bpmn:EndEvent': 'end', 'bpmn:UserTask': 'userTask',
    'bpmn:ServiceTask': 'serviceTask', 'bpmn:ExclusiveGateway': 'gateway', 'bpmn:BoundaryEvent': 'boundary' };
  const nodes = [], edges = [];
  for (const el of proc.flowElements || []) {
    if (el.$type === 'bpmn:SequenceFlow') {
      edges.push({ id: el.id, source: el.sourceRef.id, target: el.targetRef.id, label: el.name || '',
        props: { condition: el.conditionExpression?.body || '' } });
      continue;
    }
    const kind = kindOf[el.$type]; if (!kind) continue;
    const b = bounds.get(el.id) || { x: 80 + nodes.length * 170, y: 180, width: KINDS[kind].w, height: KINDS[kind].h };
    const ref = el.extensionElements?.values?.find((v) => v.$type === 'sr:Reference');
    const timer = el.eventDefinitions?.[0]?.timeDuration?.body;
    nodes.push({ id: el.id, kind, x: b.x, y: b.y, w: b.width, h: b.height, label: el.name || '',
      parent: el.attachedToRef?.id,
      props: { assignee: el.assignee || '', formKey: ref?.formKey || el.formKey || '',
        slaKey: ref?.slaKey || '', serviceKey: ref?.serviceKey || '',
        delegateExpression: el.delegateExpression || '', timer: timer || '',
        cancelActivity: el.cancelActivity !== false } });
  }
  return { model: { nodes, edges }, warnings: warnings || [] };
}

// ---------- CMMN export ----------
export async function exportCmmn(model) {
  const m = cmmnModdle();
  const stage = model.nodes.find((n) => n.kind === 'stage');
  const human = model.nodes.find((n) => n.kind === 'humanTask');
  const listener = model.nodes.find((n) => n.kind === 'userEventListener');
  const sentryNode = model.nodes.find((n) => n.kind === 'sentry');
  const humanEl = m.create('cmmn:HumanTask', { id: human.id, name: human.label });
  const listenerEl = m.create('cmmn:UserEventListener', { id: listener.id, name: listener.label });
  const sentry = m.create('cmmn:Sentry', { id: sentryNode.id, onParts: [
    m.create('cmmn:PlanItemOnPart', { id: 'onPart_1',
      sourceRef: { id: `pi_${listener.id}` }, standardEvent: sentryNode.props.standardEvent || 'occur' }) ] });
  // planItemOnPart sourceRef must reference the plan item; fix after creating it below.
  const piHuman = m.create('cmmn:PlanItem', { id: `pi_${human.id}`, definitionRef: humanEl,
    entryCriteria: [m.create('cmmn:EntryCriterion', { id: 'entry_1', sentryRef: sentry })] });
  const piListener = m.create('cmmn:PlanItem', { id: `pi_${listener.id}`, definitionRef: listenerEl });
  sentry.onParts[0].sourceRef = piListener;
  const stageEl = m.create('cmmn:Stage', { id: stage.id, name: stage.label,
    planItems: [piHuman, piListener], planItemDefinitions: [humanEl, listenerEl], sentries: [sentry] });
  const plan = m.create('cmmn:Stage', { id: 'plan', name: 'Loan case plan',
    planItems: [m.create('cmmn:PlanItem', { id: `pi_${stage.id}`, definitionRef: stageEl })],
    planItemDefinitions: [stageEl] });
  const kase = m.create('cmmn:Case', { id: 'loanCase', name: 'Loan case', casePlanModel: plan });
  const refOf = { [stage.id]: stageEl, [human.id]: humanEl, [listener.id]: listenerEl, [sentryNode.id]: sentry };
  const diagram = m.create('cmmndi:CMMNDiagram', { id: 'Diagram_1', cmmnElementRef: plan,
    diagramElements: model.nodes.map((n) => { const s = size(n);
      return m.create('cmmndi:CMMNShape', { id: `shape_${n.id}`, cmmnElementRef: refOf[n.id],
        bounds: m.create('dc:Bounds', { x: n.x, y: n.y, width: s.w, height: s.h }) }); }) });
  const defs = m.create('cmmn:Definitions', { id: 'Defs_1', targetNamespace: 'http://orchestrate.example/cmmn',
    cases: [kase], CMMNDI: m.create('cmmndi:CMMNDI', { diagrams: [diagram] }) });
  return cmmnToXML(m, defs);
}

// ---------- CMMN import ----------
export async function importCmmn(xml) {
  const m = cmmnModdle();
  const { rootElement: defs, warnings } = await cmmnFromXML(m, xml);
  const plan = defs.cases[0].casePlanModel;
  const bounds = new Map();
  for (const d of defs.CMMNDI?.diagrams || []) for (const de of d.diagramElements || [])
    if (de.bounds) bounds.set(de.cmmnElementRef.id, de.bounds);
  const stageEl = plan.planItemDefinitions.find((d) => d.$type === 'cmmn:Stage');
  const nodes = [], edges = [];
  const push = (el, kind, parent) => {
    const b = bounds.get(el.id) || { x: 120 + nodes.length * 180, y: 200, width: KINDS[kind].w, height: KINDS[kind].h };
    nodes.push({ id: el.id, kind, x: b.x, y: b.y, w: b.width, h: b.height, label: el.name || '', parent,
      props: kind === 'sentry' ? { standardEvent: el.onParts?.[0]?.standardEvent || 'occur' } : {} });
  };
  push(stageEl, 'stage');
  for (const d of stageEl.planItemDefinitions || [])
    push(d, d.$type === 'cmmn:HumanTask' ? 'humanTask' : 'userEventListener', stageEl.id);
  for (const s of stageEl.sentries || []) push(s, 'sentry', stageEl.id);
  // rebuild visual edges from sentry semantics: listener -> sentry -> entry-criterion owner
  const piById = new Map((stageEl.planItems || []).map((p) => [p.id, p]));
  for (const s of stageEl.sentries || []) {
    const src = piById.get(s.onParts?.[0]?.sourceRef?.id);
    if (src) edges.push({ id: `a_${src.id}`, source: src.definitionRef.id, target: s.id, label: s.onParts[0].standardEvent || '', props: {} });
    const owner = (stageEl.planItems || []).find((p) => (p.entryCriteria || []).some((c) => c.sentryRef?.id === s.id));
    if (owner) edges.push({ id: `a_entry_${s.id}`, source: s.id, target: owner.definitionRef.id, label: 'entry', props: {} });
  }
  return { model: { nodes, edges }, warnings: warnings || [] };
}
