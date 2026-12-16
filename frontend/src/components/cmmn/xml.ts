// Graph <-> CMMN XML qua vendored cmmn-moddle schemas (MIT, không
// watermark; xem vendor/cmmnModdle.ts), kèm DI và extension sr:reference.
// PlanItem/definition tách nhau như CMMN thật: definition nằm ở stage
// bao gần nhất (planFragment không có planItemDefinitions), planItem +
// sentry nằm ở fragment cha trực tiếp. Discretionary -> planningTable
// của stage bao gần nhất. Sentry là edge entry|exit của graph.
import CmmnModdle, { ModdleElement } from './vendor/cmmnModdle';
import {
  CMMN_NODE_TYPES, CMMN_STANDARD_EVENTS, CmmnEdge, CmmnGraph, CmmnNode,
  CmmnNodeProps, CmmnNodeType, FLOWABLE_CMMN_MODDLE, SR_CMMN_MODDLE,
  defaultStandardEvent, isContainer, nodeSize,
} from './model';

type El = ModdleElement; // any (moddle element)

const cmmnModdle = () => new CmmnModdle({
  sr: SR_CMMN_MODDLE, flowable: FLOWABLE_CMMN_MODDLE,
});

const DEF_TYPE: Record<CmmnNodeType, string> = {
  stage: 'cmmn:Stage',
  planFragment: 'cmmn:PlanFragment',
  humanTask: 'cmmn:HumanTask',
  processTask: 'cmmn:ProcessTask',
  caseTask: 'cmmn:CaseTask',
  decisionTask: 'cmmn:DecisionTask',
  userEventListener: 'cmmn:UserEventListener',
  milestone: 'cmmn:Milestone',
  timerEvent: 'cmmn:TimerEventListener',
};

function referenceAttrs(node: CmmnNode): Record<string, string> {
  const p = node.props;
  const attrs: Record<string, string> = {};
  const put = (name: string, value?: string) => {
    if (value) attrs[name] = value;
  };
  put('serviceKey', p.serviceKey);
  if (p.serviceKey) attrs.key = p.serviceKey;
  put('formKey', p.formKey);
  put('slaKey', p.slaKey);
  put('eventKey', p.eventKey);
  put('dataObjectKey', p.dataObjectKey);
  put('processKey', p.processKey);
  put('caseKey', p.caseKey);
  put('decisionKey', p.decisionKey);
  put('mappingIn', p.mappingIn);
  put('mappingOut', p.mappingOut);
  put('completionCondition', p.completionCondition);
  // Discretionary trong planFragment bị hoist planningTable của stage;
  // giữ parent gốc để import khôi phục đúng container.
  if (p.discretionary) put('parentId', p.parentId);
  return attrs;
}

/** "a=b; c=d" -> [{source,target}]; dòng không có "=" bỏ qua. */
export function parseMappings(
  text?: string,
): { source: string; target: string }[] {
  return (text || '').split(';').map((part) => part.trim()).filter(Boolean)
    .map((part) => {
      const [source, ...rest] = part.split('=');
      return { source: source.trim(), target: rest.join('=').trim() };
    })
    .filter((mapping) => mapping.source && mapping.target);
}

export function formatMappings(
  mappings: { source: string; target: string }[],
): string | undefined {
  return mappings.length
    ? mappings.map((mapping) => `${mapping.source}=${mapping.target}`).join('; ')
    : undefined;
}

/** Sinh CMMN 1.1 XML deploy được; case id = key của model. */
export async function cmmnGraphToXml(
  graph: CmmnGraph, key: string, name: string,
): Promise<string> {
  const m = cmmnModdle();
  const create = (type: string, attrs?: Record<string, unknown>): El =>
    m.create(type, attrs) as El;
  const nodeById = new Map(graph.nodes.map((n) => [n.id, n]));
  const parentOf = (node: CmmnNode): CmmnNode | undefined => {
    const parent = node.props.parentId
      ? nodeById.get(node.props.parentId) : undefined;
    return parent && isContainer(parent.type) && parent.id !== node.id
      ? parent : undefined;
  };
  // Stage bao gần nhất (kể cả chính node nếu là stage) chứa definitions +
  // planningTable; planModel là stage gốc.
  const planModel = create('cmmn:Stage', {
    id: 'planModel', name: name || key, autoComplete: true,
    planItems: [], planItemDefinitions: [], sentries: [],
  });
  const defOf = new Map<string, El>();
  const itemOf = new Map<string, El>(); // PlanItem hoặc DiscretionaryItem

  const createDefinition = (node: CmmnNode): El => {
    const p = node.props;
    const attrs: Record<string, unknown> = { id: node.id, name: node.label };
    if (node.type === 'stage') {
      attrs.autoComplete = p.autoComplete ?? undefined;
      attrs.planItems = [];
      attrs.planItemDefinitions = [];
      attrs.sentries = [];
    }
    if (node.type === 'planFragment') {
      attrs.planItems = [];
      attrs.sentries = [];
    }
    if (node.type === 'humanTask') {
      attrs.assignee = p.assignee || undefined;
      attrs.candidateUsers = p.candidates || undefined;
      attrs.formKey = p.formKey || undefined;
    }
    if (node.type === 'processTask') attrs.processRef = p.processKey || undefined;
    if (node.type === 'caseTask') attrs.caseRef = p.caseKey || undefined;
    if (node.type === 'decisionTask') {
      attrs.decisionRef = p.decisionKey || undefined;
      attrs.decisionTableReferenceKey = p.decisionKey || undefined;
    }
    if (node.type === 'timerEvent') {
      attrs.timerExpression = create('cmmn:Expression', {
        body: p.timerDuration || 'PT4H',
      });
    }
    const el = create(DEF_TYPE[node.type], attrs);
    const extensionValues: El[] = [];
    const ref = referenceAttrs(node);
    if (Object.keys(ref).length > 0) {
      extensionValues.push(create('sr:Reference', ref));
    }
    // flowable:in/out là mapping engine đọc; sr:reference giữ text gốc.
    for (const mapping of parseMappings(p.mappingIn)) {
      extensionValues.push(create('flowable:In', mapping));
    }
    for (const mapping of parseMappings(p.mappingOut)) {
      extensionValues.push(create('flowable:Out', mapping));
    }
    if (extensionValues.length > 0) {
      el.extensionElements = create('cmmn:ExtensionElements', {
        values: extensionValues,
      });
    }
    if (p.documentation) {
      el.documentation = [create('cmmn:Documentation', { text: p.documentation })];
    }
    defOf.set(node.id, el);
    return el;
  };
  graph.nodes.forEach(createDefinition);

  const fragmentEl = (node?: CmmnNode): El => (node ? defOf.get(node.id) : planModel);
  const stageElOf = (node: CmmnNode): El => {
    let current: CmmnNode | undefined = node;
    const seen = new Set<string>();
    while (current && !seen.has(current.id)) {
      if (current.type === 'stage') return defOf.get(current.id);
      seen.add(current.id);
      current = parentOf(current);
    }
    return planModel;
  };
  const itemControl = (node: CmmnNode): El | undefined => {
    const p = node.props;
    if (!p.repeatable && !p.required && !p.manualActivation) return undefined;
    const rule = (type: string) => create(type, {
      condition: create('cmmn:Expression', { body: '${true}' }),
    });
    return create('cmmn:PlanItemControl', {
      repetitionRule: p.repeatable ? rule('cmmn:RepetitionRule') : undefined,
      requiredRule: p.required ? rule('cmmn:RequiredRule') : undefined,
      manualActivationRule: p.manualActivation
        ? rule('cmmn:ManualActivationRule') : undefined,
    });
  };

  for (const node of graph.nodes) {
    const parent = parentOf(node);
    // Definition hoist lên stage bao (planFragment không chứa definitions);
    // stage con cũng là definition của stage cha.
    const definitionHost = parent ? stageElOf(parent) : planModel;
    definitionHost.planItemDefinitions.push(defOf.get(node.id));
    if (node.props.discretionary) {
      const host = parent ? stageElOf(parent) : planModel;
      if (!host.planningTable) {
        host.planningTable = create('cmmn:PlanningTable', {
          id: `${host.id}_planningTable`, tableItems: [],
        });
      }
      const item = create('cmmn:DiscretionaryItem', {
        id: `di_${node.id}`, name: node.label,
        definitionRef: defOf.get(node.id), itemControl: itemControl(node),
        entryCriteria: [], exitCriteria: [],
      });
      host.planningTable.tableItems.push(item);
      itemOf.set(node.id, item);
    } else {
      const item = create('cmmn:PlanItem', {
        id: `pi_${node.id}`, name: node.label,
        definitionRef: defOf.get(node.id), itemControl: itemControl(node),
        entryCriteria: [], exitCriteria: [],
      });
      fragmentEl(parent).planItems.push(item);
      itemOf.set(node.id, item);
    }
  }

  // Sentry edge: sentry nằm ở fragment cha của target, criterion gắn vào
  // item của target, onPart trỏ planItem của source.
  const sentryOf = new Map<string, El>();
  for (const edge of graph.edges) {
    const source = nodeById.get(edge.source);
    const target = nodeById.get(edge.target);
    if (!source || !target) continue;
    const sentry = create('cmmn:Sentry', {
      id: edge.id, name: edge.label || undefined, onParts: [],
    });
    const sourceItem = itemOf.get(source.id);
    if (sourceItem && sourceItem.$type === 'cmmn:PlanItem') {
      sentry.onParts.push(create('cmmn:PlanItemOnPart', {
        id: `${edge.id}_onPart`, sourceRef: sourceItem,
        standardEvent: edge.standardEvent || defaultStandardEvent(source.type),
      }));
    } else {
      // Discretionary source không có PlanItem cho onPart; giữ source +
      // standardEvent trong sr:reference để import khôi phục edge.
      sentry.extensionElements = create('cmmn:ExtensionElements', {
        values: [create('sr:Reference', {
          key: `sentrySource:${source.id}`,
          eventKey: edge.standardEvent || defaultStandardEvent(source.type),
        })],
      });
    }
    if (edge.condition) {
      sentry.ifPart = create('cmmn:IfPart', {
        condition: create('cmmn:Expression', { body: edge.condition }),
      });
    }
    fragmentEl(parentOf(target)).sentries.push(sentry);
    sentryOf.set(edge.id, sentry);
    const criterion = create(
      edge.kind === 'exit' ? 'cmmn:ExitCriterion' : 'cmmn:EntryCriterion',
      { id: `${edge.id}_criterion`, sentryRef: sentry },
    );
    const targetItem = itemOf.get(target.id);
    if (edge.kind === 'exit') targetItem.exitCriteria.push(criterion);
    else targetItem.entryCriteria.push(criterion);
  }

  const diShapes = graph.nodes.map((node) => {
    const size = nodeSize(node);
    return create('cmmndi:CMMNShape', {
      id: `${node.id}_di`, cmmnElementRef: defOf.get(node.id),
      bounds: create('dc:Bounds', {
        x: node.x, y: node.y, width: size.w, height: size.h,
      }),
      // Flowable CMMN XSD yêu cầu CMMNLabel trong mọi CMMNShape.
      label: create('cmmndi:CMMNLabel', {
        bounds: create('dc:Bounds', {
          x: node.x, y: node.y, width: size.w, height: 14,
        }),
      }),
    });
  });
  const diEdges: El[] = [];
  for (const edge of graph.edges) {
    const source = nodeById.get(edge.source);
    const target = nodeById.get(edge.target);
    if (!source || !target || !sentryOf.has(edge.id)) continue;
    const aSize = nodeSize(source);
    const bSize = nodeSize(target);
    diEdges.push(create('cmmndi:CMMNEdge', {
      id: `${edge.id}_di`, cmmnElementRef: sentryOf.get(edge.id),
      sourceCMMNElementRef: defOf.get(source.id),
      targetCMMNElementRef: defOf.get(target.id),
      isStandardEventVisible: true,
      waypoint: [
        create('dc:Point', {
          x: source.x + aSize.w, y: source.y + aSize.h / 2,
        }),
        ...(edge.waypoints || []).map((point) => create('dc:Point', {
          x: Math.round(point.x), y: Math.round(point.y),
        })),
        create('dc:Point', { x: target.x, y: target.y + bSize.h / 2 }),
      ],
      label: create('cmmndi:CMMNLabel', {
        bounds: create('dc:Bounds', {
          x: Math.round((source.x + target.x) / 2),
          y: Math.round((source.y + target.y) / 2), width: 80, height: 14,
        }),
      }),
    }));
  }

  const definitions = create('cmmn:Definitions', {
    id: `Definitions_${key}`,
    targetNamespace: 'http://orchestrate.example/cmmn',
    cases: [create('cmmn:Case', {
      id: key, name: name || key, casePlanModel: planModel,
    })],
    CMMNDI: create('cmmndi:CMMNDI', {
      diagrams: [create('cmmndi:CMMNDiagram', {
        id: 'Diagram_1', cmmnElementRef: planModel,
        diagramElements: [...diShapes, ...diEdges],
      })],
    }),
  });
  const { xml } = await m.toXML(definitions, { format: true });
  return xml;
}

const XML_TYPE_MAP: Record<string, CmmnNodeType> = {
  'cmmn:Stage': 'stage',
  'cmmn:PlanFragment': 'planFragment',
  'cmmn:HumanTask': 'humanTask',
  'cmmn:ProcessTask': 'processTask',
  'cmmn:CaseTask': 'caseTask',
  'cmmn:DecisionTask': 'decisionTask',
  'cmmn:UserEventListener': 'userEventListener',
  'cmmn:Milestone': 'milestone',
  'cmmn:TimerEventListener': 'timerEvent',
};

function propsFromDefinition(def: El, type: CmmnNodeType): CmmnNodeProps {
  const props: CmmnNodeProps = {};
  const values: El[] = def.extensionElements?.values || [];
  const reference = values.find((value) => value.$type === 'sr:Reference');
  if (reference) {
    props.serviceKey = reference.serviceKey || reference.key || undefined;
    props.formKey = reference.formKey || undefined;
    props.slaKey = reference.slaKey || undefined;
    props.eventKey = reference.eventKey || undefined;
    props.dataObjectKey = reference.dataObjectKey || undefined;
    props.processKey = reference.processKey || undefined;
    props.caseKey = reference.caseKey || undefined;
    props.decisionKey = reference.decisionKey || undefined;
    props.mappingIn = reference.mappingIn || undefined;
    props.mappingOut = reference.mappingOut || undefined;
    props.completionCondition = reference.completionCondition || undefined;
    props.parentId = reference.parentId || undefined;
  }
  if (!props.mappingIn) {
    props.mappingIn = formatMappings(values
      .filter((value) => value.$type === 'flowable:In')
      .map((value) => ({ source: value.source, target: value.target })));
  }
  if (!props.mappingOut) {
    props.mappingOut = formatMappings(values
      .filter((value) => value.$type === 'flowable:Out')
      .map((value) => ({ source: value.source, target: value.target })));
  }
  if (type === 'humanTask') {
    props.assignee = def.assignee || undefined;
    props.candidates = def.candidateUsers || def.candidateGroups || undefined;
    props.formKey = props.formKey || def.formKey || undefined;
  }
  if (type === 'processTask') props.processKey = props.processKey || def.processRef || undefined;
  if (type === 'caseTask') props.caseKey = props.caseKey || def.caseRef || undefined;
  if (type === 'decisionTask') {
    props.decisionKey = props.decisionKey || def.decisionRef
      || def.decisionTableReferenceKey || undefined;
  }
  if (type === 'timerEvent') {
    props.timerDuration = def.timerExpression?.body || undefined;
  }
  if (type === 'stage' && def.autoComplete !== undefined) {
    props.autoComplete = def.autoComplete;
  }
  props.documentation = def.documentation?.[0]?.text || undefined;
  return props;
}

function applyItemControl(props: CmmnNodeProps, item: El): void {
  const control = item.itemControl;
  if (!control) return;
  if (control.repetitionRule) props.repeatable = true;
  if (control.requiredRule) props.required = true;
  if (control.manualActivationRule) props.manualActivation = true;
}

/** Đọc CMMN XML (import / definition chỉ có xml) về graph editor. */
export async function cmmnXmlToGraph(xml: string): Promise<CmmnGraph> {
  const m = cmmnModdle();
  const { rootElement: definitions } = await m.fromXML(xml);
  const caseEl = (definitions.cases || [])[0];
  const planModel = caseEl?.casePlanModel;
  if (!planModel) throw new Error('XML không có cmmn:Case/casePlanModel.');

  const diBounds = new Map<string, El>();
  const diWaypoints = new Map<string, { x: number; y: number }[]>();
  const diagram = definitions.CMMNDI?.diagrams?.[0];
  for (const element of diagram?.diagramElements || []) {
    const refId = element.cmmnElementRef?.id;
    if (!refId) continue;
    if (element.bounds) diBounds.set(refId, element.bounds);
    if (element.waypoint?.length > 2) {
      diWaypoints.set(refId, element.waypoint.slice(1, -1)
        .map((point: El) => ({
          x: Math.round(point.x), y: Math.round(point.y),
        })));
    }
  }

  const graph: CmmnGraph = { nodes: [], edges: [] };
  const nodeById = new Map<string, CmmnNode>();
  let fallbackX = 90;
  const ensureNode = (def: El): CmmnNode | undefined => {
    if (!def?.id) return undefined;
    const existing = nodeById.get(def.id);
    if (existing) return existing;
    const type = XML_TYPE_MAP[def.$type];
    if (!type) return undefined;
    const bounds = diBounds.get(def.id);
    const node: CmmnNode = {
      id: def.id, type, label: def.name || CMMN_NODE_TYPES[type].label,
      x: Math.round(bounds?.x ?? fallbackX),
      y: Math.round(bounds?.y ?? 160),
      w: isContainer(type) && bounds?.width
        ? Math.round(bounds.width) : undefined,
      h: isContainer(type) && bounds?.height
        ? Math.round(bounds.height) : undefined,
      props: propsFromDefinition(def, type),
    };
    if (node.props.parentId) declaredParents.set(node.id, node.props.parentId);
    if (!bounds) fallbackX += 190;
    nodeById.set(node.id, node);
    graph.nodes.push(node);
    return node;
  };

  // Đi theo planItems/planningTable để biết parent + discretionary +
  // itemControl + criteria; definitions không có item vẫn thành node.
  const criteria: { kind: 'entry' | 'exit'; targetId: string; sentry: El }[] = [];
  const declaredParents = new Map<string, string>();
  const walkFragment = (fragment: El, parentId?: string) => {
    for (const def of fragment.planItemDefinitions || []) ensureNode(def);
    for (const item of fragment.planItems || []) {
      const node = ensureNode(item.definitionRef);
      if (!node) continue;
      if (parentId) node.props.parentId = parentId;
      // Con của planFragment discretionary: planItem thường trong fragment,
      // cờ discretionary suy từ fragment cha.
      applyItemControl(node.props, item);
      for (const criterion of item.entryCriteria || []) {
        if (criterion.sentryRef) {
          criteria.push({ kind: 'entry', targetId: node.id, sentry: criterion.sentryRef });
        }
      }
      for (const criterion of item.exitCriteria || []) {
        if (criterion.sentryRef) {
          criteria.push({ kind: 'exit', targetId: node.id, sentry: criterion.sentryRef });
        }
      }
    }
    const tableItems = fragment.planningTable?.tableItems || [];
    for (const item of tableItems) {
      if (item.$type === 'cmmn:PlanningTable') continue;
      const node = ensureNode(item.definitionRef);
      if (!node) continue;
      node.props.discretionary = true;
      if (parentId) node.props.parentId = parentId;
      applyItemControl(node.props, item);
      for (const criterion of item.entryCriteria || []) {
        if (criterion.sentryRef) {
          criteria.push({ kind: 'entry', targetId: node.id, sentry: criterion.sentryRef });
        }
      }
      for (const criterion of item.exitCriteria || []) {
        if (criterion.sentryRef) {
          criteria.push({ kind: 'exit', targetId: node.id, sentry: criterion.sentryRef });
        }
      }
    }
    // Fragment con: definition stage/planFragment thuộc fragment này.
    for (const def of fragment.planItemDefinitions || []) {
      if (def.$type === 'cmmn:Stage' || def.$type === 'cmmn:PlanFragment') {
        walkFragment(def, def.id);
      }
    }
  };
  walkFragment(planModel);
  for (const [nodeId, parentId] of declaredParents) {
    const node = nodeById.get(nodeId);
    const parent = nodeById.get(parentId);
    if (node && parent && isContainer(parent.type)) node.props.parentId = parentId;
  }

  for (const { kind, targetId, sentry } of criteria) {
    const condition = sentry.ifPart?.condition?.body || undefined;
    const onParts: El[] = (sentry.onParts || [])
      .filter((onPart: El) => onPart.$type === 'cmmn:PlanItemOnPart'
        && onPart.sourceRef?.definitionRef?.id);
    if (onParts.length === 0) {
      // Sentry chỉ có ifPart (hoặc discretionary source của mình): khôi
      // phục từ sr:reference nếu có, không thì không dựng được edge.
      const reference = (sentry.extensionElements?.values || [])
        .find((value: El) => value.$type === 'sr:Reference'
          && typeof value.key === 'string'
          && value.key.startsWith('sentrySource:'));
      const sourceId = reference?.key.slice('sentrySource:'.length);
      if (sourceId && nodeById.has(sourceId)) {
        graph.edges.push({
          id: sentry.id, kind, source: sourceId, target: targetId,
          condition, standardEvent: reference.eventKey || undefined,
          label: sentry.name || undefined,
          waypoints: diWaypoints.get(sentry.id),
        });
      }
      continue;
    }
    onParts.forEach((onPart, index) => {
      graph.edges.push({
        id: onParts.length > 1 ? `${sentry.id}_${index + 1}` : sentry.id,
        kind,
        source: onPart.sourceRef.definitionRef.id,
        target: targetId,
        condition,
        standardEvent: onPart.standardEvent || undefined,
        label: sentry.name || undefined,
        waypoints: diWaypoints.get(sentry.id),
      });
    });
  }
  const ids = new Set(graph.nodes.map((n) => n.id));
  graph.edges = graph.edges.filter(
    (edge) => ids.has(edge.source) && ids.has(edge.target),
  );
  return graph;
}

/** Kiểm tra nhanh phía client trước khi gọi validate backend. */
export function cmmnLocalProblems(graph: CmmnGraph): string[] {
  const problems: string[] = [];
  if (graph.nodes.length === 0) problems.push('Case chưa có plan item nào.');
  const byId = new Map(graph.nodes.map((n) => [n.id, n]));
  for (const node of graph.nodes) {
    if (node.type === 'processTask' && !node.props.processKey) {
      problems.push(`Process task "${node.label}" chưa chọn process đích.`);
    }
    if (node.type === 'caseTask' && !node.props.caseKey) {
      problems.push(`Case task "${node.label}" chưa chọn case đích.`);
    }
    if (node.type === 'decisionTask' && !node.props.decisionKey) {
      problems.push(`Decision task "${node.label}" chưa chọn decision.`);
    }
    if (node.type === 'timerEvent' && !node.props.timerDuration) {
      problems.push(`Timer event "${node.label}" chưa có thời lượng.`);
    }
    if (node.props.parentId) {
      const parent = byId.get(node.props.parentId);
      if (!parent || !isContainer(parent.type)) {
        problems.push(`"${node.label}" nằm trong container không tồn tại.`);
      }
    }
    if (isContainer(node.type)
      && !graph.nodes.some((n) => n.props.parentId === node.id)) {
      problems.push(`Stage "${node.label}" chưa có plan item bên trong.`);
    }
  }
  const seenEdges = new Set<string>();
  for (const edge of graph.edges) {
    const source = byId.get(edge.source);
    const target = byId.get(edge.target);
    if (!source || !target) {
      problems.push(`Sentry "${edge.id}" trỏ tới node không tồn tại.`);
      continue;
    }
    const key = `${edge.kind}:${edge.source}->${edge.target}`;
    if (seenEdges.has(key)) {
      problems.push(
        `Sentry ${edge.kind} "${source.label}" → "${target.label}" bị trùng.`,
      );
    }
    seenEdges.add(key);
    if (edge.standardEvent
      && !(CMMN_STANDARD_EVENTS as readonly string[]).includes(edge.standardEvent)) {
      problems.push(
        `Sentry "${source.label}" → "${target.label}" standardEvent "${edge.standardEvent}" không hợp lệ.`,
      );
    }
  }
  return problems;
}

export interface CmmnProblemItem {
  message: string;
  nodeId?: string;
  edgeId?: string;
}

/** Problems kèm element id để click nhảy tới node trên canvas. */
export function cmmnLocalProblemItems(graph: CmmnGraph): CmmnProblemItem[] {
  return cmmnLocalProblems(graph).map((message) => {
    const node = graph.nodes.find((n) => message.includes(`"${n.label}"`));
    return { message, nodeId: node?.id };
  });
}

/** Where-used: reference key -> node dùng nó (form/sla/service/event/data/process/case/decision). */
export function cmmnWhereUsed(
  graph: CmmnGraph,
): { kind: string; key: string; nodeIds: string[] }[] {
  const fields: [string, keyof CmmnNodeProps][] = [
    ['form', 'formKey'], ['sla', 'slaKey'], ['service', 'serviceKey'],
    ['event', 'eventKey'], ['data', 'dataObjectKey'],
    ['process', 'processKey'], ['case', 'caseKey'], ['decision', 'decisionKey'],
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
export function cmmnGraphDiff(
  before: CmmnGraph, after: CmmnGraph,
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
  const beforeEdges = new Set(before.edges.map((e: CmmnEdge) => e.id));
  const afterEdges = new Set(after.edges.map((e: CmmnEdge) => e.id));
  after.edges.filter((e) => !beforeEdges.has(e.id))
    .forEach((e) => diff.push({
      kind: 'add', label: `+ sentry ${e.kind} ${e.source} → ${e.target}`,
    }));
  before.edges.filter((e) => !afterEdges.has(e.id))
    .forEach((e) => diff.push({
      kind: 'remove', label: `- sentry ${e.kind} ${e.source} → ${e.target}`,
    }));
  return diff;
}
