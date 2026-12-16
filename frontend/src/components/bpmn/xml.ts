// Graph <-> BPMN XML qua bpmn-moddle (MIT, không watermark), kèm DI và
// extension sr:reference. Hỗ trợ subprocess lồng nhau, pool/lane +
// message flow (collaboration), message event, script/DMN task, call
// activity. Graph JSON là schema của mình; XML là bản deploy cho engine.
import { BpmnModdle, ModdleElement } from 'bpmn-moddle';
import {
  BPMN_NODE_TYPES, BpmnGraph, BpmnNode, BpmnNodeProps, BpmnNodeType,
  FLOWABLE_BPMN_MODDLE, SR_MODDLE, isBoundary, isContainer, nodeSize, poolOf,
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
  if (p.serviceKey) { attrs.key = p.serviceKey; attrs.serviceKey = p.serviceKey; }
  if (p.operationKey) attrs.operationKey = p.operationKey;
  if (p.formKey) attrs.formKey = p.formKey;
  if (p.slaKey) attrs.slaKey = p.slaKey;
  if (p.eventKey) attrs.eventKey = p.eventKey;
  if (p.dataObjectKey) attrs.dataObjectKey = p.dataObjectKey;
  if (p.decisionKey) attrs.decisionKey = p.decisionKey;
  if (p.decisionMapping) attrs.decisionMapping = p.decisionMapping;
  return attrs;
}

/** Sinh BPMN 2.0 XML deploy được; process id = key của model. */
export async function bpmnGraphToXml(
  graph: BpmnGraph, key: string, name: string,
): Promise<string> {
  const m = bpmnModdle();
  const byId: Record<string, El> = {};
  const errorElements: El[] = [];
  const messageElements: El[] = [];
  const messages = new Map<string, El>();
  const messageFor = (messageName: string): El => {
    let message = messages.get(messageName);
    if (!message) {
      message = m.create('bpmn:Message', {
        id: `Message_${messageName.replace(/[^A-Za-z0-9_]/g, '_')}`,
        name: messageName,
      });
      messages.set(messageName, message);
      messageElements.push(message);
    }
    return message;
  };
  const messageDefinition = (node: BpmnNode) => [
    m.create('bpmn:MessageEventDefinition', {
      id: `${node.id}_messageDef`,
      messageRef: messageFor(node.props.messageName || node.label || node.id),
    }),
  ];

  const createNode = (node: BpmnNode): El => {
    const p = node.props;
    let el: El;
    switch (node.type) {
      case 'startEvent':
        el = m.create('bpmn:StartEvent', { id: node.id, name: node.label });
        break;
      case 'messageStart':
        el = m.create('bpmn:StartEvent', {
          id: node.id, name: node.label, eventDefinitions: messageDefinition(node),
        });
        break;
      case 'intermediateMessage':
        el = m.create('bpmn:IntermediateCatchEvent', {
          id: node.id, name: node.label, eventDefinitions: messageDefinition(node),
        });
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
      case 'scriptTask':
        el = m.create('bpmn:ScriptTask', {
          id: node.id, name: node.label,
          scriptFormat: p.scriptFormat || 'groovy',
          script: p.script || '',
        });
        break;
      case 'dmnTask':
        el = m.create('bpmn:ServiceTask', {
          type: 'dmn',
          id: node.id, name: node.label,
          decisionTableReferenceKey: p.decisionKey || undefined,
          decisionTableSameDeployment: false,
          decisionTableThrowErrorOnNoHits: false,
          resultVariable: p.resultVariable || undefined,
        });
        break;
      case 'callActivity':
        el = m.create('bpmn:CallActivity', {
          id: node.id, name: node.label,
          calledElement: p.calledElement || undefined,
        });
        break;
      case 'subProcess': {
        const children = graph.nodes
          .filter((n) => n.props.parentId === node.id && !isContainer(n.type)
            || (n.props.parentId === node.id && n.type === 'subProcess'))
          .map((child) => createNode(child));
        el = m.create('bpmn:SubProcess', {
          id: node.id, name: node.label, flowElements: children,
        });
        break;
      }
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
      case 'boundaryMessage':
        el = m.create('bpmn:BoundaryEvent', {
          id: node.id, name: node.label, cancelActivity: true,
          eventDefinitions: messageDefinition(node),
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
        el = m.create('bpmn:Task', { id: node.id, name: node.label });
    }
    const ref = referenceAttrs(node);
    const extensionValues: El[] = [];
    if (Object.keys(ref).length > 0) {
      extensionValues.push(m.create('sr:Reference', ref));
    }
    if (node.type === 'dmnTask') {
      // Flowable DMN task đọc decision key từ field extension, không phải attr.
      const fields: [string, string][] = [
        ['decisionTableReferenceKey', p.decisionKey || ''],
        ['decisionTableSameDeployment', 'false'],
        ['decisionTableThrowErrorOnNoHits', 'false'],
      ];
      if (p.resultVariable) fields.push(['resultVariable', p.resultVariable]);
      for (const [fieldName, fieldValue] of fields) {
        if (fieldValue) {
          extensionValues.push(m.create('flowable:Field', {
            name: fieldName, string: fieldValue,
          }));
        }
      }
    }
    if (extensionValues.length > 0) {
      el.extensionElements = m.create('bpmn:ExtensionElements', {
        values: extensionValues,
      });
    }
    el.incoming = el.incoming || [];
    el.outgoing = el.outgoing || [];
    byId[node.id] = el;
    return el;
  };

  // Node cấp process: không phải pool/lane, không nằm trong subprocess.
  const parentType = (node: BpmnNode) => graph.nodes
    .find((n) => n.id === node.props.parentId)?.type;
  const topNodes = graph.nodes.filter((n) => n.type !== 'pool' && n.type !== 'lane'
    && parentType(n) !== 'subProcess');
  const flowElements: El[] = topNodes.map((node) => createNode(node));
  for (const node of graph.nodes) {
    if (isBoundary(node.type) && node.props.hostId && byId[node.props.hostId]
      && byId[node.id]) {
      byId[node.id].attachedToRef = byId[node.props.hostId];
    }
  }

  const nodeById = Object.fromEntries(graph.nodes.map((n) => [n.id, n]));
  const diEdges: El[] = [];
  const messageFlows: El[] = [];
  const edgeDi = (edgeId: string, flow: El, sourceId: string, targetId: string) => {
    const a = nodeById[sourceId];
    const b = nodeById[targetId];
    if (!a || !b) return;
    const aSize = nodeSize(a);
    const bSize = nodeSize(b);
    diEdges.push(m.create('bpmndi:BPMNEdge', {
      id: `${edgeId}_di`, bpmnElement: flow,
      waypoint: [
        m.create('dc:Point', { x: a.x + aSize.w, y: a.y + aSize.h / 2 }),
        m.create('dc:Point', { x: b.x, y: b.y + bSize.h / 2 }),
      ],
    }));
  };

  // Sequence flow thuộc process hoặc subprocess chứa source.
  const subFlows = new Map<string, El[]>();
  for (const edge of graph.edges) {
    if (edge.kind === 'message') continue;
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
    const parentId = nodeById[edge.source]?.props.parentId;
    if (parentId && nodeById[parentId]?.type === 'subProcess') {
      subFlows.set(parentId, [...(subFlows.get(parentId) || []), flow]);
    } else {
      flowElements.push(flow);
    }
    edgeDi(edge.id, flow, edge.source, edge.target);
  }
  for (const [subId, flows] of subFlows) {
    if (byId[subId]) byId[subId].flowElements.push(...flows);
  }

  // LaneSet: lane -> flowNodeRef các node gán vào lane.
  const lanes = graph.nodes.filter((n) => n.type === 'lane');
  const laneSet = lanes.length ? m.create('bpmn:LaneSet', {
    id: 'LaneSet_1',
    lanes: lanes.map((lane) => m.create('bpmn:Lane', {
      id: lane.id, name: lane.label,
      flowNodeRef: graph.nodes
        .filter((n) => n.props.parentId === lane.id && byId[n.id])
        .map((n) => byId[n.id]),
    })),
  }) : undefined;
  for (const lane of lanes) byId[lane.id] = laneSet!.lanes.find(
    (l: El) => l.id === lane.id,
  );

  const process = m.create('bpmn:Process', {
    id: key, name: name || key, isExecutable: true, flowElements,
    laneSets: laneSet ? [laneSet] : undefined,
  });

  // Collaboration: pool = participant; pool đầu gắn process chính, pool
  // còn lại là process không executable (black-box) để message flow hợp lệ.
  const pools = graph.nodes.filter((n) => n.type === 'pool');
  const extraProcesses: El[] = [];
  let collaboration: El | undefined;
  if (pools.length || graph.edges.some((e) => e.kind === 'message')) {
    const participants = pools.map((pool, index) => {
      let processRef: El = process;
      if (index > 0) {
        processRef = m.create('bpmn:Process', {
          id: `${key}_${pool.id}`, name: pool.label, isExecutable: false,
          flowElements: [],
        });
        extraProcesses.push(processRef);
      }
      const participant = m.create('bpmn:Participant', {
        id: pool.id, name: pool.label, processRef,
      });
      byId[pool.id] = participant;
      return participant;
    });
    for (const edge of graph.edges.filter((e) => e.kind === 'message')) {
      const source = byId[edge.source];
      const target = byId[edge.target];
      if (!source || !target) continue;
      const flow = m.create('bpmn:MessageFlow', {
        id: edge.id, name: edge.label || edge.messageName || undefined,
        sourceRef: source, targetRef: target,
        messageRef: edge.messageName ? messageFor(edge.messageName) : undefined,
      });
      messageFlows.push(flow);
      edgeDi(edge.id, flow, edge.source, edge.target);
    }
    collaboration = m.create('bpmn:Collaboration', {
      id: 'Collaboration_1', participants, messageFlows,
    });
  }

  const plane = m.create('bpmndi:BPMNPlane', {
    id: 'Plane_1', bpmnElement: collaboration || process,
    planeElement: [
      ...graph.nodes.filter((n) => byId[n.id]).map((n) => m.create(
        'bpmndi:BPMNShape', {
          id: `${n.id}_di`, bpmnElement: byId[n.id],
          isExpanded: n.type === 'subProcess'
            ? n.props.expanded !== false : undefined,
          bounds: m.create('dc:Bounds', {
            x: n.x, y: n.y, width: nodeSize(n).w, height: nodeSize(n).h,
          }),
        },
      )),
      ...diEdges,
    ],
  });
  const definitions = m.create('bpmn:Definitions', {
    id: `Definitions_${key}`,
    targetNamespace: 'http://orchestrate.example/bpmn',
    rootElements: [
      ...(collaboration ? [collaboration] : []),
      process, ...extraProcesses, ...errorElements, ...messageElements,
    ],
    diagrams: [m.create('bpmndi:BPMNDiagram', { id: 'Diagram_1', plane })],
  });
  const { xml } = await m.toXML(definitions, { format: true });
  return xml;
}

const XML_TYPE_MAP: Record<string, BpmnNodeType> = {
  'bpmn:EndEvent': 'endEvent',
  'bpmn:UserTask': 'userTask',
  'bpmn:ServiceTask': 'serviceTask',
  'bpmn:ScriptTask': 'scriptTask',
  'bpmn:BusinessRuleTask': 'dmnTask',
  'bpmn:CallActivity': 'callActivity',
  'bpmn:SubProcess': 'subProcess',
  'bpmn:ExclusiveGateway': 'exclusiveGateway',
  'bpmn:ParallelGateway': 'parallelGateway',
};

/** Đọc BPMN XML (import / definition chỉ có xml) về graph editor. */
export async function bpmnXmlToGraph(xml: string): Promise<BpmnGraph> {
  const m = bpmnModdle();
  const { rootElement: definitions } = await m.fromXML(xml);
  const processes = (definitions.rootElements || [])
    .filter((el: El) => el.$type === 'bpmn:Process');
  const process = processes.find((el: El) => el.isExecutable !== false)
    || processes[0];
  if (!process) throw new Error('XML không có bpmn:Process.');
  const collaboration = (definitions.rootElements || [])
    .find((el: El) => el.$type === 'bpmn:Collaboration');
  const di: Record<string, El> = {};
  const diExpanded: Record<string, boolean> = {};
  const plane = definitions.diagrams?.[0]?.plane;
  for (const planeElement of plane?.planeElement || []) {
    if (planeElement.bounds && planeElement.bpmnElement) {
      di[planeElement.bpmnElement.id] = planeElement.bounds;
      if (planeElement.isExpanded !== undefined) {
        diExpanded[planeElement.bpmnElement.id] = planeElement.isExpanded;
      }
    }
  }

  const graph: BpmnGraph = { nodes: [], edges: [] };
  let fallbackX = 90;
  const boundsOf = (id: string) => {
    const bounds = di[id] || { x: fallbackX, y: 160 };
    fallbackX += 170;
    return bounds;
  };

  for (const participant of collaboration?.participants || []) {
    const bounds = boundsOf(participant.id);
    graph.nodes.push({
      id: participant.id, type: 'pool',
      label: participant.name || 'Pool',
      x: Math.round(bounds.x), y: Math.round(bounds.y),
      w: bounds.width ? Math.round(bounds.width) : undefined,
      h: bounds.height ? Math.round(bounds.height) : undefined,
      props: {},
    });
  }
  const poolId = graph.nodes.find((n) => n.type === 'pool')?.id;
  for (const laneSet of process.laneSets || []) {
    for (const lane of laneSet.lanes || []) {
      const bounds = boundsOf(lane.id);
      graph.nodes.push({
        id: lane.id, type: 'lane', label: lane.name || 'Lane',
        x: Math.round(bounds.x), y: Math.round(bounds.y),
        w: bounds.width ? Math.round(bounds.width) : undefined,
        h: bounds.height ? Math.round(bounds.height) : undefined,
        props: poolId ? { parentId: poolId } : {},
      });
    }
  }

  const readElements = (elements: El[], parentId?: string) => {
    for (const el of elements || []) {
      if (el.$type === 'bpmn:SequenceFlow') {
        graph.edges.push({
          id: el.id as string, source: el.sourceRef.id as string, target: el.targetRef.id as string,
          label: el.name || undefined,
          condition: el.conditionExpression?.body || undefined,
        });
        continue;
      }
      const eventDefinition = (el.eventDefinitions || [])[0];
      let type = XML_TYPE_MAP[el.$type];
      if (el.$type === 'bpmn:StartEvent') {
        type = eventDefinition?.$type === 'bpmn:MessageEventDefinition'
          ? 'messageStart' : 'startEvent';
      }
      if (el.$type === 'bpmn:IntermediateCatchEvent'
        && eventDefinition?.$type === 'bpmn:MessageEventDefinition') {
        type = 'intermediateMessage';
      }
      if (el.$type === 'bpmn:BoundaryEvent') {
        type = eventDefinition?.$type === 'bpmn:ErrorEventDefinition'
          ? 'boundaryError'
          : eventDefinition?.$type === 'bpmn:MessageEventDefinition'
            ? 'boundaryMessage' : 'boundaryTimer';
      }
      if (!type) continue;
      const bounds = boundsOf(el.id as string);
      const props: BpmnNodeProps = {};
      if (parentId) props.parentId = parentId as string;
      const reference = el.extensionElements?.values
        ?.find((value: El) => value.$type === 'sr:Reference');
      if (reference) {
        props.serviceKey = reference.serviceKey || reference.key || undefined;
        props.operationKey = reference.operationKey || undefined;
        props.formKey = reference.formKey || undefined;
        props.slaKey = reference.slaKey || undefined;
        props.eventKey = reference.eventKey || undefined;
        props.dataObjectKey = reference.dataObjectKey || undefined;
        props.decisionKey = reference.decisionKey || undefined;
        props.decisionMapping = reference.decisionMapping || undefined;
      }
      if (type === 'userTask') props.assignee = el.assignee || undefined;
      if (type === 'scriptTask') {
        props.script = el.script || undefined;
        props.scriptFormat = el.scriptFormat || undefined;
      }
      if (el.$type === 'bpmn:ServiceTask' && el.type === 'dmn') {
        type = 'dmnTask';
      }
      if (type === 'dmnTask') {
        const field = el.extensionElements?.values?.find(
          (value: El) => value.$type === 'flowable:Field'
            && value.name === 'decisionTableReferenceKey',
        );
        props.decisionKey = props.decisionKey
          || field?.string || el.decisionTableReferenceKey || undefined;
        props.resultVariable = el.resultVariable || undefined;
      }
      if (type === 'callActivity') {
        props.calledElement = el.calledElement || undefined;
      }
      if (eventDefinition?.$type === 'bpmn:MessageEventDefinition') {
        props.messageName = eventDefinition.messageRef?.name || undefined;
      }
      if (type === 'boundaryTimer') {
        props.timerDuration = eventDefinition?.timeDuration?.body || undefined;
      }
      if (type === 'boundaryError') {
        props.errorCode = eventDefinition?.errorRef?.errorCode || undefined;
      }
      if (isBoundary(type) && el.attachedToRef) props.hostId = el.attachedToRef.id;
      if (type === 'subProcess') {
        props.expanded = diExpanded[el.id as string] !== false;
      }
      graph.nodes.push({
        id: el.id as string, type, label: el.name || BPMN_NODE_TYPES[type].label,
        x: Math.round(bounds.x), y: Math.round(bounds.y),
        w: isContainer(type) && bounds.width
          ? Math.round(bounds.width) : undefined,
        h: isContainer(type) && bounds.height
          ? Math.round(bounds.height) : undefined,
        props,
      });
      if (type === 'subProcess') readElements(el.flowElements || [], el.id as string);
    }
  };
  const laneAssignments = new Map<string, string>();
  // Lane đọc trước cần map; chạy lại phần lane nếu map chưa có lúc đọc.
  readElements(process.flowElements || []);
  for (const laneSet of process.laneSets || []) {
    for (const lane of laneSet.lanes || []) {
      for (const ref of lane.flowNodeRef || []) {
        laneAssignments.set(ref.id, lane.id);
      }
    }
  }
  for (const node of graph.nodes) {
    const laneId = laneAssignments.get(node.id);
    if (laneId && !node.props.parentId) node.props.parentId = laneId;
  }
  for (const flow of collaboration?.messageFlows || []) {
    graph.edges.push({
      id: flow.id as string, source: flow.sourceRef.id as string, target: flow.targetRef.id as string,
      label: flow.name || undefined, kind: 'message',
      messageName: flow.messageRef?.name || undefined,
    });
  }
  const ids = new Set(graph.nodes.map((n) => n.id));
  graph.edges = graph.edges.filter(
    (edge) => ids.has(edge.source) && ids.has(edge.target),
  );
  return graph;
}

/** Kiểm tra nhanh phía client trước khi gọi validate backend. */
export function bpmnLocalProblems(graph: BpmnGraph): string[] {
  const problems: string[] = [];
  const topLevel = graph.nodes.filter(
    (n) => graph.nodes.find((p) => p.id === n.props.parentId)?.type
      !== 'subProcess',
  );
  const starts = topLevel.filter(
    (n) => n.type === 'startEvent' || n.type === 'messageStart',
  );
  const ends = topLevel.filter((n) => n.type === 'endEvent');
  if (starts.length === 0) problems.push('Chưa có start event.');
  if (starts.length > 1 && starts.every((n) => n.type === 'startEvent')) {
    problems.push('Có nhiều hơn một start event thường.');
  }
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
    if (node.type === 'dmnTask' && !node.props.decisionKey) {
      problems.push(`DMN task "${node.label}" chưa chọn decision.`);
    }
    if (node.type === 'callActivity' && !node.props.calledElement) {
      problems.push(`Call activity "${node.label}" chưa chọn process đích.`);
    }
    if (node.type === 'subProcess') {
      const children = graph.nodes.filter((n) => n.props.parentId === node.id);
      if (!children.some((n) => n.type === 'startEvent'
        || n.type === 'messageStart')) {
        problems.push(`Subprocess "${node.label}" chưa có start event bên trong.`);
      }
      if (!children.some((n) => n.type === 'endEvent')) {
        problems.push(`Subprocess "${node.label}" chưa có end event bên trong.`);
      }
    }
    if (!isContainer(node.type) && !connected.has(node.id)
      && graph.nodes.length > 1 && !isBoundary(node.type)) {
      problems.push(`Node "${node.label}" chưa nối sequence flow.`);
    }
  }
  for (const edge of graph.edges.filter((e) => e.kind === 'message')) {
    const sourcePool = poolOf(graph, edge.source);
    const targetPool = poolOf(graph, edge.target);
    if (sourcePool && targetPool && sourcePool === targetPool) {
      problems.push(`Message flow "${edge.label || edge.id}" nằm trong cùng một pool.`);
    }
  }
  return problems;
}
