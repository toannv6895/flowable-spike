// Adapter xyflow graph <-> BPMN 2.0 XML qua bpmn-moddle (MIT, tách khỏi bpmn-js/watermark).
import BpmnModdle from 'bpmn-moddle';

export const SR_DESCRIPTOR = {
  name: 'Sr', uri: 'http://orchestrate.example/schema/sr', prefix: 'sr',
  xml: { tagAlias: 'lowerCase' }, associations: [], enumerations: [],
  types: [{ name: 'Reference', superClass: ['Element'], properties: [
    { name: 'formKey', isAttr: true, type: 'String' },
    { name: 'slaKey', isAttr: true, type: 'String' },
    { name: 'serviceKey', isAttr: true, type: 'String' } ] }]
};
export const FLOWABLE_DESCRIPTOR = {
  name: 'Flowable', uri: 'http://flowable.org/bpmn', prefix: 'flowable',
  xml: { tagAlias: 'lowerCase' }, associations: [], enumerations: [],
  types: [{ name: 'Assignable', extends: ['bpmn:UserTask'], properties: [
    { name: 'assignee', isAttr: true, type: 'String' } ] }]
};
export const newBpmnModdle = () => new BpmnModdle({ sr: SR_DESCRIPTOR, flowable: FLOWABLE_DESCRIPTOR });

export const BPMN_KINDS = {
  start:   { type: 'bpmn:StartEvent',       w: 36,  h: 36, label: 'Start' },
  end:     { type: 'bpmn:EndEvent',         w: 36,  h: 36, label: 'End' },
  userTask:{ type: 'bpmn:UserTask',         w: 150, h: 70, label: 'User task' },
  serviceTask:{ type: 'bpmn:ServiceTask',   w: 150, h: 70, label: 'Service task' },
  gateway: { type: 'bpmn:ExclusiveGateway', w: 56,  h: 56, label: 'Exclusive gateway' },
  boundary:{ type: 'bpmn:BoundaryEvent',    w: 36,  h: 36, label: 'Boundary timer' }
};
const KIND_BY_TYPE = Object.fromEntries(Object.entries(BPMN_KINDS).map(([k, v]) => [v.type, k]));

const absPos = (n, byId) => {
  let { x, y } = n.position, p = n.parentId && byId.get(n.parentId);
  while (p) { x += p.position.x; y += p.position.y; p = p.parentId && byId.get(p.parentId); }
  return { x: Math.round(x), y: Math.round(y) };
};

export async function exportBpmn(nodes, edges, processId = 'loanProcess') {
  const moddle = newBpmnModdle();
  const byId = new Map(nodes.map(n => [n.id, n]));
  const els = new Map();
  for (const n of nodes) {
    const d = n.data, el = moddle.create(BPMN_KINDS[d.kind].type, { id: n.id, name: d.label });
    if (d.kind === 'userTask') {
      if (d.assignee) el.assignee = d.assignee;
      if (d.formKey || d.slaKey) el.extensionElements = moddle.create('bpmn:ExtensionElements', {
        values: [moddle.create('sr:Reference', { formKey: d.formKey || undefined, slaKey: d.slaKey || undefined })] });
    }
    if (d.kind === 'serviceTask' && d.serviceKey) el.extensionElements = moddle.create('bpmn:ExtensionElements', {
      values: [moddle.create('sr:Reference', { serviceKey: d.serviceKey })] });
    if (d.kind === 'boundary') {
      el.cancelActivity = true;
      el.eventDefinitions = [moddle.create('bpmn:TimerEventDefinition', {
        timeDuration: moddle.create('bpmn:FormalExpression', { body: d.timer || 'PT4H' }) })];
    }
    els.set(n.id, el);
  }
  for (const n of nodes) if (n.data.kind === 'boundary')
    els.get(n.id).attachedToRef = els.get(n.data.attachedTo || n.parentId);

  const flows = edges.map(e => {
    const f = moddle.create('bpmn:SequenceFlow', {
      id: e.id, name: e.label || undefined,
      sourceRef: els.get(e.source), targetRef: els.get(e.target) });
    if (e.data?.condition) f.conditionExpression =
      moddle.create('bpmn:FormalExpression', { body: e.data.condition });
    const src = byId.get(e.source);
    if (src?.data.kind === 'gateway' && !e.data?.condition) els.get(e.source).default = f;
    return f;
  });
  // incoming/outgoing do moddle tự suy từ sourceRef/targetRef khi serialize? Không: phải set tay.
  for (const f of flows) {
    (f.sourceRef.outgoing ??= []).push(f);
    (f.targetRef.incoming ??= []).push(f);
  }

  const process = moddle.create('bpmn:Process', {
    id: processId, name: 'Loan process', isExecutable: true,
    flowElements: [...els.values(), ...flows] });

  const planeElement = nodes.map(n => {
    const p = absPos(n, byId), { w, h } = BPMN_KINDS[n.data.kind];
    return moddle.create('bpmndi:BPMNShape', { id: `${n.id}_di`, bpmnElement: els.get(n.id),
      bounds: moddle.create('dc:Bounds', { x: p.x, y: p.y, width: w, height: h }) });
  });
  for (const e of edges) {
    const s = byId.get(e.source), t = byId.get(e.target);
    const sp = absPos(s, byId), tp = absPos(t, byId);
    const sw = BPMN_KINDS[s.data.kind], tw = BPMN_KINDS[t.data.kind];
    planeElement.push(moddle.create('bpmndi:BPMNEdge', { id: `${e.id}_di`,
      bpmnElement: flows.find(f => f.id === e.id),
      waypoint: [moddle.create('dc:Point', { x: sp.x + sw.w, y: sp.y + sw.h / 2 }),
                 moddle.create('dc:Point', { x: tp.x, y: tp.y + tw.h / 2 })] }));
  }
  const definitions = moddle.create('bpmn:Definitions', {
    id: 'Definitions_1', targetNamespace: 'http://orchestrate.example/bpmn',
    rootElements: [process],
    diagrams: [moddle.create('bpmndi:BPMNDiagram', { id: 'BPMNDiagram_1',
      plane: moddle.create('bpmndi:BPMNPlane', { id: 'BPMNPlane_1', bpmnElement: process, planeElement }) })] });
  const { xml } = await moddle.toXML(definitions, { format: true });
  return xml;
}

export async function importBpmn(xml) {
  const moddle = newBpmnModdle();
  const { rootElement: defs, warnings } = await moddle.fromXML(xml);
  const process = defs.rootElements.find(e => e.$type === 'bpmn:Process');
  if (!process) throw new Error('Không thấy bpmn:Process');
  const shapes = new Map();
  for (const d of defs.diagrams || []) for (const pe of d.plane?.planeElement || [])
    if (pe.$type === 'bpmndi:BPMNShape') shapes.set(pe.bpmnElement.id, pe.bounds);

  const nodes = [], edges = [], pos = new Map();
  for (const el of process.flowElements || []) {
    if (el.$type === 'bpmn:SequenceFlow') {
      edges.push({ id: el.id, source: el.sourceRef.id, target: el.targetRef.id,
        label: el.name || undefined, data: { condition: el.conditionExpression?.body || '' } });
      continue;
    }
    const kind = KIND_BY_TYPE[el.$type];
    if (!kind) continue;
    const b = shapes.get(el.id) || { x: 80 + nodes.length * 170, y: 160 };
    pos.set(el.id, { x: b.x, y: b.y });
    const ref = el.extensionElements?.values?.find(v => v.$type === 'sr:Reference');
    const data = { kind, label: el.name || BPMN_KINDS[kind].label,
      assignee: el.assignee || '', formKey: ref?.formKey || '', slaKey: ref?.slaKey || '',
      serviceKey: ref?.serviceKey || '',
      timer: el.eventDefinitions?.[0]?.timeDuration?.body || 'PT4H',
      attachedTo: el.attachedToRef?.id || '' };
    nodes.push({ id: el.id, type: 'bpmn', position: { x: b.x, y: b.y }, data,
      style: { width: BPMN_KINDS[kind].w, height: BPMN_KINDS[kind].h } });
  }
  // Boundary -> node con của task (xyflow parentId) để kéo task thì boundary đi theo.
  for (const n of nodes) if (n.data.kind === 'boundary' && n.data.attachedTo && pos.has(n.data.attachedTo)) {
    const p = pos.get(n.data.attachedTo);
    n.parentId = n.data.attachedTo;
    n.position = { x: n.position.x - p.x, y: n.position.y - p.y };
  }
  // Node con phải đứng sau node cha trong mảng xyflow.
  nodes.sort((a, b) => (a.parentId ? 1 : 0) - (b.parentId ? 1 : 0));
  return { nodes, edges, processId: process.id, warnings: warnings || [] };
}

export async function validateBpmn(xml) {
  const { warnings } = await newBpmnModdle().fromXML(xml);
  return warnings || [];
}
