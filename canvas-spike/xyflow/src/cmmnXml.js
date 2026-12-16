// Adapter xyflow graph <-> CMMN 1.1 XML qua cmmn-moddle (MIT).
// Model tối thiểu: stage (container) chứa human task + user event listener;
// edge listener -> humanTask = sentry (onPart standardEvent=occur) + entry criterion trên human task.
import CmmnModdle from 'cmmn-moddle';
import { SR_DESCRIPTOR } from './bpmnXml.js';

export const newCmmnModdle = () => new CmmnModdle({ sr: SR_DESCRIPTOR });
// cmmn-moddle 5.0.0 dùng callback API cũ (toXML/fromXML không trả Promise như bpmn-moddle 9).
const toXML = (m, defs) => new Promise((res, rej) =>
  m.toXML(defs, { format: true }, (err, xml) => err ? rej(err) : res(xml)));
const fromXML = (m, xml) => new Promise((res, rej) =>
  m.fromXML(xml, (err, rootElement, context) =>
    err ? rej(err) : res({ rootElement, warnings: context?.warnings || [] })));

export const CMMN_KINDS = {
  stage:       { type: 'cmmn:Stage',             w: 560, h: 330, label: 'Stage' },
  humanTask:   { type: 'cmmn:HumanTask',         w: 160, h: 76,  label: 'Human task' },
  userEvent:   { type: 'cmmn:UserEventListener', w: 120, h: 76,  label: 'User event listener' }
};

export async function exportCmmn(nodes, edges, caseId = 'loanCase') {
  const moddle = newCmmnModdle();
  const byId = new Map(nodes.map(n => [n.id, n]));
  const stageNode = nodes.find(n => n.data.kind === 'stage');
  if (!stageNode) throw new Error('CMMN cần ít nhất một stage');
  const children = nodes.filter(n => n.parentId === stageNode.id);

  const defs = new Map(), items = new Map();
  for (const n of [stageNode, ...children]) {
    const d = n.data;
    const def = moddle.create(CMMN_KINDS[d.kind].type, { id: `${n.id}Def`, name: d.label });
    if (d.kind === 'humanTask' && (d.formKey || d.slaKey))
      def.extensionElements = moddle.create('cmmn:ExtensionElements', {
        values: [moddle.create('sr:Reference', { formKey: d.formKey || undefined, slaKey: d.slaKey || undefined })] });
    defs.set(n.id, def);
    items.set(n.id, moddle.create('cmmn:PlanItem', { id: n.id, name: d.label, definitionRef: def }));
  }

  const sentries = [];
  for (const e of edges) {
    const sentry = moddle.create('cmmn:Sentry', { id: e.id, name: e.label || 'entrySentry',
      onParts: [moddle.create('cmmn:PlanItemOnPart', { id: `${e.id}_onPart`,
        sourceRef: items.get(e.source), standardEvent: e.data?.standardEvent || 'occur' })] });
    sentries.push(sentry);
    const target = items.get(e.target);
    (target.entryCriteria ??= []).push(moddle.create('cmmn:EntryCriterion',
      { id: `${e.id}_entry`, sentryRef: sentry }));
  }

  const stageDef = defs.get(stageNode.id);
  stageDef.planItemDefinitions = children.map(n => defs.get(n.id));
  stageDef.planItems = children.map(n => items.get(n.id));
  stageDef.sentries = sentries;

  const casePlanModel = moddle.create('cmmn:Stage', { id: 'casePlanModel', name: 'Case plan',
    planItemDefinitions: [stageDef], planItems: [items.get(stageNode.id)] });
  const cmmnCase = moddle.create('cmmn:Case', { id: caseId, name: 'Loan case', casePlanModel });

  const abs = n => n.parentId
    ? { x: Math.round(byId.get(n.parentId).position.x + n.position.x),
        y: Math.round(byId.get(n.parentId).position.y + n.position.y) }
    : { x: Math.round(n.position.x), y: Math.round(n.position.y) };
  const diagramElements = nodes.map(n => {
    const p = abs(n), k = CMMN_KINDS[n.data.kind];
    return moddle.create('cmmndi:CMMNShape', { id: `${n.id}_di`, cmmnElementRef: items.get(n.id),
      bounds: moddle.create('dc:Bounds', { x: p.x, y: p.y,
        width: n.style?.width || k.w, height: n.style?.height || k.h }) });
  });
  for (const e of edges) {
    const s = byId.get(e.source), t = byId.get(e.target), sp = abs(s), tp = abs(t);
    diagramElements.push(moddle.create('cmmndi:CMMNEdge', { id: `${e.id}_di`,
      cmmnElementRef: sentries.find(x => x.id === e.id),
      sourceCMMNElementRef: items.get(e.source), targetCMMNElementRef: items.get(e.target),
      waypoint: [moddle.create('dc:Point', { x: sp.x, y: sp.y + 38 }),
                 moddle.create('dc:Point', { x: tp.x + 160, y: tp.y + 38 })] }));
  }

  const definitions = moddle.create('cmmn:Definitions', {
    id: 'Definitions_1', targetNamespace: 'http://orchestrate.example/cmmn',
    cases: [cmmnCase],
    CMMNDI: moddle.create('cmmndi:CMMNDI', { diagrams: [
      moddle.create('cmmndi:CMMNDiagram', { id: 'CMMNDiagram_1',
        cmmnElementRef: cmmnCase, diagramElements }) ] }) });
  return toXML(moddle, definitions);
}

export async function importCmmn(xml) {
  const moddle = newCmmnModdle();
  const { rootElement: defs, warnings } = await fromXML(moddle, xml);
  const cmmnCase = defs.cases?.[0];
  if (!cmmnCase) throw new Error('Không thấy cmmn:Case');
  const shapes = new Map();
  for (const d of defs.CMMNDI?.diagrams || []) for (const el of d.diagramElements || [])
    if (el.$type === 'cmmndi:CMMNShape') shapes.set(el.cmmnElementRef.id, el.bounds);

  const nodes = [], edges = [];
  const kindOf = def => Object.entries(CMMN_KINDS).find(([, v]) => v.type === def.$type)?.[0];
  const walkStage = (stageDef, parentNodeId) => {
    for (const item of stageDef.planItems || []) {
      const def = item.definitionRef, kind = kindOf(def);
      if (!kind) continue;
      const b = shapes.get(item.id) || { x: 100, y: 100, width: CMMN_KINDS[kind].w, height: CMMN_KINDS[kind].h };
      const ref = def.extensionElements?.values?.find(v => v.$type === 'sr:Reference');
      const node = { id: item.id, type: 'cmmn', position: { x: b.x, y: b.y },
        style: { width: b.width, height: b.height },
        data: { kind, label: item.name || def.name || CMMN_KINDS[kind].label,
          formKey: ref?.formKey || '', slaKey: ref?.slaKey || '' } };
      if (parentNodeId) {
        node.parentId = parentNodeId;
        const pb = shapes.get(parentNodeId);
        if (pb) node.position = { x: b.x - pb.x, y: b.y - pb.y };
      }
      nodes.push(node);
      if (kind === 'stage') walkStage(def, item.id);
    }
    for (const sentry of stageDef.sentries || []) {
      const onPart = sentry.onParts?.[0];
      const targetItem = (stageDef.planItems || []).find(i =>
        (i.entryCriteria || []).some(c => c.sentryRef?.id === sentry.id));
      if (onPart?.sourceRef && targetItem) edges.push({ id: sentry.id,
        source: onPart.sourceRef.id, target: targetItem.id, label: sentry.name,
        data: { standardEvent: onPart.standardEvent || 'occur' } });
    }
  };
  walkStage(cmmnCase.casePlanModel, null);
  nodes.sort((a, b) => (a.parentId ? 1 : 0) - (b.parentId ? 1 : 0));
  return { nodes, edges, caseId: cmmnCase.id, warnings: warnings || [] };
}

export async function validateCmmn(xml) {
  const { warnings } = await fromXML(newCmmnModdle(), xml);
  return warnings || [];
}
