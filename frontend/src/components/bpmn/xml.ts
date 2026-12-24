// Graph <-> BPMN XML qua bpmn-moddle (MIT, không watermark), kèm DI và
// extension sr:reference. Hỗ trợ subprocess lồng nhau, pool/lane +
// message flow (collaboration), message event, script/DMN task, call
// activity. Graph JSON là schema của mình; XML là bản deploy cho engine.
import { t as tr } from '../../i18n';
import { BpmnModdle, ModdleElement } from 'bpmn-moddle';
import {
  BPMN_ACTIVITY_TYPES, BPMN_CHOREOGRAPHY_TYPES, BPMN_CONVERSATION_TYPES,
  BPMN_DATA_TYPES,
  BPMN_END_TYPES, BPMN_ENGINE_UNSUPPORTED_TYPES, BPMN_MODELING_ONLY_TYPES,
  BPMN_MULTIPLE_TYPES, BPMN_NODE_TYPES, BPMN_START_TYPES, BpmnGraph,
  BpmnNode, BpmnNodeProps, BpmnNodeType, FLOWABLE_BPMN_MODDLE, FORM_MODDLE,
  SLA_MODDLE, SR_MODDLE,
  choreographyParticipants, formatInterfaceOperations, formatIoEntries,
  isBoundary, isContainer, isFlowContainer, isSubProcess, nodeSize,
  parseInterfaceOperations, parseIoEntries, poolOf,
} from './model';
import {
  assignmentTargetProblem, compileAssignmentTarget,
  parseAssignmentTarget,
} from '../assignment/assignmentTarget';

type El = ModdleElement & Record<string, any>; // eslint-disable-line @typescript-eslint/no-explicit-any

const bpmnModdle = () => new BpmnModdle({
  sr: SR_MODDLE, flowable: FLOWABLE_BPMN_MODDLE,
  form: FORM_MODDLE, sla: SLA_MODDLE,
}) as unknown as {
  create: (type: string, attrs?: Record<string, unknown>) => El;
  toXML: (el: El, options?: { format?: boolean }) => Promise<{ xml: string }>;
  fromXML: (xml: string) => Promise<{ rootElement: El }>;
};

/** "amount=amount; total=totalWithVat" -> [{name, variable}] cho delegate. */
export function parseServiceMappings(
  text?: string, output = false,
): Record<string, string>[] {
  if (!text) return [];
  return text.split(/[;\n]/).map((part) => part.trim()).filter(Boolean)
    .map((part): Record<string, string> => {
      const eq = part.indexOf('=');
      const left = (eq >= 0 ? part.slice(0, eq) : part).trim();
      const right = (eq >= 0 ? part.slice(eq + 1) : part).trim();
      return output
        ? { path: left, variable: right, missing: 'ignore', nullValue: 'setToNull' }
        : { name: left, variable: right };
    })
    .filter((mapping) => mapping.variable);
}

/** [{name|path, variable}] (JSON trong sr:*Mapping) -> text "a=b; c=d". */
export function formatServiceMappings(body?: string): string | undefined {
  if (!body) return undefined;
  try {
    const parsed = JSON.parse(body) as Record<string, string>[];
    const text = parsed
      .map((m) => `${m.name || m.path || ''}=${m.variable || ''}`)
      .filter((part) => !part.startsWith('=') && !part.endsWith('='))
      .join('; ');
    return text || undefined;
  } catch {
    return undefined;
  }
}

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
  if (p.decisionServiceKey) attrs.decisionServiceKey = p.decisionServiceKey;
  if (p.notificationKey) attrs.notificationKey = p.notificationKey;
  if (p.customEventKey) attrs.customEventKey = p.customEventKey;
  if (node.type === 'auditTask') {
    attrs.auditTask = 'true';
    if (p.auditType) attrs.auditType = p.auditType;
    if (p.auditSubType) attrs.auditSubType = p.auditSubType;
    if (p.auditContent) attrs.auditContent = p.auditContent;
    if (p.auditCategory) attrs.auditCategory = p.auditCategory;
    if (p.auditPayload) attrs.auditPayload = p.auditPayload;
    if (p.auditCreator) attrs.auditCreator = p.auditCreator;
  }
  if (p.decisionMapping) attrs.decisionMapping = p.decisionMapping;
  if (p.assignmentTarget) attrs.assignmentTarget = p.assignmentTarget;
  if (p.authorityEnforce !== undefined) {
    attrs.authorityEnforce = String(p.authorityEnforce);
  }
  if (p.authorityAmountVariable) {
    attrs.authorityAmountVariable = p.authorityAmountVariable;
  }
  if (p.segregationOfDuties !== undefined) {
    attrs.segregationOfDuties = String(p.segregationOfDuties);
  }
  if (p.documentTemplateKey) {
    attrs.automationKind = 'generateDocument';
    attrs.documentTemplateKey = p.documentTemplateKey;
  } else if (p.automationKind) {
    attrs.automationKind = p.automationKind;
  }
  if (p.documentOutputFormat) {
    attrs.documentOutputFormat = p.documentOutputFormat;
  }
  if (p.documentOutputVariable) {
    attrs.documentOutputVariable = p.documentOutputVariable;
  }
  if (p.documentName) attrs.documentName = p.documentName;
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

  const categoryElements: El[] = [];
  const categories = new Map<string, El>();
  const categoryValueFor = (category: string): El => {
    let value = categories.get(category);
    if (!value) {
      const safe = category.replace(/[^A-Za-z0-9_]/g, '_');
      value = m.create('bpmn:CategoryValue', {
        id: `CategoryValue_${safe}`, value: category,
      });
      categories.set(category, value);
      categoryElements.push(m.create('bpmn:Category', {
        id: `Category_${safe}`, name: category, categoryValue: [value],
      }));
    }
    return value;
  };
  const dataStoreElements: El[] = [];
  const extraRootElements: El[] = [];
  // Participant riêng cho choreography (không dùng chung element với
  // collaboration của pool để tránh trùng id khi serialize).
  const choreoParticipantElements: El[] = [];
  const choreoParticipants = new Map<string, El>();
  const choreoParticipantFor = (name: string): El => {
    let participant = choreoParticipants.get(name);
    if (!participant) {
      participant = m.create('bpmn:Participant', {
        id: `ChoreoParticipant_${name.replace(/[^A-Za-z0-9_]/g, '_')}`,
        name,
      });
      choreoParticipants.set(name, participant);
      choreoParticipantElements.push(participant);
    }
    return participant;
  };

  // bpmn:ItemDefinition dùng chung theo structureRef+isCollection
  // (itemSubjectRef của data object/store/input/output + task io).
  const itemDefinitionElements: El[] = [];
  const itemDefinitions = new Map<string, El>();
  const itemDefinitionFor = (
    structureRef?: string, isCollection?: boolean,
  ): El | undefined => {
    if (!structureRef && !isCollection) return undefined;
    const key = `${structureRef || ''}|${isCollection ? '[]' : ''}`;
    let definition = itemDefinitions.get(key);
    if (!definition) {
      definition = m.create('bpmn:ItemDefinition', {
        id: `Item_${(structureRef || 'collection')
          .replace(/[^A-Za-z0-9_]/g, '_')}${isCollection ? '_collection' : ''}`,
        itemKind: 'Information',
        structureRef: structureRef || undefined,
        isCollection: isCollection || undefined,
      });
      itemDefinitions.set(key, definition);
      itemDefinitionElements.push(definition);
    }
    return definition;
  };
  // bpmn:Interface (root) participant của pool implement; dùng chung
  // theo tên khi nhiều pool cùng interface.
  const interfaceElements: El[] = [];
  const interfaces = new Map<string, El>();
  const interfaceFor = (node: BpmnNode): El | undefined => {
    const operations = parseInterfaceOperations(node.props.interfaceOperations);
    const name = node.props.interfaceName
      || (operations.length ? `${node.label}Interface` : undefined);
    if (!name) return undefined;
    let iface = interfaces.get(name);
    if (!iface) {
      iface = m.create('bpmn:Interface', {
        id: `Interface_${name.replace(/[^A-Za-z0-9_]/g, '_')}`,
        name,
        operations: operations.map((operation) => m.create('bpmn:Operation', {
          id: `Operation_${name.replace(/[^A-Za-z0-9_]/g, '_')}_${
            operation.name.replace(/[^A-Za-z0-9_]/g, '_')}`,
          name: operation.name,
          inMessageRef: operation.inMessage
            ? messageFor(operation.inMessage) : undefined,
          outMessageRef: operation.outMessage
            ? messageFor(operation.outMessage) : undefined,
        })),
      });
      interfaces.set(name, iface);
      interfaceElements.push(iface);
    }
    return iface;
  };
  // Data object/store dùng chung khi nhiều reference cùng dataReference.
  const sharedDataObjects = new Map<string, El>();
  const sharedDataStores = new Map<string, El>();

  /** Multiple event: parse props.eventDefinitions "kind:value; ..." */
  const multipleDefinitions = (node: BpmnNode): El[] => {
    const entries = (node.props.eventDefinitions || '')
      .split(';').map((entry) => entry.trim()).filter(Boolean)
      .map((entry) => {
        const at = entry.indexOf(':');
        return at < 0
          ? { kind: entry.toLowerCase(), value: '' }
          : {
            kind: entry.slice(0, at).trim().toLowerCase(),
            value: entry.slice(at + 1).trim(),
          };
      })
      .filter((entry) => ['message', 'timer', 'signal', 'error',
        'escalation', 'conditional'].includes(entry.kind));
    const effective = entries.length ? entries : [
      { kind: 'message', value: node.props.messageName || 'message' },
      { kind: 'timer', value: node.props.timerDuration || 'PT4H' },
    ];
    return effective.map((entry, index) => {
      const id = `${node.id}_def${index}`;
      switch (entry.kind) {
        case 'timer':
          return m.create('bpmn:TimerEventDefinition', {
            id,
            timeDuration: m.create('bpmn:FormalExpression', {
              body: entry.value || 'PT4H',
            }),
          });
        case 'signal':
          return m.create('bpmn:SignalEventDefinition', {
            id, signalRef: signalFor(entry.value || node.label || node.id),
          });
        case 'error': {
          const error = m.create('bpmn:Error', {
            id: `${id}_error`, name: entry.value || node.label,
            errorCode: entry.value || undefined,
          });
          errorElements.push(error);
          return m.create('bpmn:ErrorEventDefinition', {
            id, errorRef: error,
          });
        }
        case 'escalation':
          return m.create('bpmn:EscalationEventDefinition', {
            id,
            escalationRef: escalationFor(entry.value || node.label || node.id),
          });
        case 'conditional':
          return m.create('bpmn:ConditionalEventDefinition', {
            id,
            condition: m.create('bpmn:FormalExpression', {
              body: entry.value || '',
            }),
          });
        default:
          return m.create('bpmn:MessageEventDefinition', {
            id,
            messageRef: messageFor(entry.value || node.label || node.id),
          });
      }
    });
  };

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
    if (byId[node.id]) return byId[node.id];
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
      case 'userTask': {
        // assignmentTarget compile xuống assignee/candidateGroups;
        // chưa có target thì giữ legacy assignee/candidates nguyên trạng.
        const target = parseAssignmentTarget(p.assignmentTarget);
        const compiled = target ? compileAssignmentTarget(target) : null;
        el = m.create('bpmn:UserTask', {
          id: node.id, name: node.label,
          assignee: compiled ? compiled.assignee : p.assignee || undefined,
          candidateUsers: compiled
            ? compiled.candidateUsers : p.candidateUsers || undefined,
          candidateGroups: compiled
            ? compiled.candidateGroups : p.candidateGroups || undefined,
          dueDate: p.dueDate || undefined,
          priority: p.priority || undefined,
          category: p.category || undefined,
          formKey: p.formKey || undefined,
        });
        break;
      }
      case 'serviceTask':
        el = m.create('bpmn:ServiceTask', {
          id: node.id, name: node.label,
          delegateExpression: p.recordActionKey
            ? '${recordActionTask}'
            : p.documentTemplateKey
              ? '${lifecycleAutomationTask}'
              : '${serviceRegistryTask}',
        });
        break;
      case 'auditTask':
        // Audit task = serviceTask + sr:reference audit*; deploy
        // compiler gắn delegate ${auditTask} (422 khi thiếu type).
        el = m.create('bpmn:ServiceTask', {
          id: node.id, name: node.label,
          delegateExpression: '${auditTask}',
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
      case 'subProcess':
      case 'adHocSubProcess': {
        const children = graph.nodes
          .filter((n) => n.props.parentId === node.id
            && (!isContainer(n.type) || isSubProcess(n.type)))
          .map((child) => createNode(child));
        if (node.type === 'adHocSubProcess' || p.adHoc) {
          // bpmn:adHocSubProcess: ordering Parallel|Sequential (mặc định
          // Parallel), completionCondition, cancelRemainingInstances.
          el = m.create('bpmn:AdHocSubProcess', {
            id: node.id, name: node.label, flowElements: children,
            ordering: p.adHocOrdering === 'sequential'
              ? 'Sequential' : 'Parallel',
            cancelRemainingInstances: p.adHocCancelRemainingInstances,
            completionCondition: p.adHocCompletionCondition
              ? m.create('bpmn:FormalExpression', {
                body: p.adHocCompletionCondition,
              }) : undefined,
            isForCompensation: p.compensation || undefined,
          });
        } else {
          el = m.create(p.transaction ? 'bpmn:Transaction' : 'bpmn:SubProcess', {
            id: node.id, name: node.label, flowElements: children,
            triggeredByEvent: p.eventSubProcess || undefined,
            isForCompensation: p.compensation || undefined,
          });
        }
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
        // Node là bpmn:DataObjectReference; dataReference trỏ DataObject
        // dùng chung (nhiều reference một object), trống tự sinh riêng.
        const objectId = p.dataReference
          ? p.dataReference.replace(/[^A-Za-z0-9_]/g, '_')
          : `${node.id}_object`;
        let dataObject = sharedDataObjects.get(objectId);
        if (!dataObject) {
          dataObject = m.create('bpmn:DataObject', {
            id: objectId, name: p.dataObjectName || node.label,
            isCollection: p.isCollection || undefined,
            itemSubjectRef: itemDefinitionFor(p.itemSubjectRef, p.isCollection),
          });
          sharedDataObjects.set(objectId, dataObject);
        }
        el = m.create('bpmn:DataObjectReference', {
          id: node.id, name: node.label, dataObjectRef: dataObject,
          itemSubjectRef: itemDefinitionFor(p.itemSubjectRef, p.isCollection),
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
      case 'complexGateway':
        el = m.create('bpmn:ComplexGateway', {
          id: node.id, name: node.label,
          activationCondition: p.activationCondition
            ? m.create('bpmn:FormalExpression', {
              body: p.activationCondition,
            }) : undefined,
        });
        break;
      case 'task':
        el = m.create('bpmn:Task', { id: node.id, name: node.label });
        break;
      case 'businessRuleTask':
        // BPMN business rule task (Drools/KIE) — khác dmnTask (serviceTask
        // type=dmn). decisionKey mang ở sr:reference + implementation.
        el = m.create('bpmn:BusinessRuleTask', {
          id: node.id, name: node.label,
          implementation: p.decisionKey || undefined,
        });
        break;
      case 'dataStore': {
        // Node là bpmn:DataStoreReference; dataReference trỏ DataStore
        // dùng chung. isCollection của store nằm ở ItemDefinition
        // (bpmn:DataStore không có attr isCollection).
        const storeId = p.dataReference
          ? p.dataReference.replace(/[^A-Za-z0-9_]/g, '_')
          : `${node.id}_store`;
        let dataStore = sharedDataStores.get(storeId);
        if (!dataStore) {
          dataStore = m.create('bpmn:DataStore', {
            id: storeId, name: p.dataName || node.label,
            capacity: p.capacity && !Number.isNaN(Number(p.capacity))
              ? Number(p.capacity) : undefined,
            isUnlimited: p.capacity ? undefined : true,
            itemSubjectRef: itemDefinitionFor(p.itemSubjectRef, p.isCollection),
          });
          sharedDataStores.set(storeId, dataStore);
          dataStoreElements.push(dataStore);
        }
        el = m.create('bpmn:DataStoreReference', {
          id: node.id, name: node.label, dataStoreRef: dataStore,
          itemSubjectRef: itemDefinitionFor(p.itemSubjectRef, p.isCollection),
          dataState: p.dataState
            ? m.create('bpmn:DataState', { name: p.dataState }) : undefined,
        });
        break;
      }
      case 'dataInput':
        el = m.create('bpmn:DataInput', {
          id: node.id, name: p.dataName || node.label,
          isCollection: p.isCollection || undefined,
          itemSubjectRef: itemDefinitionFor(p.itemSubjectRef, p.isCollection),
          dataState: p.dataState
            ? m.create('bpmn:DataState', { name: p.dataState }) : undefined,
        });
        break;
      case 'dataOutput':
        el = m.create('bpmn:DataOutput', {
          id: node.id, name: p.dataName || node.label,
          isCollection: p.isCollection || undefined,
          itemSubjectRef: itemDefinitionFor(p.itemSubjectRef, p.isCollection),
          dataState: p.dataState
            ? m.create('bpmn:DataState', { name: p.dataState }) : undefined,
        });
        break;
      case 'group':
        el = m.create('bpmn:Group', {
          id: node.id,
          categoryValueRef: p.groupCategory || node.label
            ? categoryValueFor(p.groupCategory || node.label) : undefined,
        });
        break;
      case 'boundaryCancel':
        // Chỉ hợp lệ gắn vào transaction subprocess; cancel luôn interrupting.
        el = m.create('bpmn:BoundaryEvent', {
          id: node.id, name: node.label, cancelActivity: true,
          eventDefinitions: [m.create('bpmn:CancelEventDefinition', {
            id: `${node.id}_cancelDef`,
          })],
        });
        break;
      case 'cancelEnd':
        el = m.create('bpmn:EndEvent', {
          id: node.id, name: node.label,
          eventDefinitions: [m.create('bpmn:CancelEventDefinition', {
            id: `${node.id}_cancelDef`,
          })],
        });
        break;
      case 'multipleStart':
        el = m.create('bpmn:StartEvent', {
          id: node.id, name: node.label,
          isInterrupting: p.cancelActivity === false ? false : undefined,
          eventDefinitions: multipleDefinitions(node),
        });
        break;
      case 'multipleCatch':
      case 'parallelMultipleCatch':
        el = m.create('bpmn:IntermediateCatchEvent', {
          id: node.id, name: node.label,
          parallelMultiple: node.type === 'parallelMultipleCatch'
            ? true : undefined,
          eventDefinitions: multipleDefinitions(node),
        });
        break;
      case 'multipleBoundary':
        el = m.create('bpmn:BoundaryEvent', {
          id: node.id, name: node.label,
          cancelActivity: p.cancelActivity !== false,
          eventDefinitions: multipleDefinitions(node),
        });
        break;
      case 'choreographyTask':
      case 'callChoreography':
      case 'subChoreography': {
        // Band 2 phía: initiating (trên) + non-initiating (dưới);
        // participantRef chứa cả hai, initiatingParticipantRef là band trên.
        const { initiating, nonInitiating } = choreographyParticipants(p);
        const initiatingEl = choreoParticipantFor(initiating);
        const participantRef = nonInitiating && nonInitiating !== initiating
          ? [initiatingEl, choreoParticipantFor(nonInitiating)]
          : [initiatingEl];
        const common = {
          id: node.id, name: node.label,
          participantRef,
          initiatingParticipantRef: initiatingEl,
        };
        if (node.type === 'choreographyTask') {
          el = m.create('bpmn:ChoreographyTask', common);
        } else if (node.type === 'callChoreography') {
          const called = m.create('bpmn:Choreography', {
            id: (p.calledElement || `${node.id}_called`)
              .replace(/[^A-Za-z0-9_]/g, '_'),
            name: p.calledElement || node.label,
            participants: participantRef,
            flowElements: [],
          });
          extraRootElements.push(called);
          el = m.create('bpmn:CallChoreography', {
            ...common, calledChoreographyRef: called,
          });
        } else {
          const children = graph.nodes
            .filter((n) => n.props.parentId === node.id)
            .map((child) => createNode(child));
          el = m.create('bpmn:SubChoreography', {
            ...common, flowElements: children,
          });
        }
        break;
      }
      case 'conversation':
        el = m.create('bpmn:Conversation', {
          id: node.id, name: node.label,
        });
        break;
      case 'subConversation': {
        const children = graph.nodes
          .filter((n) => n.props.parentId === node.id)
          .map((child) => createNode(child));
        el = m.create('bpmn:SubConversation', {
          id: node.id, name: node.label, conversationNodes: children,
        });
        break;
      }
      case 'callConversation': {
        const called = m.create(
          p.globalConversation
            ? 'bpmn:GlobalConversation' : 'bpmn:Collaboration',
          {
            id: (p.calledElement || `${node.id}_called`)
              .replace(/[^A-Za-z0-9_]/g, '_'),
            name: p.calledElement || node.label,
            participants: [],
          },
        );
        extraRootElements.push(called);
        el = m.create('bpmn:CallConversation', {
          id: node.id, name: node.label,
          calledCollaborationRef: called,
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
    // Extension runtime đọc thật: form/sla reference cho user task,
    // sr:service + mapping cho service task (delegate serviceRegistryTask).
    if (p.formKey) {
      extensionValues.push(m.create('form:Reference', { key: p.formKey }));
    }
    if (p.slaKey) {
      extensionValues.push(m.create('sla:Reference', { key: p.slaKey }));
    }
    if (node.type === 'serviceTask' && p.recordActionKey) {
      extensionValues.push(m.create('sr:RecordAction', {
        actionKey: p.recordActionKey,
        targetVariable: p.recordTargetVariable || undefined,
        resultVariable: p.recordResultVariable || undefined,
        inputVariables: p.recordInputVariables || undefined,
        idempotency: p.recordIdempotency || undefined,
      }));
    }
    if (node.type === 'serviceTask' && p.serviceKey
      && !p.documentTemplateKey && !p.recordActionKey) {
      extensionValues.push(m.create('sr:Service', {
        key: p.serviceKey, operation: p.operationKey || undefined,
      }));
      const inputs = parseServiceMappings(p.mappingIn);
      if (inputs.length > 0) {
        extensionValues.push(m.create('sr:InputMapping', {
          body: JSON.stringify(inputs),
        }));
      }
      const outputs = parseServiceMappings(p.mappingOut, true);
      if (outputs.length > 0) {
        extensionValues.push(m.create('sr:OutputMapping', {
          body: JSON.stringify(outputs),
        }));
      }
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
      && !['pool', 'lane', 'dataObject', 'textAnnotation', 'dataStore',
        'dataInput', 'dataOutput', 'group', 'conversation',
        'subConversation', 'callConversation'].includes(node.type)) {
      el.loopCharacteristics = m.create('bpmn:MultiInstanceLoopCharacteristics', {
        isSequential: p.multiInstance === 'sequential',
        collection: p.miCollection || undefined,
        elementVariable: p.miElementVariable || undefined,
        completionCondition: p.miCompletionCondition
          ? m.create('bpmn:FormalExpression', { body: p.miCompletionCondition })
          : undefined,
      });
    } else if (p.loopType === 'standard'
      && BPMN_ACTIVITY_TYPES.includes(node.type)) {
      // Standard loop loại trừ MI: chỉ một loopCharacteristics/activity.
      const maximum = Number(p.loopMaximum);
      el.loopCharacteristics = m.create('bpmn:StandardLoopCharacteristics', {
        testBefore: p.loopTestBefore,
        loopMaximum: p.loopMaximum && Number.isInteger(maximum) && maximum > 0
          ? maximum : undefined,
        loopCondition: p.loopCondition
          ? m.create('bpmn:FormalExpression', { body: p.loopCondition })
          : undefined,
      });
    }
    // ioSpecification cấp activity (task/subprocess/call): dataInput/
    // dataOutput riêng của activity + input/output set tham chiếu chúng;
    // itemSubjectRef -> bpmn:ItemDefinition dùng chung.
    if (BPMN_ACTIVITY_TYPES.includes(node.type)
      && (p.ioDataInputs || p.ioDataOutputs)) {
      const ioElement = (
        entry: ReturnType<typeof parseIoEntries>[number], kind: string,
      ) => m.create(kind === 'in' ? 'bpmn:DataInput' : 'bpmn:DataOutput', {
        id: `${node.id}_${kind}_${
          entry.name.replace(/[^A-Za-z0-9_]/g, '_')}`,
        name: entry.name,
        isCollection: entry.isCollection || undefined,
        itemSubjectRef: itemDefinitionFor(
          entry.itemSubjectRef, entry.isCollection,
        ),
      });
      const inputs = parseIoEntries(p.ioDataInputs)
        .map((entry) => ioElement(entry, 'in'));
      const outputs = parseIoEntries(p.ioDataOutputs)
        .map((entry) => ioElement(entry, 'out'));
      if (inputs.length || outputs.length) {
        el.ioSpecification = m.create('bpmn:InputOutputSpecification', {
          id: `${node.id}_ioSpecification`,
          dataInputs: inputs.length ? inputs : undefined,
          dataOutputs: outputs.length ? outputs : undefined,
          inputSets: inputs.length ? [m.create('bpmn:InputSet', {
            id: `${node.id}_inputSet`, dataInputRefs: inputs,
          })] : undefined,
          outputSets: outputs.length ? [m.create('bpmn:OutputSet', {
            id: `${node.id}_outputSet`, dataOutputRefs: outputs,
          })] : undefined,
        });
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

  // Participant của pool dựng sớm (multiplicity/interface) để
  // conversationLink/messageFlow chạm pool resolve được; processRef
  // gắn ở phần collaboration bên dưới.
  const pools = graph.nodes.filter((n) => n.type === 'pool');
  const poolParticipants = pools.map((pool) => {
    const min = Number(pool.props.participantMultiplicityMin);
    const max = Number(pool.props.participantMultiplicityMax);
    const hasMultiplicity = (pool.props.participantMultiplicityMin
      && Number.isInteger(min) && min >= 0)
      || (pool.props.participantMultiplicityMax
        && Number.isInteger(max) && max >= 0);
    const iface = interfaceFor(pool);
    const participant = m.create('bpmn:Participant', {
      id: pool.id, name: pool.label,
      interfaceRef: iface ? [iface] : undefined,
      participantMultiplicity: hasMultiplicity
        ? m.create('bpmn:ParticipantMultiplicity', {
          minimum: pool.props.participantMultiplicityMin
            && Number.isInteger(min) ? min : undefined,
          maximum: pool.props.participantMultiplicityMax
            && Number.isInteger(max) ? max : undefined,
        }) : undefined,
    });
    byId[pool.id] = participant;
    return participant;
  });

  // Node cấp process: không phải pool/lane/artifact, không nằm trong
  // flow container (subProcess/subChoreography/subConversation).
  // Choreography/conversation/data IO sống ở root riêng (xem dưới).
  const parentType = (node: BpmnNode) => graph.nodes
    .find((n) => n.id === node.props.parentId)?.type;
  const inFlowContainer = (node: BpmnNode) => {
    const parent = parentType(node);
    return parent !== undefined && isFlowContainer(parent);
  };
  const artifactNodes = graph.nodes.filter(
    (n) => n.type === 'textAnnotation' || n.type === 'dataObject'
      || n.type === 'group',
  );
  const choreoNodes = graph.nodes.filter(
    (n) => BPMN_CHOREOGRAPHY_TYPES.includes(n.type) && !inFlowContainer(n),
  );
  const conversationNodes = graph.nodes.filter(
    (n) => BPMN_CONVERSATION_TYPES.includes(n.type) && !inFlowContainer(n),
  );
  const dataIoNodes = graph.nodes.filter(
    (n) => n.type === 'dataInput' || n.type === 'dataOutput',
  );
  const topNodes = graph.nodes.filter((n) => n.type !== 'pool' && n.type !== 'lane'
    && n.type !== 'textAnnotation' && n.type !== 'group'
    && !BPMN_CHOREOGRAPHY_TYPES.includes(n.type)
    && !BPMN_CONVERSATION_TYPES.includes(n.type)
    && n.type !== 'dataInput' && n.type !== 'dataOutput'
    && !inFlowContainer(n));
  const flowElements: El[] = topNodes.map((node) => createNode(node));
  const choreoElements: El[] = choreoNodes.map((node) => createNode(node));
  const conversationElements: El[] = conversationNodes
    .map((node) => createNode(node));
  const dataInputElements: El[] = dataIoNodes
    .filter((n) => n.type === 'dataInput').map((node) => createNode(node));
  const dataOutputElements: El[] = dataIoNodes
    .filter((n) => n.type === 'dataOutput').map((node) => createNode(node));
  const artifacts: El[] = artifactNodes
    .filter((n) => n.type === 'textAnnotation' || n.type === 'group')
    .map((node) => createNode(node));
  for (const node of artifactNodes.filter((n) => n.type === 'dataObject')) {
    const object = byId[node.id]?._dataObject;
    if (object && !flowElements.includes(object)) flowElements.push(object);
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

  // Sequence flow thuộc process, flow container chứa source, hoặc
  // choreography; cạnh giữa conversation node là conversationLink.
  const containerFlows = new Map<string, El[]>();
  const choreoFlows: El[] = [];
  const conversationLinks: El[] = [];
  // conversationLink: kind tường minh, hoặc legacy association/sequence
  // giữa conversation với conversation/participant (pool).
  const isConversationEdge = (edge: {
    source: string; target: string; kind?: string;
  }) => {
    if (edge.kind === 'conversationLink') return true;
    const sourceType = nodeById[edge.source]?.type;
    const targetType = nodeById[edge.target]?.type;
    if (sourceType === undefined || targetType === undefined) return false;
    const conversationSide = (type: BpmnNodeType) =>
      BPMN_CONVERSATION_TYPES.includes(type);
    return (conversationSide(sourceType)
      && (conversationSide(targetType) || targetType === 'pool'))
      || (conversationSide(targetType) && sourceType === 'pool');
  };
  for (const edge of graph.edges) {
    if (edge.kind === 'message') continue;
    const source = byId[edge.source];
    const target = byId[edge.target];
    if (!source || !target) continue;
    if (isConversationEdge(edge)) {
      const link = m.create('bpmn:ConversationLink', {
        id: edge.id, name: edge.label || undefined,
        sourceRef: source, targetRef: target,
      });
      conversationLinks.push(link);
      edgeDi(edge.id, link, edge.source, edge.target, edge.waypoints);
      continue;
    }
    if (edge.kind === 'association') continue;
    const flow = m.create('bpmn:SequenceFlow', {
      id: edge.id, name: edge.label || undefined,
      sourceRef: source, targetRef: target,
    });
    if (edge.condition) {
      flow.conditionExpression = m.create('bpmn:FormalExpression', {
        body: edge.condition,
      });
    }
    source.outgoing = source.outgoing || [];
    target.incoming = target.incoming || [];
    source.outgoing.push(flow);
    target.incoming.push(flow);
    const parentId = nodeById[edge.source]?.props.parentId;
    const parentNodeType = parentId ? nodeById[parentId]?.type : undefined;
    if (parentId && (parentNodeType !== undefined
      && (isSubProcess(parentNodeType)
        || parentNodeType === 'subChoreography'))) {
      containerFlows.set(parentId, [...(containerFlows.get(parentId) || []), flow]);
    } else if (BPMN_CHOREOGRAPHY_TYPES.includes(nodeById[edge.source].type)) {
      choreoFlows.push(flow);
    } else {
      flowElements.push(flow);
    }
    edgeDi(edge.id, flow, edge.source, edge.target, edge.waypoints);
  }
  for (const [containerId, flows] of containerFlows) {
    if (byId[containerId]) byId[containerId].flowElements.push(...flows);
  }

  // Association: data <-> activity thành dataInput/OutputAssociation
  // trên activity; còn lại (annotation/group) là bpmn:Association.
  const ACTIVITY_TYPES: BpmnNodeType[] = [
    'userTask', 'serviceTask', 'scriptTask', 'dmnTask', 'callActivity',
    'sendTask', 'receiveTask', 'manualTask', 'task', 'businessRuleTask',
    'auditTask',
    'subProcess', 'adHocSubProcess',
  ];
  for (const edge of graph.edges.filter((e) => e.kind === 'association')) {
    if (isConversationEdge(edge)) continue;
    const source = byId[edge.source];
    const target = byId[edge.target];
    if (!source || !target) continue;
    const sourceType = nodeById[edge.source].type;
    const targetType = nodeById[edge.target].type;
    const dataNode = BPMN_DATA_TYPES.includes(sourceType)
      ? nodeById[edge.source]
      : BPMN_DATA_TYPES.includes(targetType) ? nodeById[edge.target] : null;
    const activityNode = ACTIVITY_TYPES.includes(sourceType)
      ? nodeById[edge.source]
      : ACTIVITY_TYPES.includes(targetType) ? nodeById[edge.target] : null;
    if (dataNode && activityNode) {
      const activity = byId[activityNode.id];
      const data = byId[dataNode.id];
      const isInput = dataNode.type === 'dataInput'
        || (dataNode.type !== 'dataOutput' && edge.source === dataNode.id);
      const association = m.create(
        isInput ? 'bpmn:DataInputAssociation' : 'bpmn:DataOutputAssociation',
        isInput
          ? { id: edge.id, sourceRef: [data] }
          : { id: edge.id, targetRef: data },
      );
      if (isInput) {
        activity.dataInputAssociations = [
          ...(activity.dataInputAssociations || []), association,
        ];
      } else {
        activity.dataOutputAssociations = [
          ...(activity.dataOutputAssociations || []), association,
        ];
      }
      edgeDi(edge.id, association, edge.source, edge.target, edge.waypoints);
      continue;
    }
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
        .filter((n) => n.props.parentId === lane.id && byId[n.id]
          && !BPMN_CHOREOGRAPHY_TYPES.includes(n.type)
          && !BPMN_CONVERSATION_TYPES.includes(n.type)
          && !['dataInput', 'dataOutput', 'group', 'textAnnotation']
            .includes(n.type))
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
    // Data input/output cấp process (ioSpecification + input/output set).
    ioSpecification: dataInputElements.length || dataOutputElements.length
      ? m.create('bpmn:InputOutputSpecification', {
        id: `${key}_ioSpecification`,
        dataInputs: dataInputElements,
        dataOutputs: dataOutputElements,
        inputSets: dataInputElements.length ? [m.create('bpmn:InputSet', {
          id: `${key}_inputSet`, dataInputRefs: dataInputElements,
        })] : undefined,
        outputSets: dataOutputElements.length ? [m.create('bpmn:OutputSet', {
          id: `${key}_outputSet`, dataOutputRefs: dataOutputElements,
        })] : undefined,
      }) : undefined,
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
  const extraProcesses: El[] = [];
  const choreoMessageFlows: El[] = [];
  let collaboration: El | undefined;
  if (pools.length || conversationElements.length || conversationLinks.length
    || graph.edges.some((e) => e.kind === 'message')) {
    const participants = poolParticipants;
    pools.forEach((pool, index) => {
      if (index === 0) {
        participants[index].processRef = process;
      } else {
        const processRef = m.create('bpmn:Process', {
          id: `${key}_${pool.id}`, name: pool.label, isExecutable: false,
          flowElements: [],
        });
        extraProcesses.push(processRef);
        participants[index].processRef = processRef;
      }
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
      // Message flow chạm choreography activity thuộc choreography.
      if (BPMN_CHOREOGRAPHY_TYPES.includes(nodeById[edge.source]?.type)
        || BPMN_CHOREOGRAPHY_TYPES.includes(nodeById[edge.target]?.type)) {
        choreoMessageFlows.push(flow);
      } else {
        messageFlows.push(flow);
      }
      edgeDi(edge.id, flow, edge.source, edge.target, edge.waypoints);
    }
    // Conversation node gắn participant của pool cùng tên/id
    // (participantName có thể là danh sách cách nhau dấu phẩy).
    for (const node of graph.nodes.filter(
      (n) => BPMN_CONVERSATION_TYPES.includes(n.type),
    )) {
      const names = (node.props.participantName || '')
        .split(',').map((value) => value.trim()).filter(Boolean);
      const refs = names
        .map((name) => participants.find(
          (candidate) => candidate.name === name || candidate.id === name,
        ))
        .filter(Boolean) as El[];
      if (refs.length && byId[node.id]) {
        byId[node.id].participantRef = refs;
      }
    }
    // Global conversation: collaboration chứa conversation là
    // bpmn:GlobalConversation (diagram conversation toàn cục).
    const isGlobalConversation = graph.nodes.some(
      (n) => (n.type === 'conversation' || n.type === 'subConversation')
        && n.props.globalConversation,
    );
    collaboration = m.create(
      isGlobalConversation
        ? 'bpmn:GlobalConversation' : 'bpmn:Collaboration', {
        id: 'Collaboration_1', participants, messageFlows,
        conversations: conversationElements.length
          ? conversationElements : undefined,
        conversationLinks: conversationLinks.length
          ? conversationLinks : undefined,
      },
    );
  }

  // Choreography task messageFlowRef: flow chạm task, hoặc tự sinh
  // message flow initiating -> non-initiating participant theo
  // messageName (đúng ngữ nghĩa choreography, không cần vẽ edge).
  for (const node of graph.nodes.filter(
    (n) => n.type === 'choreographyTask',
  )) {
    const el = byId[node.id];
    if (!el) continue;
    const touching = choreoMessageFlows.filter(
      (flow) => flow.sourceRef === el || flow.targetRef === el,
    );
    if (touching.length) {
      el.messageFlowRef = touching;
    } else if (node.props.messageName) {
      const { initiating, nonInitiating } = choreographyParticipants(
        node.props,
      );
      const flow = m.create('bpmn:MessageFlow', {
        id: `${node.id}_messageFlow`,
        name: node.props.messageName,
        sourceRef: choreoParticipantFor(initiating),
        targetRef: choreoParticipantFor(nonInitiating || initiating),
        messageRef: messageFor(node.props.messageName),
      });
      choreoMessageFlows.push(flow);
      el.messageFlowRef = [flow];
    }
  }

  // Conversation messageFlowRef: các message flow được nhóm
  // (exchange chạy thật trong process/collaboration; conversation
  // chỉ là lớp nhóm theo BPMN 2.0.2 clause 9.4).
  for (const node of graph.nodes.filter(
    (n) => n.type === 'conversation' || n.type === 'subConversation',
  )) {
    const el = byId[node.id];
    if (!el || !node.props.messageFlowRefs) continue;
    const ids = node.props.messageFlowRefs.split(/[,;\s]+/)
      .map((value) => value.trim()).filter(Boolean);
    const flows = [...messageFlows, ...choreoMessageFlows]
      .filter((flow) => ids.includes(flow.id as string));
    if (flows.length) el.messageFlowRefs = flows;
  }

  // Choreography là root element riêng; canvas có toggle lọc riêng
  // choreography/conversation (diagram.ts setDiagramFilter).
  const choreography = choreoElements.length || choreoFlows.length
    ? m.create('bpmn:Choreography', {
      id: `${key}_choreography`, name: `${name || key} choreography`,
      participants: choreoParticipantElements,
      messageFlows: choreoMessageFlows.length
        ? choreoMessageFlows : undefined,
      flowElements: [...choreoElements, ...choreoFlows],
    }) : undefined;

  const plane = m.create('bpmndi:BPMNPlane', {
    id: 'Plane_1', bpmnElement: collaboration || process,
    planeElement: [
      ...graph.nodes.filter((n) => byId[n.id]).map((n) => m.create(
        'bpmndi:BPMNShape', {
          id: `${n.id}_di`, bpmnElement: byId[n.id],
          isExpanded: isFlowContainer(n.type)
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
      ...(choreography ? [choreography] : []),
      process, ...extraProcesses, ...errorElements, ...messageElements,
      ...signalElements, ...escalationElements, ...dataStoreElements,
      ...categoryElements, ...interfaceElements, ...itemDefinitionElements,
      ...extraRootElements,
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
  'bpmn:BusinessRuleTask': 'businessRuleTask',
  'bpmn:Task': 'task',
  'bpmn:ComplexGateway': 'complexGateway',
  'bpmn:DataStoreReference': 'dataStore',
  'bpmn:DataInput': 'dataInput',
  'bpmn:DataOutput': 'dataOutput',
  'bpmn:Group': 'group',
  'bpmn:ChoreographyTask': 'choreographyTask',
  'bpmn:SubChoreography': 'subChoreography',
  'bpmn:CallChoreography': 'callChoreography',
  'bpmn:Conversation': 'conversation',
  'bpmn:SubConversation': 'subConversation',
  'bpmn:CallConversation': 'callConversation',
  'bpmn:CallActivity': 'callActivity',
  'bpmn:SubProcess': 'subProcess',
  'bpmn:AdHocSubProcess': 'adHocSubProcess',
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
  // Choreography/conversation diagram có thể không có process.
  const hasChoreography = (definitions.rootElements || [])
    .some((el: El) => el.$type === 'bpmn:Choreography');
  if (!process && !hasChoreography
    && !(definitions.rootElements || [])
      .some((el: El) => el.$type === 'bpmn:Collaboration'
        || el.$type === 'bpmn:GlobalConversation')) {
    throw new Error(tr('bpmn.xMLHasNoBpmnProcess'));
  }
  const collaboration = (definitions.rootElements || [])
    .find((el: El) => el.$type === 'bpmn:Collaboration'
      || el.$type === 'bpmn:GlobalConversation');
  const isGlobalConversationRoot =
    collaboration?.$type === 'bpmn:GlobalConversation';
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
    const poolProps: BpmnNodeProps = {};
    const multiplicity = participant.participantMultiplicity;
    if (multiplicity?.minimum != null) {
      poolProps.participantMultiplicityMin = String(multiplicity.minimum);
    }
    if (multiplicity?.maximum != null) {
      poolProps.participantMultiplicityMax = String(multiplicity.maximum);
    }
    const iface = participant.interfaceRef?.[0];
    if (iface) {
      poolProps.interfaceName = iface.name || undefined;
      poolProps.interfaceOperations = formatInterfaceOperations(
        (iface.operations || []).map((operation: El) => ({
          name: operation.name || operation.id,
          inMessage: operation.inMessageRef?.name || undefined,
          outMessage: operation.outMessageRef?.name || undefined,
        })),
      );
    }
    graph.nodes.push({
      id: participant.id, type: 'pool',
      label: participant.name || 'Pool',
      x: Math.round(bounds.x), y: Math.round(bounds.y),
      w: bounds.width ? Math.round(bounds.width) : undefined,
      h: bounds.height ? Math.round(bounds.height) : undefined,
      props: poolProps,
    });
  }
  const poolId = graph.nodes.find((n) => n.type === 'pool')?.id;
  for (const laneSet of process?.laneSets || []) {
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
      const isMultiple = (el.eventDefinitions || []).length > 1
        || el.parallelMultiple === true;
      let type = XML_TYPE_MAP[el.$type];
      if (el.$type === 'bpmn:StartEvent') {
        type = isMultiple ? 'multipleStart'
          : eventDefinition?.$type === 'bpmn:MessageEventDefinition'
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
        type = isMultiple
          ? (el.parallelMultiple ? 'parallelMultipleCatch' : 'multipleCatch')
          : eventDefinition?.$type === 'bpmn:TimerEventDefinition'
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
              ? 'compensateEnd'
              : eventDefinition.$type === 'bpmn:CancelEventDefinition'
                ? 'cancelEnd' : 'endEvent';
      }
      if (el.$type === 'bpmn:BoundaryEvent') {
        type = isMultiple ? 'multipleBoundary'
          : eventDefinition?.$type === 'bpmn:ErrorEventDefinition'
            ? 'boundaryError'
            : eventDefinition?.$type === 'bpmn:MessageEventDefinition'
              ? 'boundaryMessage'
              : eventDefinition?.$type === 'bpmn:CompensateEventDefinition'
                ? 'boundaryCompensation'
                : eventDefinition?.$type === 'bpmn:CancelEventDefinition'
                  ? 'boundaryCancel'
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
        props.decisionServiceKey = reference.decisionServiceKey || undefined;
        props.notificationKey = reference.notificationKey || undefined;
        props.customEventKey = reference.customEventKey || undefined;
        props.auditType = reference.auditType || undefined;
        props.auditSubType = reference.auditSubType || undefined;
        props.auditContent = reference.auditContent || undefined;
        props.auditCategory = reference.auditCategory || undefined;
        props.auditPayload = reference.auditPayload || undefined;
        props.auditCreator = reference.auditCreator || undefined;
        props.decisionMapping = reference.decisionMapping || undefined;
        props.assignmentTarget = reference.assignmentTarget || undefined;
        if (reference.authorityEnforce != null) {
          props.authorityEnforce = reference.authorityEnforce === 'true';
        }
        props.authorityAmountVariable =
          reference.authorityAmountVariable || undefined;
        if (reference.segregationOfDuties != null) {
          props.segregationOfDuties = reference.segregationOfDuties === 'true';
        }
        props.automationKind = reference.automationKind
          === 'generateDocument' ? 'generateDocument' : undefined;
        props.documentTemplateKey =
          reference.documentTemplateKey || undefined;
        props.documentOutputFormat = ['word', 'pdf', 'text']
          .includes(reference.documentOutputFormat)
          ? reference.documentOutputFormat : undefined;
        props.documentOutputVariable =
          reference.documentOutputVariable || undefined;
        props.documentName = reference.documentName || undefined;
      }
      const recordActionEl = el.extensionElements?.values
        ?.find((value: El) => value.$type === 'sr:RecordAction');
      if (recordActionEl) {
        props.recordActionKey = recordActionEl.actionKey || undefined;
        props.recordTargetVariable =
          recordActionEl.targetVariable || undefined;
        props.recordResultVariable =
          recordActionEl.resultVariable || undefined;
        props.recordInputVariables =
          recordActionEl.inputVariables || undefined;
        props.recordIdempotency =
          recordActionEl.idempotency || undefined;
      }
      const formRef = el.extensionElements?.values
        ?.find((value: El) => value.$type === 'form:Reference');
      if (formRef?.key) props.formKey = formRef.key;
      const slaRef = el.extensionElements?.values
        ?.find((value: El) => value.$type === 'sla:Reference');
      if (slaRef?.key) props.slaKey = slaRef.key;
      const serviceEl = el.extensionElements?.values
        ?.find((value: El) => value.$type === 'sr:Service');
      if (serviceEl) {
        props.serviceKey = props.serviceKey || serviceEl.key || undefined;
        props.operationKey = props.operationKey
          || serviceEl.operation || undefined;
        const inEl = el.extensionElements?.values
          ?.find((value: El) => value.$type === 'sr:InputMapping');
        const outEl = el.extensionElements?.values
          ?.find((value: El) => value.$type === 'sr:OutputMapping');
        props.mappingIn = formatServiceMappings(inEl?.body);
        props.mappingOut = formatServiceMappings(outEl?.body);
      }
      if (type === 'userTask') {
        props.assignee = el.assignee || undefined;
        props.candidateUsers = el.candidateUsers || undefined;
        props.candidateGroups = el.candidateGroups || undefined;
        props.dueDate = el.dueDate || undefined;
        props.priority = el.priority || undefined;
        props.category = el.category || undefined;
        props.formKey = props.formKey || el.formKey || undefined;
      }
      props.documentation = el.documentation?.[0]?.text || undefined;
      const listeners = (el.extensionElements?.values || [])
        .filter((v: El) => v.$type?.includes('Listener'))
        .map((v: El) => `${v.event || 'create'}:${v.class || v.expression || v.delegateExpression || ''}`);
      if (listeners.length) props.listeners = listeners.join('\n');
      if (el.loopCharacteristics?.$type
        === 'bpmn:StandardLoopCharacteristics') {
        props.loopType = 'standard';
        props.loopCondition = el.loopCharacteristics.loopCondition?.body
          || undefined;
        props.loopMaximum = el.loopCharacteristics.loopMaximum != null
          ? String(el.loopCharacteristics.loopMaximum) : undefined;
        if (typeof el.loopCharacteristics.testBefore === 'boolean') {
          props.loopTestBefore = el.loopCharacteristics.testBefore;
        }
      } else if (el.loopCharacteristics) {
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
        props.isCollection = el.dataObjectRef?.isCollection
          || el.itemSubjectRef?.isCollection || undefined;
        props.itemSubjectRef = el.itemSubjectRef?.structureRef
          || el.dataObjectRef?.itemSubjectRef?.structureRef || undefined;
        if (el.dataObjectRef?.id && el.dataObjectRef.id !== `${el.id}_object`) {
          props.dataReference = el.dataObjectRef.id;
        }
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
      if (reference?.auditTask === 'true') {
        type = 'auditTask';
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
      if (type === 'complexGateway') {
        props.activationCondition = el.activationCondition?.body || undefined;
      }
      if (type === 'businessRuleTask') {
        props.decisionKey = props.decisionKey || el.implementation || undefined;
      }
      if (type === 'dataStore') {
        props.dataName = el.dataStoreRef?.name || el.name || undefined;
        props.dataState = el.dataState?.name || undefined;
        props.capacity = el.dataStoreRef?.capacity != null
          ? String(el.dataStoreRef.capacity) : undefined;
        props.isCollection = el.itemSubjectRef?.isCollection
          || el.dataStoreRef?.itemSubjectRef?.isCollection || undefined;
        props.itemSubjectRef = el.itemSubjectRef?.structureRef
          || el.dataStoreRef?.itemSubjectRef?.structureRef || undefined;
        if (el.dataStoreRef?.id && el.dataStoreRef.id !== `${el.id}_store`) {
          props.dataReference = el.dataStoreRef.id;
        }
      }
      if (type === 'dataInput' || type === 'dataOutput') {
        props.dataName = el.name || undefined;
        props.isCollection = el.isCollection
          || el.itemSubjectRef?.isCollection || undefined;
        props.itemSubjectRef = el.itemSubjectRef?.structureRef || undefined;
        props.dataState = el.dataState?.name || undefined;
      }
      // ioSpecification cấp activity -> text ioDataInputs/ioDataOutputs.
      if (el.ioSpecification && BPMN_ACTIVITY_TYPES.includes(type)) {
        const ioEntry = (io: El) => ({
          name: io.name || io.id,
          itemSubjectRef: io.itemSubjectRef?.structureRef || undefined,
          isCollection: io.isCollection
            || io.itemSubjectRef?.isCollection || undefined,
        });
        props.ioDataInputs = formatIoEntries(
          (el.ioSpecification.dataInputs || []).map(ioEntry),
        );
        props.ioDataOutputs = formatIoEntries(
          (el.ioSpecification.dataOutputs || []).map(ioEntry),
        );
      }
      if (type === 'group') {
        props.groupCategory = el.categoryValueRef?.value || undefined;
      }
      if (BPMN_MULTIPLE_TYPES.includes(type)) {
        const describe = (definition: El): string | null => {
          switch (definition.$type) {
            case 'bpmn:MessageEventDefinition':
              return `message:${definition.messageRef?.name || ''}`;
            case 'bpmn:TimerEventDefinition':
              return `timer:${definition.timeDuration?.body
                || definition.timeDate?.body
                || definition.timeCycle?.body || ''}`;
            case 'bpmn:SignalEventDefinition':
              return `signal:${definition.signalRef?.name || ''}`;
            case 'bpmn:ErrorEventDefinition':
              return `error:${definition.errorRef?.errorCode
                || definition.errorRef?.name || ''}`;
            case 'bpmn:EscalationEventDefinition':
              return `escalation:${definition.escalationRef?.escalationCode
                || definition.escalationRef?.name || ''}`;
            case 'bpmn:ConditionalEventDefinition':
              return `conditional:${definition.condition?.body || ''}`;
            default:
              return null;
          }
        };
        const described = (el.eventDefinitions || [])
          .map(describe).filter(Boolean);
        if (described.length) props.eventDefinitions = described.join('; ');
      }
      if (BPMN_CHOREOGRAPHY_TYPES.includes(type)) {
        const initiating = el.initiatingParticipantRef?.name
          || el.participantRef?.[0]?.name || undefined;
        const nonInitiating = (el.participantRef || [])
          .map((participant: El) => participant.name)
          .find((name: string) => name && name !== initiating);
        props.participantName = initiating;
        props.initiatingParticipantName = initiating;
        props.nonInitiatingParticipantName = nonInitiating || undefined;
        const messageFlow = el.messageFlowRef?.[0];
        if (messageFlow) {
          props.messageName = messageFlow.messageRef?.name
            || messageFlow.name || undefined;
        }
        if (type === 'callChoreography') {
          props.calledElement = el.calledChoreographyRef?.name
            || el.calledChoreographyRef?.id || undefined;
        }
      }
      if (BPMN_CONVERSATION_TYPES.includes(type)) {
        const names = (el.participantRef || [])
          .map((participant: El) => participant.name).filter(Boolean);
        props.participantName = names.length ? names.join(', ') : undefined;
        const groupedFlows = (el.messageFlowRefs || el.messageFlowRef || [])
          .map((flow: El) => flow.id).filter(Boolean);
        props.messageFlowRefs = groupedFlows.length
          ? groupedFlows.join(', ') : undefined;
        if (type === 'callConversation') {
          props.calledElement = el.calledCollaborationRef?.name
            || el.calledCollaborationRef?.id || undefined;
          if (el.calledCollaborationRef?.$type
            === 'bpmn:GlobalConversation') {
            props.globalConversation = true;
          }
        } else if (isGlobalConversationRoot) {
          props.globalConversation = true;
        }
      }
      if (BPMN_CHOREOGRAPHY_TYPES.includes(type)
        || BPMN_CONVERSATION_TYPES.includes(type)) {
        if (type === 'subChoreography' || type === 'subConversation') {
          props.expanded = diExpanded[el.id as string] !== false;
        }
      }
      // Data association trên activity -> association edge data <-> task.
      for (const association of el.dataInputAssociations || []) {
        for (const sourceRef of association.sourceRef || []) {
          graph.edges.push({
            id: association.id as string, source: sourceRef.id as string,
            target: el.id as string, kind: 'association',
            waypoints: diWaypoints[association.id as string],
          });
        }
      }
      for (const association of el.dataOutputAssociations || []) {
        if (association.targetRef) {
          graph.edges.push({
            id: association.id as string, source: el.id as string,
            target: association.targetRef.id as string, kind: 'association',
            waypoints: diWaypoints[association.id as string],
          });
        }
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
      if (isSubProcess(type)) {
        props.expanded = diExpanded[el.id as string] !== false;
        props.compensation = el.isForCompensation || undefined;
      }
      if (type === 'subProcess') {
        props.eventSubProcess = el.triggeredByEvent || undefined;
        props.transaction = el.$type === 'bpmn:Transaction' || undefined;
      }
      if (type === 'adHocSubProcess') {
        props.adHoc = true;
        props.adHocOrdering = el.ordering === 'Sequential'
          ? 'sequential' : 'parallel';
        props.adHocCompletionCondition = el.completionCondition?.body
          || undefined;
        if (typeof el.cancelRemainingInstances === 'boolean') {
          props.adHocCancelRemainingInstances = el.cancelRemainingInstances;
        }
      }
      graph.nodes.push({
        id: el.id as string, type,
        label: el.name || props.groupCategory || BPMN_NODE_TYPES[type].label,
        x: Math.round(bounds.x), y: Math.round(bounds.y),
        w: (isContainer(type) || type === 'group') && bounds.width
          ? Math.round(bounds.width) : undefined,
        h: (isContainer(type) || type === 'group') && bounds.height
          ? Math.round(bounds.height) : undefined,
        props,
      });
      if (isSubProcess(type) || type === 'subChoreography') {
        readElements(el.flowElements || [], el.id as string);
      }
      if (type === 'subConversation') {
        readElements(el.conversationNodes || [], el.id as string);
      }
    }
  };
  for (const artifact of process?.artifacts || []) {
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
    } else if (artifact.$type === 'bpmn:Group') {
      readElements([artifact]);
    } else if (artifact.$type === 'bpmn:Association'
      && artifact.sourceRef && artifact.targetRef) {
      graph.edges.push({
        id: artifact.id as string, source: artifact.sourceRef.id as string,
        target: artifact.targetRef.id as string, kind: 'association',
        waypoints: diWaypoints[artifact.id as string],
      });
    }
  }
  const contractVars = (process?.extensionElements?.values || [])
    .filter((v: El) => typeof v.key === 'string' && v.key.startsWith('variable:'))
    .map((v: El) => ({
      name: v.key.slice('variable:'.length),
      type: v.dataObjectKey || undefined,
    }));
  if (contractVars.length) graph.variables = contractVars;
  const laneAssignments = new Map<string, string>();
  // Lane đọc trước cần map; chạy lại phần lane nếu map chưa có lúc đọc.
  readElements(process?.flowElements || []);
  // Data input/output cấp process nằm trong ioSpecification.
  readElements([
    ...(process?.ioSpecification?.dataInputs || []),
    ...(process?.ioSpecification?.dataOutputs || []),
  ]);
  // Choreography là root riêng; conversation nằm trong collaboration.
  const choreography = (definitions.rootElements || [])
    .find((el: El) => el.$type === 'bpmn:Choreography'
      && (el.flowElements || []).length > 0);
  if (choreography) readElements(choreography.flowElements || []);
  readElements(collaboration?.conversations || []);
  for (const link of collaboration?.conversationLinks || []) {
    if (link.sourceRef && link.targetRef) {
      graph.edges.push({
        id: link.id as string, source: link.sourceRef.id as string,
        target: link.targetRef.id as string, label: link.name || undefined,
        kind: 'conversationLink',
        waypoints: diWaypoints[link.id as string],
      });
    }
  }
  for (const laneSet of process?.laneSets || []) {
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
  for (const flow of [...(collaboration?.messageFlows || []),
    ...(choreography?.messageFlows || [])]) {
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

/**
 * Cú pháp điều kiện cơ bản phía client (backend kiểm đầy đủ): một
 * wrapper ${...} khép kín, không rỗng, không kết thúc bằng toán tử,
 * không toán tử đôi sai (>>==, ===), ngoặc/nháy cân bằng. Bắt đúng
 * lớp lỗi validate-valid-nhưng-start-422 ngay khi đang vẽ.
 */
export function bpmnConditionSyntaxOk(condition: string): boolean {
  const trimmed = condition.trim();
  if (!trimmed) return true;
  const match = /^[$#]\{([\s\S]*)\}$/.exec(trimmed);
  if (!match) return /^[A-Za-z_][\w.]*$/.test(trimmed);
  const inner = match[1].trim();
  if (!inner) return false;
  if (/(>>|<<|===|!==|&&&|\|\|\|)/.test(inner)) return false;
  if (/[+\-*/%<>=!&|?:.,]$/.test(inner)) return false;
  if (/^[+*/%<>=&|?:.,]/.test(inner)) return false;
  let depth = 0;
  let quote = '';
  for (let i = 0; i < inner.length; i += 1) {
    const c = inner[i];
    if (quote) {
      if (c === '\\') i += 1;
      else if (c === quote) quote = '';
    } else if (c === "'" || c === '"') quote = c;
    else if (c === '(' || c === '[') depth += 1;
    else if (c === ')' || c === ']') {
      depth -= 1;
      if (depth < 0) return false;
    }
  }
  return depth === 0 && !quote;
}

/** Kiểm tra nhanh phía client trước khi gọi validate backend. */
export function bpmnLocalProblems(graph: BpmnGraph): string[] {
  const problems: string[] = [];
  const topLevel = graph.nodes.filter((n) => {
    const parentType = graph.nodes
      .find((p) => p.id === n.props.parentId)?.type;
    return parentType === undefined || !isSubProcess(parentType);
  });
  const starts = topLevel.filter((n) => BPMN_START_TYPES.includes(n.type));
  const ends = topLevel.filter((n) => BPMN_END_TYPES.includes(n.type));
  if (starts.length === 0) problems.push(tr('bpmn.noStartEventYet'));
  if (starts.length > 1 && starts.every((n) => n.type === 'startEvent')) {
    problems.push(tr('bpmn.moreThanOneNormalStartEvent'));
  }
  if (ends.length === 0) problems.push(tr('bpmn.noEndEventYet'));
  const connected = new Set<string>();
  graph.edges.forEach((edge) => {
    connected.add(edge.source);
    connected.add(edge.target);
  });
  for (const edge of graph.edges) {
    if (edge.condition && !bpmnConditionSyntaxOk(edge.condition)) {
      problems.push(tr('bpmn.conditionInvalid', [edge.condition]));
    }
  }
  for (const node of graph.nodes) {
    if (node.type === 'serviceTask' && node.props.recordActionKey
      && (node.props.serviceKey || node.props.notificationKey
        || node.props.decisionServiceKey
        || node.props.documentTemplateKey)) {
      problems.push(tr('bpmn.recordActionConflict', [node.label]));
    }
    if (node.type === 'serviceTask' && !node.props.serviceKey
      && !node.props.operationKey && !node.props.notificationKey
      && !node.props.customEventKey
      && !node.props.recordActionKey
      && !node.props.documentTemplateKey) {
      problems.push(tr('bpmn.serviceNoImplementation', [node.label]));
    }
    if (isBoundary(node.type) && !node.props.hostId) {
      problems.push(tr('bpmn.boundaryIsNotAttachedToAnyTask', [node.label]));
    }
    if (node.type === 'dmnTask' && !node.props.decisionKey
      && !node.props.decisionServiceKey) {
      problems.push(tr('bpmn.dMNTaskHasNoDecisionSelected', [node.label]));
    }
    if (node.type === 'auditTask' && !node.props.auditType) {
      problems.push(tr('bpmn.auditTaskHasNoAuditType', [node.label]));
    }
    if (node.props.decisionKey && node.props.decisionServiceKey) {
      problems.push(
        tr('common.taskSelectsOnlyADecisionOrDecision', [node.label]));
    }
    if (node.type === 'callActivity' && !node.props.calledElement) {
      problems.push(tr('bpmn.callActivityHasNoTargetProcessSelected', [node.label]));
    }
    if (node.type === 'subProcess' && !node.props.adHoc) {
      const children = graph.nodes.filter((n) => n.props.parentId === node.id);
      if (!children.some((n) => BPMN_START_TYPES.includes(n.type))) {
        problems.push(tr('bpmn.subprocessHasNoStartEventInside', [node.label]));
      }
      if (!children.some((n) => BPMN_END_TYPES.includes(n.type))) {
        problems.push(tr('bpmn.subprocessHasNoEndEventInside', [node.label]));
      }
    }
    if (node.type === 'adHocSubProcess' || node.props.adHoc) {
      const children = graph.nodes.filter((n) => n.props.parentId === node.id
        && !isBoundary(n.type));
      if (children.length === 0) {
        problems.push(
          tr('bpmn.adHocSubprocessHasNoActivityInside', [node.label]),
        );
      }
      if (node.props.adHocOrdering
        && !['parallel', 'sequential'].includes(node.props.adHocOrdering)) {
        problems.push(
          tr('bpmn.adHocOrderingMustBeParallelSequential', [node.label]),
        );
      }
      const completion = node.props.adHocCompletionCondition?.trim();
      if (completion && !/^\$\{[\s\S]+\}$/.test(completion)) {
        problems.push(
          tr('bpmn.adHocCompletionConditionShouldLookLike', [node.label]),
        );
      }
    }
    if (node.props.loopType === 'standard') {
      if (!BPMN_ACTIVITY_TYPES.includes(node.type)) {
        problems.push(
          tr('bpmn.standardLoopOnlyAppliesToActivitiesTask', [node.label]),
        );
      }
      if (node.props.multiInstance
        && node.props.multiInstance !== 'none') {
        problems.push(
          tr('bpmn.hasBothAStandardLoopAndMulti', [node.label]),
        );
      }
      if (!node.props.loopCondition && !node.props.loopMaximum) {
        problems.push(
          tr('bpmn.standardLoopHasNoLoopConditionMaximum', [node.label]),
        );
      }
      const maximum = node.props.loopMaximum?.trim();
      if (maximum && (!/^\d+$/.test(maximum) || Number(maximum) <= 0)) {
        problems.push(
          `Standard loop "${node.label}" loopMaximum "${maximum}" `
          + tr('bpmn.mustBeAPositiveInteger'),
        );
      }
      const condition = node.props.loopCondition?.trim();
      if (condition && !/^\$\{[\s\S]+\}$/.test(condition)) {
        problems.push(
          tr('bpmn.standardLoopLoopConditionShouldLookLike', [node.label]),
        );
      }
    }
    if (['signalStart', 'signalCatch', 'signalThrow', 'boundarySignal']
      .includes(node.type) && !node.props.signalName) {
      problems.push(tr('bpmn.signalHasNoSignalName', [node.label]));
    }
    if (['escalationStart', 'boundaryEscalation', 'escalationThrow']
      .includes(node.type) && !node.props.escalationCode) {
      problems.push(tr('bpmn.escalationHasNoEscalationCode', [node.label]));
    }
    if (node.type === 'escalationStart') {
      const parent = graph.nodes.find((n) => n.id === node.props.parentId);
      if (parent?.type !== 'subProcess' || !parent.props.eventSubProcess) {
        problems.push(
          tr('bpmn.escalationStartIsOnlyValidInAn', [node.label]),
        );
      }
    }
    if (['conditionalStart', 'conditionalCatch', 'boundaryConditional']
      .includes(node.type) && !node.props.conditionExpression) {
      problems.push(tr('bpmn.conditionalHasNoCondition', [node.label]));
    }
    if ((node.type === 'linkCatch' || node.type === 'linkThrow')
      && !node.props.linkName) {
      problems.push(tr('bpmn.linkHasNoLinkName', [node.label]));
    }
    if (node.type === 'linkThrow' && node.props.linkName
      && !graph.nodes.some((n) => n.type === 'linkCatch'
        && n.props.linkName === node.props.linkName)) {
      problems.push(
        tr('bpmn.linkThrowHasNoLinkCatchWith', [node.label, node.props.linkName]),
      );
    }
    if (node.type === 'linkCatch' && node.props.linkName
      && !graph.nodes.some((n) => n.type === 'linkThrow'
        && n.props.linkName === node.props.linkName)) {
      problems.push(
        tr('bpmn.linkCatchHasNoLinkThrowWith', [node.label, node.props.linkName]),
      );
    }
    if (node.type === 'linkThrow'
      && graph.edges.some((e) => e.source === node.id && !e.kind)) {
      problems.push(tr('bpmn.linkThrowMustNotHaveAnOutgoing', [node.label]));
    }
    if (node.type === 'linkCatch'
      && graph.edges.some((e) => e.target === node.id && !e.kind)) {
      problems.push(tr('bpmn.linkCatchMustNotHaveAnIncoming', [node.label]));
    }
    if (BPMN_MODELING_ONLY_TYPES.includes(node.type)) {
      problems.push(
        tr('bpmn.isModelingOnly', [node.label, BPMN_NODE_TYPES[node.type].label])
        + tr('bpmn.theEngineDoesNotExecuteItDeploy'),
      );
    }
    if (BPMN_CONVERSATION_TYPES.includes(node.type)
      && !graph.nodes.some((n) => !BPMN_CONVERSATION_TYPES.includes(n.type)
        && n.type !== 'pool' && n.type !== 'lane'
        && n.type !== 'textAnnotation' && n.type !== 'group')) {
      problems.push(
        tr('bpmn.conversationIsAPureConversationDiagram', [node.label])
        + tr('bpmn.aConversationOnlyGroupsMessageExchangeA')
        + tr('bpmn.executableChoreographyBelowForDeployToRun'),
      );
    }
    if (BPMN_ENGINE_UNSUPPORTED_TYPES.includes(node.type)) {
      problems.push(
        tr('bpmn.engineDoesNot', [node.label, BPMN_NODE_TYPES[node.type].label])
        + tr('bpmn.executeComplexGatewayBusinessRuleNeedsDrools'),
      );
    }
    if (BPMN_MULTIPLE_TYPES.includes(node.type)) {
      const entries = (node.props.eventDefinitions || '')
        .split(';').map((entry) => entry.trim()).filter(Boolean);
      if (entries.length < 2) {
        problems.push(
          tr('bpmn.multipleEventNeedsAtLeast2Event', [node.label])
          + '(vd message:...; timer:PT4H).',
        );
      }
    }
    if (node.type === 'boundaryCancel' && node.props.hostId) {
      const host = graph.nodes.find((n) => n.id === node.props.hostId);
      if (host && !(host.type === 'subProcess' && host.props.transaction)) {
        problems.push(
          tr('bpmn.boundaryCancelCanOnlyAttachToA', [node.label]),
        );
      }
    }
    if (node.type === 'cancelEnd') {
      const parent = graph.nodes.find((n) => n.id === node.props.parentId);
      if (!parent || parent.type !== 'subProcess' || !parent.props.transaction) {
        problems.push(
          tr('bpmn.cancelEndIsOnlyValidInsideA', [node.label]),
        );
      }
    }
    if (['dataStore', 'dataInput', 'dataOutput'].includes(node.type)
      && !node.props.dataName) {
      problems.push(
        tr('bpmn.hasNoDataName', [BPMN_NODE_TYPES[node.type].label, node.label]),
      );
    }
    if ((node.type === 'callChoreography' || node.type === 'callConversation')
      && !node.props.calledElement) {
      problems.push(
        tr('bpmn.hasNoTargetSelected', [node.label, node.type === 'callChoreography'
          ? 'choreography' : 'collaboration']),
      );
    }
    if (!isContainer(node.type) && !connected.has(node.id)
      && graph.nodes.length > 1 && !isBoundary(node.type)
      && !BPMN_DATA_TYPES.includes(node.type)
      && !BPMN_CONVERSATION_TYPES.includes(node.type)
      && node.type !== 'group' && node.type !== 'textAnnotation') {
      problems.push(tr('bpmn.nodeHasNoSequenceFlowConnected', [node.label]));
    }
  }
  for (const node of graph.nodes) {
    if (BPMN_CHOREOGRAPHY_TYPES.includes(node.type)
      && !node.props.nonInitiatingParticipantName) {
      problems.push(
        tr('bpmn.choreographyHasNoNonInitiatingParticipant', [node.label])
        + tr('bpmn.lowerBand'),
      );
    }
    if (node.type === 'pool') {
      const min = node.props.participantMultiplicityMin;
      const max = node.props.participantMultiplicityMax;
      for (const [label, value] of [['minimum', min], ['maximum', max]] as const) {
        if (value && (!/^\d+$/.test(value.trim()))) {
          problems.push(
            `Pool "${node.label}" multiplicity ${label} "${value}" `
            + tr('bpmn.mustBeANonNegativeInteger'),
          );
        }
      }
      if (min && max && /^\d+$/.test(min.trim()) && /^\d+$/.test(max.trim())
        && Number(min) > Number(max)) {
        problems.push(
          `Pool "${node.label}" multiplicity minimum > maximum.`,
        );
      }
    }
  }
  for (const edge of graph.edges.filter((e) => e.kind === 'conversationLink')) {
    const sourceType = graph.nodes.find((n) => n.id === edge.source)?.type;
    const targetType = graph.nodes.find((n) => n.id === edge.target)?.type;
    const validSide = (type?: BpmnNodeType) => type !== undefined
      && (BPMN_CONVERSATION_TYPES.includes(type) || type === 'pool');
    if (!validSide(sourceType) || !validSide(targetType)
      || (sourceType === 'pool' && targetType === 'pool')) {
      problems.push(
        tr('bpmn.conversationLinkOnlyConnectsConversation', [edge.label || edge.id])
        + tr('bpmn.withAParticipantPoolConversation'),
      );
    }
  }
  for (const edge of graph.edges.filter((e) => e.kind === 'message')) {
    const sourcePool = poolOf(graph, edge.source);
    const targetPool = poolOf(graph, edge.target);
    if (sourcePool && targetPool && sourcePool === targetPool) {
      problems.push(tr('bpmn.messageFlowIsInsideTheSamePool', [edge.label || edge.id]));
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
    if (node.type === 'userTask') {
      const problem = assignmentTargetProblem(node.props.assignmentTarget);
      if (problem) {
        items.push({
          message: `User task "${node.label}": ${problem}.`,
          nodeId: node.id,
        });
      }
    }
    if (node.type === 'userTask' && node.props.assignee
      && (node.props.candidateUsers || node.props.candidateGroups)) {
      items.push({
        message: tr('bpmn.userTaskHasBothAssigneeAndCandidate', [node.label]),
        nodeId: node.id,
      });
    }
    if (node.props.priority && Number.isNaN(Number(node.props.priority))) {
      items.push({
        message: tr('bpmn.priorityMustBeANumber', [node.label]), nodeId: node.id,
      });
    }
    if (node.props.multiInstance && node.props.multiInstance !== 'none'
      && !node.props.miCollection) {
      items.push({
        message: tr('bpmn.multiInstanceHasNoCollection', [node.label]),
        nodeId: node.id,
      });
    }
    if (node.type === 'dataObject' && !node.props.dataObjectName) {
      items.push({
        message: tr('bpmn.dataObjectHasNoVariableName', [node.label]),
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
    ['template', 'documentTemplateKey'],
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
