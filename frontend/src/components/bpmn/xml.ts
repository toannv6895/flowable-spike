// Graph <-> BPMN XML qua bpmn-moddle (MIT, không watermark), kèm DI và
// extension sr:reference. Hỗ trợ subprocess lồng nhau, pool/lane +
// message flow (collaboration), message event, script/DMN task, call
// activity. Graph JSON là schema của mình; XML là bản deploy cho engine.
import { BpmnModdle, ModdleElement } from 'bpmn-moddle';
import {
  BPMN_END_TYPES, BPMN_NODE_TYPES, BPMN_START_TYPES, BpmnGraph, BpmnNode,
  BpmnNodeProps, BpmnNodeType, FLOWABLE_BPMN_MODDLE, SR_MODDLE, isBoundary,
  isContainer, nodeSize, poolOf,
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
  const signalElements: El[] = [];
  const signals = new Map<string, El>();
  const signalFor = (signalName: string): El => {
    let signal = signals.get(signalName);
    if (!signal) {
      signal = m.create('bpmn:Signal', {
        id: `Signal_${signalName.replace(/[^A-Za-z0-9_]/g, '_')}`,
        name: signalName,
      });
      signals.set(signalName, signal);
      signalElements.push(signal);
    }
    return signal;
  };
  const escalationElements: El[] = [];
  const escalations = new Map<string, El>();
  const escalationFor = (escalationCode: string): El => {
    let escalation = escalations.get(escalationCode);
    if (!escalation) {
      escalation = m.create('bpmn:Escalation', {
        id: `Escalation_${escalationCode.replace(/[^A-Za-z0-9_]/g, '_')}`,
        name: escalationCode,
        escalationCode,
      });
      escalations.set(escalationCode, escalation);
      escalationElements.push(escalation);
    }
    return escalation;
  };
  const signalDefinition = (node: BpmnNode) => [
    m.create('bpmn:SignalEventDefinition', {
      id: `${node.id}_signalDef`,
      signalRef: signalFor(node.props.signalName || node.label || node.id),
    }),
  ];
  const escalationDefinition = (node: BpmnNode) => [
    m.create('bpmn:EscalationEventDefinition', {
      id: `${node.id}_escalationDef`,
      escalationRef: escalationFor(
        node.props.escalationCode || node.label || node.id,
      ),
    }),
  ];
  const conditionalDefinition = (node: BpmnNode) => [
    m.create('bpmn:ConditionalEventDefinition', {
      id: `${node.id}_conditionalDef`,
      condition: m.create('bpmn:FormalExpression', {
        body: node.props.conditionExpression || '',
      }),
    }),
  ];
  const linkDefinition = (node: BpmnNode) => [
    m.create('bpmn:LinkEventDefinition', {
      id: `${node.id}_linkDef`,
      name: node.props.linkName || node.label || node.id,
    }),
  ];
  const messageDefinition = (node: BpmnNode) => [
    m.create('bpmn:MessageEventDefinition', {
      id: `${node.id}_messageDef`,
      messageRef: messageFor(node.props.messageName || node.label || node.id),
    }),
  ];

  const timerDefinition = (node: BpmnNode) => [
    m.create('bpmn:TimerEventDefinition', {
      id: `${node.id}_timer`,
      timeDuration: m.create('bpmn:FormalExpression', {
        body: node.props.timerDuration || 'PT4H',
      }),
    }),
  ];
  const listenerElements = (node: BpmnNode): El[] => (node.props.listeners || '')
    .split('\n').map((line) => line.trim()).filter(Boolean).map((line) => {
      const [event, ...rest] = line.split(':');
      const value = rest.join(':').trim();
      const isExpression = value.startsWith('${') || value.startsWith('#{');
      return m.create(
        node.type === 'userTask' ? 'flowable:TaskListener' : 'flowable:ExecutionListener',
        {
          event: event.trim() || 'create',
          class: isExpression ? undefined : value || undefined,
          expression: isExpression ? value : undefined,
        },
      );
    });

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
          candidateUsers: p.candidateUsers || undefined,
          candidateGroups: p.candidateGroups || undefined,
          dueDate: p.dueDate || undefined,
          priority: p.priority || undefined,
          category: p.category || undefined,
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
        el = m.create(p.transaction ? 'bpmn:Transaction' : 'bpmn:SubProcess', {
          id: node.id, name: node.label, flowElements: children,
          triggeredByEvent: p.eventSubProcess || undefined,
          isForCompensation: p.compensation || undefined,
        });
        break;
      }
      case 'boundaryTimer':
        el = m.create('bpmn:BoundaryEvent', {
          id: node.id, name: node.label,
          cancelActivity: p.cancelActivity !== false,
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
          id: node.id, name: node.label,
          cancelActivity: p.cancelActivity !== false,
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
      case 'timerStart':
        el = m.create('bpmn:StartEvent', {
          id: node.id, name: node.label, eventDefinitions: timerDefinition(node),
        });
        break;
      case 'intermediateTimer':
        el = m.create('bpmn:IntermediateCatchEvent', {
          id: node.id, name: node.label, eventDefinitions: timerDefinition(node),
        });
        break;
      case 'inclusiveGateway':
        el = m.create('bpmn:InclusiveGateway', { id: node.id, name: node.label });
        break;
      case 'eventGateway':
        el = m.create('bpmn:EventBasedGateway', { id: node.id, name: node.label });
        break;
      case 'sendTask':
        el = m.create('bpmn:SendTask', {
          id: node.id, name: node.label,
          messageRef: p.messageName ? messageFor(p.messageName) : undefined,
        });
        break;
      case 'receiveTask':
        el = m.create('bpmn:ReceiveTask', {
          id: node.id, name: node.label,
          messageRef: p.messageName ? messageFor(p.messageName) : undefined,
        });
        break;
      case 'manualTask':
        el = m.create('bpmn:ManualTask', { id: node.id, name: node.label });
        break;
      case 'errorEnd': {
        const error = m.create('bpmn:Error', {
          id: `${node.id}_error`, name: p.errorCode || node.label,
          errorCode: p.errorCode || undefined,
        });
        errorElements.push(error);
        el = m.create('bpmn:EndEvent', {
          id: node.id, name: node.label,
          eventDefinitions: [m.create('bpmn:ErrorEventDefinition', {
            id: `${node.id}_errorDef`, errorRef: error,
          })],
        });
        break;
      }
      case 'terminateEnd':
        el = m.create('bpmn:EndEvent', {
          id: node.id, name: node.label,
          eventDefinitions: [m.create('bpmn:TerminateEventDefinition', {
            id: `${node.id}_terminateDef`,
          })],
        });
        break;
      case 'compensateEnd':
        el = m.create('bpmn:EndEvent', {
          id: node.id, name: node.label,
          eventDefinitions: [m.create('bpmn:CompensateEventDefinition', {
            id: `${node.id}_compensateDef`,
          })],
        });
        break;
      case 'boundaryCompensation':
        el = m.create('bpmn:BoundaryEvent', {
          id: node.id, name: node.label, cancelActivity: false,
          eventDefinitions: [m.create('bpmn:CompensateEventDefinition', {
            id: `${node.id}_compensateDef`,
          })],
        });
        break;
      case 'dataObject': {
        const dataObject = m.create('bpmn:DataObject', {
          id: `${node.id}_object`, name: p.dataObjectName || node.label,
        });
        el = m.create('bpmn:DataObjectReference', {
          id: node.id, name: node.label, dataObjectRef: dataObject,
          dataState: p.dataState
            ? m.create('bpmn:DataState', { name: p.dataState }) : undefined,
        });
        (el as El)._dataObject = dataObject;
        break;
      }
      case 'textAnnotation':
        el = m.create('bpmn:TextAnnotation', {
          id: node.id,
          text: p.annotationText || node.label,
        });
        break;
      case 'signalStart':
      case 'escalationStart':
      case 'conditionalStart':
        el = m.create('bpmn:StartEvent', {
          id: node.id, name: node.label,
          // Chỉ có nghĩa trong event subprocess; mặc định interrupting.
          isInterrupting: p.cancelActivity === false ? false : undefined,
          eventDefinitions: node.type === 'signalStart'
            ? signalDefinition(node)
            : node.type === 'escalationStart'
              ? escalationDefinition(node) : conditionalDefinition(node),
        });
        break;
      case 'signalCatch':
      case 'conditionalCatch':
      case 'linkCatch':
        el = m.create('bpmn:IntermediateCatchEvent', {
          id: node.id, name: node.label,
          eventDefinitions: node.type === 'signalCatch'
            ? signalDefinition(node)
            : node.type === 'conditionalCatch'
              ? conditionalDefinition(node) : linkDefinition(node),
        });
        break;
      case 'signalThrow':
      case 'escalationThrow':
      case 'linkThrow':
        el = m.create('bpmn:IntermediateThrowEvent', {
          id: node.id, name: node.label,
          eventDefinitions: node.type === 'signalThrow'
            ? signalDefinition(node)
            : node.type === 'escalationThrow'
              ? escalationDefinition(node) : linkDefinition(node),
        });
        break;
      case 'boundarySignal':
      case 'boundaryEscalation':
      case 'boundaryConditional':
        el = m.create('bpmn:BoundaryEvent', {
          id: node.id, name: node.label,
          cancelActivity: p.cancelActivity !== false,
          eventDefinitions: node.type === 'boundarySignal'
            ? signalDefinition(node)
            : node.type === 'boundaryEscalation'
              ? escalationDefinition(node) : conditionalDefinition(node),
        });
        break;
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
    extensionValues.push(...listenerElements(node));
    if (p.documentation) {
      el.documentation = [m.create('bpmn:Documentation', { text: p.documentation })];
    }
    if (p.multiInstance && p.multiInstance !== 'none'
      && !['pool', 'lane', 'dataObject', 'textAnnotation'].includes(node.type)) {
      el.loopCharacteristics = m.create('bpmn:MultiInstanceLoopCharacteristics', {
        isSequential: p.multiInstance === 'sequential',
        collection: p.miCollection || undefined,
        elementVariable: p.miElementVariable || undefined,
        completionCondition: p.miCompletionCondition
          ? m.create('bpmn:FormalExpression', { body: p.miCompletionCondition })
          : undefined,
      });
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
  const artifactNodes = graph.nodes.filter(
    (n) => n.type === 'textAnnotation' || n.type === 'dataObject',
  );
  const topNodes = graph.nodes.filter((n) => n.type !== 'pool' && n.type !== 'lane'
    && n.type !== 'textAnnotation' && parentType(n) !== 'subProcess');
  const flowElements: El[] = topNodes.map((node) => createNode(node));
  const artifacts: El[] = artifactNodes
    .filter((n) => n.type === 'textAnnotation')
    .map((node) => createNode(node));
  for (const node of artifactNodes.filter((n) => n.type === 'dataObject')) {
    if (byId[node.id]?._dataObject) flowElements.push(byId[node.id]._dataObject);
  }
  for (const node of graph.nodes) {
    if (isBoundary(node.type) && node.props.hostId && byId[node.props.hostId]
      && byId[node.id]) {
      byId[node.id].attachedToRef = byId[node.props.hostId];
    }
  }

  const nodeById = Object.fromEntries(graph.nodes.map((n) => [n.id, n]));
  const diEdges: El[] = [];
  const messageFlows: El[] = [];
  const edgeDi = (
    edgeId: string, flow: El, sourceId: string, targetId: string,
    waypoints?: { x: number; y: number }[],
  ) => {
    const a = nodeById[sourceId];
    const b = nodeById[targetId];
    if (!a || !b) return;
    const aSize = nodeSize(a);
    const bSize = nodeSize(b);
    diEdges.push(m.create('bpmndi:BPMNEdge', {
      id: `${edgeId}_di`, bpmnElement: flow,
      waypoint: [
        m.create('dc:Point', { x: a.x + aSize.w, y: a.y + aSize.h / 2 }),
        ...(waypoints || []).map((point) => m.create('dc:Point', {
          x: Math.round(point.x), y: Math.round(point.y),
        })),
        m.create('dc:Point', { x: b.x, y: b.y + bSize.h / 2 }),
      ],
    }));
  };

  // Sequence flow thuộc process hoặc subprocess chứa source.
  const subFlows = new Map<string, El[]>();
  for (const edge of graph.edges) {
    if (edge.kind === 'message' || edge.kind === 'association') continue;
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
    edgeDi(edge.id, flow, edge.source, edge.target, edge.waypoints);
  }
  for (const [subId, flows] of subFlows) {
    if (byId[subId]) byId[subId].flowElements.push(...flows);
  }

  for (const edge of graph.edges.filter((e) => e.kind === 'association')) {
    const source = byId[edge.source];
    const target = byId[edge.target];
    if (!source || !target) continue;
    const association = m.create('bpmn:Association', {
      id: edge.id, sourceRef: source, targetRef: target,
      associationDirection: 'One',
    });
    artifacts.push(association);
    edgeDi(edge.id, association, edge.source, edge.target, edge.waypoints);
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
    artifacts: artifacts.length ? artifacts : undefined,
    laneSets: laneSet ? [laneSet] : undefined,
  });
  if (graph.variables?.length) {
    process.extensionElements = m.create('bpmn:ExtensionElements', {
      values: graph.variables.map((variable) => m.create('sr:Reference', {
        key: `variable:${variable.name}`,
        dataObjectKey: variable.type || undefined,
      })),
    });
  }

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
      edgeDi(edge.id, flow, edge.source, edge.target, edge.waypoints);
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
      ...signalElements, ...escalationElements,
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
  'bpmn:InclusiveGateway': 'inclusiveGateway',
  'bpmn:EventBasedGateway': 'eventGateway',
  'bpmn:SendTask': 'sendTask',
  'bpmn:ReceiveTask': 'receiveTask',
  'bpmn:ManualTask': 'manualTask',
  'bpmn:Transaction': 'subProcess',
  'bpmn:DataObjectReference': 'dataObject',
  'bpmn:TextAnnotation': 'textAnnotation',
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
  const diWaypoints: Record<string, { x: number; y: number }[]> = {};
  const plane = definitions.diagrams?.[0]?.plane;
  for (const planeElement of plane?.planeElement || []) {
    if (planeElement.waypoint?.length > 2 && planeElement.bpmnElement) {
      // Bỏ 2 đầu neo node, chỉ giữ điểm gãy giữa.
      diWaypoints[planeElement.bpmnElement.id] = planeElement.waypoint
        .slice(1, -1)
        .map((point: El) => ({
          x: Math.round(point.x), y: Math.round(point.y),
        }));
    }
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
          waypoints: diWaypoints[el.id as string],
        });
        continue;
      }
      const eventDefinition = (el.eventDefinitions || [])[0];
      let type = XML_TYPE_MAP[el.$type];
      if (el.$type === 'bpmn:StartEvent') {
        type = eventDefinition?.$type === 'bpmn:MessageEventDefinition'
          ? 'messageStart'
          : eventDefinition?.$type === 'bpmn:TimerEventDefinition'
            ? 'timerStart'
            : eventDefinition?.$type === 'bpmn:SignalEventDefinition'
              ? 'signalStart'
              : eventDefinition?.$type === 'bpmn:EscalationEventDefinition'
                ? 'escalationStart'
                : eventDefinition?.$type === 'bpmn:ConditionalEventDefinition'
                  ? 'conditionalStart' : 'startEvent';
      }
      if (el.$type === 'bpmn:IntermediateCatchEvent') {
        type = eventDefinition?.$type === 'bpmn:TimerEventDefinition'
          ? 'intermediateTimer'
          : eventDefinition?.$type === 'bpmn:SignalEventDefinition'
            ? 'signalCatch'
            : eventDefinition?.$type === 'bpmn:ConditionalEventDefinition'
              ? 'conditionalCatch'
              : eventDefinition?.$type === 'bpmn:LinkEventDefinition'
                ? 'linkCatch' : 'intermediateMessage';
      }
      if (el.$type === 'bpmn:IntermediateThrowEvent') {
        type = eventDefinition?.$type === 'bpmn:SignalEventDefinition'
          ? 'signalThrow'
          : eventDefinition?.$type === 'bpmn:EscalationEventDefinition'
            ? 'escalationThrow' : 'linkThrow';
      }
      if (el.$type === 'bpmn:EndEvent' && eventDefinition) {
        type = eventDefinition.$type === 'bpmn:ErrorEventDefinition'
          ? 'errorEnd'
          : eventDefinition.$type === 'bpmn:TerminateEventDefinition'
            ? 'terminateEnd'
            : eventDefinition.$type === 'bpmn:CompensateEventDefinition'
              ? 'compensateEnd' : 'endEvent';
      }
      if (el.$type === 'bpmn:BoundaryEvent') {
        type = eventDefinition?.$type === 'bpmn:ErrorEventDefinition'
          ? 'boundaryError'
          : eventDefinition?.$type === 'bpmn:MessageEventDefinition'
            ? 'boundaryMessage'
            : eventDefinition?.$type === 'bpmn:CompensateEventDefinition'
              ? 'boundaryCompensation'
              : eventDefinition?.$type === 'bpmn:SignalEventDefinition'
                ? 'boundarySignal'
                : eventDefinition?.$type === 'bpmn:EscalationEventDefinition'
                  ? 'boundaryEscalation'
                  : eventDefinition?.$type === 'bpmn:ConditionalEventDefinition'
                    ? 'boundaryConditional' : 'boundaryTimer';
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
      if (type === 'userTask') {
        props.assignee = el.assignee || undefined;
        props.candidateUsers = el.candidateUsers || undefined;
        props.candidateGroups = el.candidateGroups || undefined;
        props.dueDate = el.dueDate || undefined;
        props.priority = el.priority || undefined;
        props.category = el.category || undefined;
      }
      props.documentation = el.documentation?.[0]?.text || undefined;
      const listeners = (el.extensionElements?.values || [])
        .filter((v: El) => v.$type?.includes('Listener'))
        .map((v: El) => `${v.event || 'create'}:${v.class || v.expression || v.delegateExpression || ''}`);
      if (listeners.length) props.listeners = listeners.join('\n');
      if (el.loopCharacteristics) {
        props.multiInstance = el.loopCharacteristics.isSequential
          ? 'sequential' : 'parallel';
        props.miCollection = el.loopCharacteristics.collection || undefined;
        props.miElementVariable = el.loopCharacteristics.elementVariable || undefined;
        props.miCompletionCondition =
          el.loopCharacteristics.completionCondition?.body || undefined;
      }
      if (type === 'dataObject') {
        props.dataObjectName = el.dataObjectRef?.name || el.name || undefined;
        props.dataState = el.dataState?.name || undefined;
      }
      if (type === 'sendTask' || type === 'receiveTask') {
        props.messageName = el.messageRef?.name || undefined;
      }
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
      if (type === 'boundaryTimer' || type === 'timerStart' || type === 'intermediateTimer') {
        props.timerDuration = eventDefinition?.timeDuration?.body || undefined;
      }
      if (type === 'boundaryError' || type === 'errorEnd') {
        props.errorCode = eventDefinition?.errorRef?.errorCode || undefined;
      }
      if (eventDefinition?.$type === 'bpmn:SignalEventDefinition') {
        props.signalName = eventDefinition.signalRef?.name || undefined;
      }
      if (eventDefinition?.$type === 'bpmn:EscalationEventDefinition') {
        props.escalationCode = eventDefinition.escalationRef?.escalationCode
          || eventDefinition.escalationRef?.name || undefined;
      }
      if (eventDefinition?.$type === 'bpmn:ConditionalEventDefinition') {
        props.conditionExpression = eventDefinition.condition?.body || undefined;
      }
      if (eventDefinition?.$type === 'bpmn:LinkEventDefinition') {
        props.linkName = eventDefinition.name || undefined;
      }
      if (isBoundary(type) && el.cancelActivity === false
        && type !== 'boundaryCompensation') {
        props.cancelActivity = false;
      }
      if (el.$type === 'bpmn:StartEvent' && el.isInterrupting === false) {
        props.cancelActivity = false;
      }
      if (isBoundary(type) && el.attachedToRef) props.hostId = el.attachedToRef.id;
      if (type === 'subProcess') {
        props.expanded = diExpanded[el.id as string] !== false;
        props.eventSubProcess = el.triggeredByEvent || undefined;
        props.transaction = el.$type === 'bpmn:Transaction' || undefined;
        props.compensation = el.isForCompensation || undefined;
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
  for (const artifact of process.artifacts || []) {
    if (artifact.$type === 'bpmn:TextAnnotation') {
      const bounds = boundsOf(artifact.id as string);
      graph.nodes.push({
        id: artifact.id as string, type: 'textAnnotation',
        label: artifact.text || 'Annotation',
        x: Math.round(bounds.x), y: Math.round(bounds.y),
        w: bounds.width ? Math.round(bounds.width) : undefined,
        h: bounds.height ? Math.round(bounds.height) : undefined,
        props: { annotationText: artifact.text || undefined },
      });
    } else if (artifact.$type === 'bpmn:Association'
      && artifact.sourceRef && artifact.targetRef) {
      graph.edges.push({
        id: artifact.id as string, source: artifact.sourceRef.id as string,
        target: artifact.targetRef.id as string, kind: 'association',
        waypoints: diWaypoints[artifact.id as string],
      });
    }
  }
  const contractVars = (process.extensionElements?.values || [])
    .filter((v: El) => typeof v.key === 'string' && v.key.startsWith('variable:'))
    .map((v: El) => ({
      name: v.key.slice('variable:'.length),
      type: v.dataObjectKey || undefined,
    }));
  if (contractVars.length) graph.variables = contractVars;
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
      waypoints: diWaypoints[flow.id as string],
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
  const starts = topLevel.filter((n) => BPMN_START_TYPES.includes(n.type));
  const ends = topLevel.filter((n) => BPMN_END_TYPES.includes(n.type));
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
      if (!children.some((n) => BPMN_START_TYPES.includes(n.type))) {
        problems.push(`Subprocess "${node.label}" chưa có start event bên trong.`);
      }
      if (!children.some((n) => n.type === 'endEvent')) {
        problems.push(`Subprocess "${node.label}" chưa có end event bên trong.`);
      }
    }
    if (['signalStart', 'signalCatch', 'signalThrow', 'boundarySignal']
      .includes(node.type) && !node.props.signalName) {
      problems.push(`Signal "${node.label}" chưa có tên signal.`);
    }
    if (['escalationStart', 'boundaryEscalation', 'escalationThrow']
      .includes(node.type) && !node.props.escalationCode) {
      problems.push(`Escalation "${node.label}" chưa có mã escalation.`);
    }
    if (node.type === 'escalationStart') {
      const parent = graph.nodes.find((n) => n.id === node.props.parentId);
      if (parent?.type !== 'subProcess' || !parent.props.eventSubProcess) {
        problems.push(
          `Escalation start "${node.label}" chỉ hợp lệ trong event subprocess.`,
        );
      }
    }
    if (['conditionalStart', 'conditionalCatch', 'boundaryConditional']
      .includes(node.type) && !node.props.conditionExpression) {
      problems.push(`Conditional "${node.label}" chưa có điều kiện.`);
    }
    if ((node.type === 'linkCatch' || node.type === 'linkThrow')
      && !node.props.linkName) {
      problems.push(`Link "${node.label}" chưa có tên link.`);
    }
    if (node.type === 'linkThrow' && node.props.linkName
      && !graph.nodes.some((n) => n.type === 'linkCatch'
        && n.props.linkName === node.props.linkName)) {
      problems.push(
        `Link throw "${node.label}" (${node.props.linkName}) chưa có link catch cùng tên.`,
      );
    }
    if (node.type === 'linkCatch' && node.props.linkName
      && !graph.nodes.some((n) => n.type === 'linkThrow'
        && n.props.linkName === node.props.linkName)) {
      problems.push(
        `Link catch "${node.label}" (${node.props.linkName}) chưa có link throw cùng tên.`,
      );
    }
    if (node.type === 'linkThrow'
      && graph.edges.some((e) => e.source === node.id && !e.kind)) {
      problems.push(`Link throw "${node.label}" không được có outgoing flow.`);
    }
    if (node.type === 'linkCatch'
      && graph.edges.some((e) => e.target === node.id && !e.kind)) {
      problems.push(`Link catch "${node.label}" không được có incoming flow.`);
    }
    if (!isContainer(node.type) && !connected.has(node.id)
      && graph.nodes.length > 1 && !isBoundary(node.type)
      && node.type !== 'dataObject' && node.type !== 'textAnnotation') {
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


export interface BpmnProblemItem {
  message: string;
  nodeId?: string;
  edgeId?: string;
}

/** Problems kèm element id để click nhảy tới node trên canvas. */
export function bpmnLocalProblemItems(graph: BpmnGraph): BpmnProblemItem[] {
  const items: BpmnProblemItem[] = bpmnLocalProblems(graph)
    .map((message) => {
      const node = graph.nodes.find((n) => message.includes(`"${n.label}"`));
      return { message, nodeId: node?.id };
    });
  for (const node of graph.nodes) {
    if (node.type === 'userTask' && node.props.assignee
      && (node.props.candidateUsers || node.props.candidateGroups)) {
      items.push({
        message: `User task "${node.label}" có cả assignee và candidate.`,
        nodeId: node.id,
      });
    }
    if (node.props.priority && Number.isNaN(Number(node.props.priority))) {
      items.push({
        message: `Priority "${node.label}" phải là số.`, nodeId: node.id,
      });
    }
    if (node.props.multiInstance && node.props.multiInstance !== 'none'
      && !node.props.miCollection) {
      items.push({
        message: `Multi-instance "${node.label}" chưa có collection.`,
        nodeId: node.id,
      });
    }
    if (node.type === 'dataObject' && !node.props.dataObjectName) {
      items.push({
        message: `Data object "${node.label}" chưa có tên biến.`,
        nodeId: node.id,
      });
    }
  }
  return items;
}

/** Where-used: reference key -> node dùng nó (form/sla/service/event/data/decision/call). */
export function bpmnWhereUsed(graph: BpmnGraph): { kind: string; key: string; nodeIds: string[] }[] {
  const fields: [string, keyof BpmnNodeProps][] = [
    ['form', 'formKey'], ['sla', 'slaKey'], ['service', 'serviceKey'],
    ['event', 'eventKey'], ['data', 'dataObjectKey'],
    ['decision', 'decisionKey'], ['process', 'calledElement'],
  ];
  const map = new Map<string, { kind: string; key: string; nodeIds: string[] }>();
  for (const node of graph.nodes) {
    for (const [kind, field] of fields) {
      const key = node.props[field];
      if (typeof key !== 'string' || !key) continue;
      const id = `${kind}:${key}`;
      const entry = map.get(id) || { kind, key, nodeIds: [] };
      entry.nodeIds.push(node.id);
      map.set(id, entry);
    }
  }
  return [...map.values()].sort((a, b) => a.kind.localeCompare(b.kind));
}

/** Diff graph hiện tại với bản đã lưu (revision diff gọn). */
export function bpmnGraphDiff(
  before: BpmnGraph, after: BpmnGraph,
): { kind: 'add' | 'remove' | 'change'; label: string; nodeId?: string }[] {
  const diff: { kind: 'add' | 'remove' | 'change'; label: string; nodeId?: string }[] = [];
  const beforeNodes = new Map(before.nodes.map((n) => [n.id, n]));
  const afterNodes = new Map(after.nodes.map((n) => [n.id, n]));
  for (const node of after.nodes) {
    const old = beforeNodes.get(node.id);
    if (!old) diff.push({ kind: 'add', label: `+ ${node.label}`, nodeId: node.id });
    else if (JSON.stringify(old) !== JSON.stringify(node)) {
      diff.push({ kind: 'change', label: `~ ${node.label}`, nodeId: node.id });
    }
  }
  for (const node of before.nodes) {
    if (!afterNodes.has(node.id)) diff.push({ kind: 'remove', label: `- ${node.label}` });
  }
  const beforeEdges = new Set(before.edges.map((e) => e.id));
  const afterEdges = new Set(after.edges.map((e) => e.id));
  after.edges.filter((e) => !beforeEdges.has(e.id))
    .forEach((e) => diff.push({ kind: 'add', label: `+ flow ${e.source} → ${e.target}` }));
  before.edges.filter((e) => !afterEdges.has(e.id))
    .forEach((e) => diff.push({ kind: 'remove', label: `- flow ${e.source} → ${e.target}` }));
  return diff;
}
