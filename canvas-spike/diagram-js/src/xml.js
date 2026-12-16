// Graph <-> XML via bpmn-moddle / cmmn-moddle (both MIT, no watermark).
import { BpmnModdle } from 'bpmn-moddle';
import CmmnModdle from './cmmnModdle.js';
import { SR_MODDLE, FLOWABLE_BPMN_MODDLE, FLOWABLE_CMMN_MODDLE, BPMN_TYPES, CMMN_TYPES } from './model.js';

const bpmnModdle = () => new BpmnModdle({ sr: SR_MODDLE, flowable: FLOWABLE_BPMN_MODDLE });
const cmmnModdle = () => new CmmnModdle({ flowable: FLOWABLE_CMMN_MODDLE });

const mid = (s) => ({ x: s.x + (s.width || 0) / 2, y: s.y + (s.height || 0) / 2 });
function waypoints(a, b) {
  const p = mid(a), q = mid(b);
  return [{ x: a.x + a.width, y: p.y }, { x: b.x, y: q.y }];
}
const ext = (m, values) => m.create('bpmn:ExtensionElements', { values });

// ---------------- BPMN export ----------------
export async function toBpmnXml(graph) {
  const m = bpmnModdle();
  const byId = {};
  const flowElements = [];

  for (const s of graph.shapes) {
    const p = s.props || {};
    let el;
    switch (s.type) {
      case 'startEvent': el = m.create('bpmn:StartEvent', { id: s.id, name: p.name }); break;
      case 'endEvent': el = m.create('bpmn:EndEvent', { id: s.id, name: p.name }); break;
      case 'exclusiveGateway': el = m.create('bpmn:ExclusiveGateway', { id: s.id, name: p.name }); break;
      case 'userTask':
        el = m.create('bpmn:UserTask', { id: s.id, name: p.name, assignee: p.assignee || undefined });
        if (p.formKey || p.slaKey) {
          el.extensionElements = ext(m, [m.create('sr:Reference', { formKey: p.formKey, slaKey: p.slaKey })]);
        }
        break;
      case 'serviceTask':
        el = m.create('bpmn:ServiceTask', {
          id: s.id, name: p.name, delegateExpression: '${serviceRegistryTask}'
        });
        if (p.srKey) el.extensionElements = ext(m, [m.create('sr:Reference', { key: p.srKey })]);
        break;
      case 'boundaryEvent':
        el = m.create('bpmn:BoundaryEvent', {
          id: s.id, name: p.name, cancelActivity: true,
          eventDefinitions: [m.create('bpmn:TimerEventDefinition', {
            id: s.id + '_timer',
            timeDuration: m.create('bpmn:FormalExpression', { body: p.timer || 'PT4H' })
          })]
        });
        break;
      default: continue;
    }
    el.incoming = []; el.outgoing = [];
    byId[s.id] = el;
    flowElements.push(el);
  }
  // attachedToRef needs the host object
  for (const s of graph.shapes) {
    if (s.type === 'boundaryEvent' && s.host && byId[s.host]) byId[s.id].attachedToRef = byId[s.host];
  }

  const shapeById = Object.fromEntries(graph.shapes.map(s => [s.id, s]));
  const edges = [];
  for (const c of graph.connections) {
    const src = byId[c.source], tgt = byId[c.target];
    if (!src || !tgt) continue;
    const flow = m.create('bpmn:SequenceFlow', {
      id: c.id, name: (c.props || {}).name || undefined, sourceRef: src, targetRef: tgt
    });
    if ((c.props || {}).condition) {
      flow.conditionExpression = m.create('bpmn:FormalExpression', { body: c.props.condition });
    }
    src.outgoing.push(flow); tgt.incoming.push(flow);
    flowElements.push(flow);
    edges.push(m.create('bpmndi:BPMNEdge', {
      id: c.id + '_di', bpmnElement: flow,
      waypoint: waypoints(shapeById[c.source], shapeById[c.target])
        .map(w => m.create('dc:Point', w))
    }));
  }

  const process = m.create('bpmn:Process', { id: 'loanProcess', isExecutable: true, flowElements });
  const plane = m.create('bpmndi:BPMNPlane', {
    id: 'Plane_1', bpmnElement: process,
    planeElement: [
      ...graph.shapes.filter(s => byId[s.id]).map(s => m.create('bpmndi:BPMNShape', {
        id: s.id + '_di', bpmnElement: byId[s.id],
        bounds: m.create('dc:Bounds', { x: s.x, y: s.y, width: s.width, height: s.height })
      })),
      ...edges
    ]
  });
  const defs = m.create('bpmn:Definitions', {
    id: 'Definitions_1', targetNamespace: 'http://orchestrate.example/bpmn',
    rootElements: [process],
    diagrams: [m.create('bpmndi:BPMNDiagram', { id: 'Diagram_1', plane })]
  });
  const { xml } = await m.toXML(defs, { format: true });
  return xml;
}

// ---------------- BPMN import ----------------
export async function fromBpmnXml(xml) {
  const m = bpmnModdle();
  const { rootElement: defs } = await m.fromXML(xml);
  const process = (defs.rootElements || []).find(e => e.$type === 'bpmn:Process');
  const di = {};
  const plane = defs.diagrams && defs.diagrams[0] && defs.diagrams[0].plane;
  for (const pe of (plane && plane.planeElement) || []) {
    if (pe.bounds && pe.bpmnElement) di[pe.bpmnElement.id] = pe.bounds;
  }
  const typeMap = {
    'bpmn:StartEvent': 'startEvent', 'bpmn:EndEvent': 'endEvent',
    'bpmn:UserTask': 'userTask', 'bpmn:ServiceTask': 'serviceTask',
    'bpmn:ExclusiveGateway': 'exclusiveGateway', 'bpmn:BoundaryEvent': 'boundaryEvent'
  };
  const shapes = [], connections = [];
  for (const el of process.flowElements || []) {
    if (el.$type === 'bpmn:SequenceFlow') {
      connections.push({
        id: el.id, type: 'sequenceFlow', source: el.sourceRef.id, target: el.targetRef.id,
        props: { name: el.name || '', condition: el.conditionExpression ? el.conditionExpression.body : '' }
      });
      continue;
    }
    const type = typeMap[el.$type];
    if (!type) continue;
    const b = di[el.id] || { x: 100, y: 100, width: BPMN_TYPES[type].w, height: BPMN_TYPES[type].h };
    const props = { name: el.name || '' };
    const sr = el.extensionElements && (el.extensionElements.values || [])
      .find(v => v.$type === 'sr:Reference');
    if (type === 'userTask') {
      props.assignee = el.assignee || '';
      props.formKey = sr ? sr.formKey || '' : '';
      props.slaKey = sr ? sr.slaKey || '' : '';
    }
    if (type === 'serviceTask') props.srKey = sr ? sr.key || '' : '';
    if (type === 'boundaryEvent') {
      const td = (el.eventDefinitions || [])[0];
      props.timer = td && td.timeDuration ? td.timeDuration.body : '';
    }
    shapes.push({
      id: el.id, type, x: b.x, y: b.y, width: b.width, height: b.height, props,
      host: el.attachedToRef ? el.attachedToRef.id : undefined
    });
  }
  return { shapes, connections };
}

// ---------------- CMMN export ----------------
export async function toCmmnXml(graph) {
  const m = cmmnModdle();
  const shapeById = Object.fromEntries(graph.shapes.map(s => [s.id, s]));
  const stages = graph.shapes.filter(s => s.type === 'stage');
  const items = graph.shapes.filter(s => s.type !== 'stage' && s.type !== 'sentry');
  const sentries = graph.shapes.filter(s => s.type === 'sentry');

  // sentry -> target plan item (entryCriteria), listener -> sentry (onPart)
  const entryOf = {};   // sentryId -> target shape id
  const onPartOf = {};  // sentryId -> source shape id
  for (const c of graph.connections) {
    if (c.type === 'entryCriteria') entryOf[c.source] = c.target;
    if (c.type === 'onPart') onPartOf[c.target] = c.source;
  }

  const defOf = {};   // shape id -> definition element
  const planItemOf = {};
  const mkItem = (s) => {
    const p = s.props || {};
    let def;
    if (s.type === 'stage') def = m.create('cmmn:Stage', { id: s.id, name: p.name });
    else if (s.type === 'humanTask') def = m.create('cmmn:HumanTask', { id: s.id, name: p.name, assignee: p.assignee || undefined });
    else if (s.type === 'userEventListener') def = m.create('cmmn:UserEventListener', { id: s.id, name: p.name });
    else return null;
    defOf[s.id] = def;
    const pi = m.create('cmmn:PlanItem', { id: 'pi_' + s.id, definitionRef: def });
    planItemOf[s.id] = pi;
    return pi;
  };
  stages.forEach(mkItem);
  items.forEach(mkItem);

  // sentries live inside their parent stage (or plan model)
  const sentryOf = {};
  for (const s of sentries) {
    const srcId = onPartOf[s.id];
    const sentry = m.create('cmmn:Sentry', { id: s.id });
    if (srcId && planItemOf[srcId]) {
      sentry.onParts = [m.create('cmmn:PlanItemOnPart', {
        id: s.id + '_onPart', sourceRef: planItemOf[srcId],
        standardEvent: (s.props || {}).standardEvent || 'occur'
      })];
    }
    sentryOf[s.id] = sentry;
    const targetId = entryOf[s.id];
    if (targetId && planItemOf[targetId]) {
      planItemOf[targetId].entryCriteria = [m.create('cmmn:EntryCriterion', {
        id: s.id + '_entry', sentryRef: sentry
      })];
    }
  }

  // nest children into stage / plan model
  const planModel = m.create('cmmn:Stage', { id: 'plan', name: 'Loan case' });
  const containerOf = (s) => (s.parent && defOf[s.parent]) || planModel;
  for (const s of [...stages, ...items]) {
    const parent = s.type === 'stage' ? planModel : containerOf(s);
    (parent.planItems = parent.planItems || []).push(planItemOf[s.id]);
    const defParent = s.type === 'stage' ? planModel : containerOf(s);
    (defParent.planItemDefinitions = defParent.planItemDefinitions || []).push(defOf[s.id]);
  }
  for (const s of sentries) {
    const parent = containerOf(s);
    (parent.sentries = parent.sentries || []).push(sentryOf[s.id]);
  }

  const caseEl = m.create('cmmn:Case', { id: 'loanCase', casePlanModel: planModel });
  const diShapes = graph.shapes.map(s => m.create('cmmndi:CMMNShape', {
    id: s.id + '_di',
    cmmnElementRef: defOf[s.id] || sentryOf[s.id],
    bounds: m.create('dc:Bounds', { x: s.x, y: s.y, width: s.width, height: s.height }),
    // Flowable's CMMN XSD requires a CMMNLabel child in every CMMNShape
    label: m.create('cmmndi:CMMNLabel', {
      bounds: m.create('dc:Bounds', { x: s.x, y: s.y, width: s.width, height: 14 })
    })
  }));
  const defs = m.create('cmmn:Definitions', {
    id: 'Definitions_1', targetNamespace: 'http://orchestrate.example/cmmn',
    cases: [caseEl],
    CMMNDI: m.create('cmmndi:CMMNDI', {
      diagrams: [m.create('cmmndi:CMMNDiagram', {
        id: 'Diagram_1', cmmnElementRef: planModel, diagramElements: diShapes
      })]
    })
  });
  const { xml } = await m.toXML(defs, { format: true });
  return xml;
}

// ---------------- CMMN import ----------------
export async function fromCmmnXml(xml) {
  const m = cmmnModdle();
  const { rootElement: defs } = await m.fromXML(xml);
  const caseEl = (defs.cases || [])[0];
  const plan = caseEl.casePlanModel;
  const di = {};
  const diagram = defs.CMMNDI && defs.CMMNDI.diagrams && defs.CMMNDI.diagrams[0];
  for (const pe of (diagram && diagram.diagramElements) || []) {
    if (pe.bounds && pe.cmmnElementRef) di[pe.cmmnElementRef.id] = pe.bounds;
  }
  const shapes = [], connections = [];
  const typeMap = {
    'cmmn:Stage': 'stage', 'cmmn:HumanTask': 'humanTask',
    'cmmn:UserEventListener': 'userEventListener'
  };
  const walk = (frag, parentId) => {
    const defsHere = frag.planItemDefinitions || [];
    for (const def of defsHere) {
      const type = typeMap[def.$type];
      const b = di[def.id] || { x: 100, y: 100, width: CMMN_TYPES[type].w, height: CMMN_TYPES[type].h };
      shapes.push({
        id: def.id, type, x: b.x, y: b.y, width: b.width, height: b.height,
        parent: parentId,
        props: { name: def.name || '', assignee: def.assignee || '' }
      });
      if (def.$type === 'cmmn:Stage') walk(def, def.id);
    }
    for (const sentry of frag.sentries || []) {
      const b = di[sentry.id] || { x: 300, y: 200, width: 28, height: 28 };
      const onPart = (sentry.onParts || [])[0];
      shapes.push({
        id: sentry.id, type: 'sentry', x: b.x, y: b.y, width: b.width, height: b.height,
        parent: parentId,
        props: { name: 'entry', standardEvent: onPart ? onPart.standardEvent : 'occur' }
      });
      if (onPart && onPart.sourceRef && onPart.sourceRef.definitionRef) {
        connections.push({
          id: sentry.id + '_on', type: 'onPart',
          source: onPart.sourceRef.definitionRef.id, target: sentry.id, props: {}
        });
      }
    }
    for (const pi of frag.planItems || []) {
      for (const ec of pi.entryCriteria || []) {
        if (ec.sentryRef && pi.definitionRef) {
          connections.push({
            id: ec.id + '_c', type: 'entryCriteria',
            source: ec.sentryRef.id, target: pi.definitionRef.id, props: {}
          });
        }
      }
      if (pi.definitionRef && pi.definitionRef.$type === 'cmmn:Stage') {
        // entry criteria of nested items handled in walk(stage) via its planItems
      }
    }
  };
  walk(plan, undefined);
  return { shapes, connections };
}
