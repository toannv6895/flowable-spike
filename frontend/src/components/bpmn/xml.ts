// Graph <-> BPMN XML qua bpmn-moddle (MIT, không watermark), kèm DI và
// extension sr:reference. Adapt từ spike diagram-js xml.js, mở rộng
// parallel gateway, boundary error, event/data reference; process id = key.
import { BpmnModdle, ModdleElement } from 'bpmn-moddle';
import {
  BPMN_NODE_TYPES, BpmnGraph, BpmnNode, BpmnNodeProps, BpmnNodeType,
  FLOWABLE_BPMN_MODDLE, SR_MODDLE, isBoundary,
} from './model';

type El = ModdleElement & Record<string, any>; // eslint-disable-line @typescript-eslint/no-explicit-any

const bpmnModdle = () => new BpmnModdle({
  sr: SR_MODDLE, flowable: FLOWABLE_BPMN_MODDLE,
}) as unknown as {
  create: (type: string, attrs?: Record<string, unknown>) => El;
  toXML: (el: El, options?: { format?: boolean }) => Promise<{ xml: string }>;
  fromXML: (xml: string) => Promise<{ rootElement: El }>;
};

function referenceAttrs(node: BpmnNode): Record<string, string> {
  const p = node.props;
  const attrs: Record<string, string> = {};
  if (p.serviceKey) {
    attrs.key = p.serviceKey;
    attrs.serviceKey = p.serviceKey;
  }
  if (p.operationKey) attrs.operationKey = p.operationKey;
  if (p.formKey) attrs.formKey = p.formKey;
  if (p.slaKey) attrs.slaKey = p.slaKey;
  if (p.eventKey) attrs.eventKey = p.eventKey;
  if (p.dataObjectKey) attrs.dataObjectKey = p.dataObjectKey;
  return attrs;
}

/** Sinh BPMN 2.0 XML deploy được; process id = key của model. */
export async function bpmnGraphToXml(
  graph: BpmnGraph, key: string, name: string,
): Promise<string> {
  const m = bpmnModdle();
  const byId: Record<string, El> = {};
  const flowElements: El[] = [];
  const errorElements: El[] = [];

  for (const node of graph.nodes) {
    const p = node.props;
    let el: El;
    switch (node.type) {
      case 'startEvent':
        el = m.create('bpmn:StartEvent', { id: node.id, name: node.label });
        break;
      case 'endEvent':
        el = m.create('bpmn:EndEvent', { id: node.id, name: node.label });
        break;
      case 'exclusiveGateway':
        el = m.create('bpmn:ExclusiveGateway', { id: node.id, name: node.label });
        break;
      case 'parallelGateway':
        el = m.create('bpmn:ParallelGateway', { id: node.id, name: node.label });
        break;
      case 'userTask':
        el = m.create('bpmn:UserTask', {
          id: node.id, name: node.label, assignee: p.assignee || undefined,
        });
        break;
      case 'serviceTask':
        el = m.create('bpmn:ServiceTask', {
          id: node.id, name: node.label,
          delegateExpression: '${serviceRegistryTask}',
        });
        break;
      case 'boundaryTimer':
        el = m.create('bpmn:BoundaryEvent', {
          id: node.id, name: node.label, cancelActivity: true,
          eventDefinitions: [m.create('bpmn:TimerEventDefinition', {
            id: `${node.id}_timer`,
            timeDuration: m.create('bpmn:FormalExpression', {
              body: p.timerDuration || 'PT4H',
            }),
          })],
        });
        break;
      case 'boundaryError': {
        const error = m.create('bpmn:Error', {
          id: `${node.id}_error`,
          name: p.errorCode || node.label,
          errorCode: p.errorCode || undefined,
        });
        errorElements.push(error);
        el = m.create('bpmn:BoundaryEvent', {
          id: node.id, name: node.label, cancelActivity: true,
          eventDefinitions: [m.create('bpmn:ErrorEventDefinition', {
            id: `${node.id}_errorDef`, errorRef: error,
          })],
        });
        break;
      }
      default:
        continue;
    }
    const ref = referenceAttrs(node);
    if (Object.keys(ref).length > 0) {
      el.extensionElements = m.create('bpmn:ExtensionElements', {
        values: [m.create('sr:Reference', ref)],
      });
    }
    el.incoming = [];
    el.outgoing = [];
    byId[node.id] = el;
    flowElements.push(el);
  }
  // attachedToRef cần object host, gắn sau khi mọi node đã tạo.
  for (const node of graph.nodes) {
    if (isBoundary(node.type) && node.props.hostId && byId[node.props.hostId]) {
      byId[node.id].attachedToRef = byId[node.props.hostId];
    }
  }

  const nodeById = Object.fromEntries(graph.nodes.map((n) => [n.id, n]));
  const diEdges: El[] = [];
  for (const edge of graph.edges) {
    const source = byId[edge.source];
    const target = byId[edge.target];
    if (!source || !target) continue;
    const flow = m.create('bpmn:SequenceFlow', {
      id: edge.id, name: edge.label || undefined,
      sourceRef: source, targetRef: target,
    });
    if (edge.condition) {
      flow.conditionExpression = m.create('bpmn:FormalExpression', {
        body: edge.condition,
      });
    }
    source.outgoing.push(flow);
    target.incoming.push(flow);
    flowElements.push(flow);
    const a = nodeById[edge.source];
    const b = nodeById[edge.target];
    const aSize = BPMN_NODE_TYPES[a.type];
    const bSize = BPMN_NODE_TYPES[b.type];
    diEdges.push(m.create('bpmndi:BPMNEdge', {
      id: `${edge.id}_di`, bpmnElement: flow,
      waypoint: [
        m.create('dc:Point', { x: a.x + aSize.w, y: a.y + aSize.h / 2 }),
        m.create('dc:Point', { x: b.x, y: b.y + bSize.h / 2 }),
      ],
    }));
  }

  const process = m.create('bpmn:Process', {
    id: key, name: name || key, isExecutable: true, flowElements,
  });
  const plane = m.create('bpmndi:BPMNPlane', {
    id: 'Plane_1', bpmnElement: process,
    planeElement: [
      ...graph.nodes.filter((n) => byId[n.id]).map((n) => m.create(
        'bpmndi:BPMNShape', {
          id: `${n.id}_di`, bpmnElement: byId[n.id],
          bounds: m.create('dc:Bounds', {
            x: n.x, y: n.y,
            width: BPMN_NODE_TYPES[n.type].w,
            height: BPMN_NODE_TYPES[n.type].h,
          }),
        },
      )),
      ...diEdges,
    ],
  });
  const definitions = m.create('bpmn:Definitions', {
    id: `Definitions_${key}`,
    targetNamespace: 'http://orchestrate.example/bpmn',
    rootElements: [process, ...errorElements],
    diagrams: [m.create('bpmndi:BPMNDiagram', { id: 'Diagram_1', plane })],
  });
  const { xml } = await m.toXML(definitions, { format: true });
  return xml;
}

const XML_TYPE_MAP: Record<string, BpmnNodeType> = {
  'bpmn:StartEvent': 'startEvent',
  'bpmn:EndEvent': 'endEvent',
  'bpmn:UserTask': 'userTask',
  'bpmn:ServiceTask': 'serviceTask',
  'bpmn:ExclusiveGateway': 'exclusiveGateway',
  'bpmn:ParallelGateway': 'parallelGateway',
};

/** Đọc BPMN XML (import / definition chỉ có xml) về graph editor. */
export async function bpmnXmlToGraph(xml: string): Promise<BpmnGraph> {
  const m = bpmnModdle();
  const { rootElement: definitions } = await m.fromXML(xml);
  const process = (definitions.rootElements || [])
    .find((el: El) => el.$type === 'bpmn:Process');
  if (!process) throw new Error('XML không có bpmn:Process.');
  const di: Record<string, El> = {};
  const plane = definitions.diagrams?.[0]?.plane;
  for (const planeElement of plane?.planeElement || []) {
    if (planeElement.bounds && planeElement.bpmnElement) {
      di[planeElement.bpmnElement.id] = planeElement.bounds;
    }
  }

  const graph: BpmnGraph = { nodes: [], edges: [] };
  let fallbackX = 90;
  for (const el of process.flowElements || []) {
    if (el.$type === 'bpmn:SequenceFlow') {
      graph.edges.push({
        id: el.id,
        source: el.sourceRef.id,
        target: el.targetRef.id,
        label: el.name || undefined,
        condition: el.conditionExpression?.body || undefined,
      });
      continue;
    }
    let type = XML_TYPE_MAP[el.$type];
    const eventDefinition = (el.eventDefinitions || [])[0];
    if (el.$type === 'bpmn:BoundaryEvent') {
      type = eventDefinition?.$type === 'bpmn:ErrorEventDefinition'
        ? 'boundaryError' : 'boundaryTimer';
    }
    if (!type) continue;
    const bounds = di[el.id] || { x: fallbackX, y: 160 };
    fallbackX += 170;
    const props: BpmnNodeProps = {};
    const reference = el.extensionElements?.values
      ?.find((value: El) => value.$type === 'sr:Reference');
    if (reference) {
      props.serviceKey = reference.serviceKey || reference.key || undefined;
      props.operationKey = reference.operationKey || undefined;
      props.formKey = reference.formKey || undefined;
      props.slaKey = reference.slaKey || undefined;
      props.eventKey = reference.eventKey || undefined;
      props.dataObjectKey = reference.dataObjectKey || undefined;
    }
    if (type === 'userTask') props.assignee = el.assignee || undefined;
    if (type === 'boundaryTimer') {
      props.timerDuration = eventDefinition?.timeDuration?.body || undefined;
    }
    if (type === 'boundaryError') {
      props.errorCode = eventDefinition?.errorRef?.errorCode || undefined;
    }
    if (isBoundary(type) && el.attachedToRef) props.hostId = el.attachedToRef.id;
    graph.nodes.push({
      id: el.id, type, label: el.name || BPMN_NODE_TYPES[type].label,
      x: Math.round(bounds.x), y: Math.round(bounds.y), props,
    });
  }
  // Bỏ edge trỏ tới node không import được (type ngoài phạm vi đợt đầu).
  const ids = new Set(graph.nodes.map((n) => n.id));
  graph.edges = graph.edges.filter(
    (edge) => ids.has(edge.source) && ids.has(edge.target),
  );
  return graph;
}

/** Kiểm tra nhanh phía client trước khi gọi validate backend. */
export function bpmnLocalProblems(graph: BpmnGraph): string[] {
  const problems: string[] = [];
  const starts = graph.nodes.filter((n) => n.type === 'startEvent');
  const ends = graph.nodes.filter((n) => n.type === 'endEvent');
  if (starts.length === 0) problems.push('Chưa có start event.');
  if (starts.length > 1) problems.push('Có nhiều hơn một start event.');
  if (ends.length === 0) problems.push('Chưa có end event.');
  const connected = new Set<string>();
  graph.edges.forEach((edge) => {
    connected.add(edge.source);
    connected.add(edge.target);
  });
  for (const node of graph.nodes) {
    if (isBoundary(node.type) && !node.props.hostId) {
      problems.push(`Boundary "${node.label}" chưa gắn vào task nào.`);
    }
    if (!connected.has(node.id) && graph.nodes.length > 1) {
      problems.push(`Node "${node.label}" chưa nối sequence flow.`);
    }
  }
  return problems;
}
