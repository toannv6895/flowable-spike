// Graph <-> CMMN XML qua vendored cmmn-moddle schemas (MIT, không
// watermark; xem vendor/cmmnModdle.ts), kèm DI và extension sr:reference.
// PlanItem/definition tách nhau như CMMN thật: definition nằm ở stage
// bao gần nhất (planFragment không có planItemDefinitions), planItem +
// sentry nằm ở fragment cha trực tiếp. Discretionary -> planningTable
// của stage bao gần nhất. Sentry là edge entry|exit của graph.
import { t as tr } from '../../i18n';
import { DEFAULT_TENANT_ID, normalizeTenantId } from '../../api/types';
import CmmnModdle, { ModdleElement } from './vendor/cmmnModdle';
import {
  CMMN_CASE_PROP_FIELDS, CMMN_NODE_TYPES, CMMN_STANDARD_EVENTS, CmmnEdge,
  CmmnGraph, CmmnNode, CmmnNodeProps, CmmnNodeType, FLOWABLE_CMMN_MODDLE,
  FORM_CMMN_MODDLE, SLA_CMMN_MODDLE,
  SR_CMMN_MODDLE, defaultStandardEvent, formatCaseRoles, formatDataContract,
  isContainer, nodeSize, parseCaseRoles, parseDataContract,
} from './model';
import {
  assignmentTargetProblem, compileAssignmentTarget,
  parseAssignmentTarget,
} from '../assignment/assignmentTarget';
import { isValidCondition } from './expression';

type El = ModdleElement; // any (moddle element)

const cmmnModdle = () => new CmmnModdle({
  sr: SR_CMMN_MODDLE, flowable: FLOWABLE_CMMN_MODDLE,
  form: FORM_CMMN_MODDLE, sla: SLA_CMMN_MODDLE,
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
  // Flowable: service/script/http đều là cmmn:Task + flowable:type;
  // signal/variable/generic đều là cmmn:eventListener + flowable: attr/
  // extension. caseFileItem không phải planItemDefinition (caseFileModel).
  task: 'cmmn:Task',
  serviceTask: 'cmmn:Task',
  scriptTask: 'cmmn:Task',
  httpTask: 'cmmn:Task',
  auditTask: 'cmmn:Task',
  signalEventListener: 'cmmn:EventListener',
  variableEventListener: 'cmmn:EventListener',
  genericEventListener: 'cmmn:EventListener',
  caseFileItem: 'cmmn:CaseFileItem',
};

/** flowable:type của cmmn:Task theo node type (task thường: không type). */
const TASK_FLOWABLE_TYPE: Partial<Record<CmmnNodeType, string>> = {
  serviceTask: 'java', scriptTask: 'script', httpTask: 'http',
  auditTask: 'java',
};

function referenceAttrs(node: CmmnNode): Record<string, string> {
  const p = node.props;
  const attrs: Record<string, string> = {};
  const put = (name: string, value?: string) => {
    if (value) attrs[name] = value;
  };
  put('serviceKey', p.serviceKey);
  put('operationKey', p.operationKey);
  if (p.serviceKey) attrs.key = p.serviceKey;
  put('formKey', p.formKey);
  put('slaKey', p.slaKey);
  put('eventKey', p.eventKey);
  put('dataObjectKey', p.dataObjectKey);
  put('processKey', p.processKey);
  put('caseKey', p.caseKey);
  put('decisionKey', p.decisionKey);
  put('decisionServiceKey', p.decisionServiceKey);
  put('notificationKey', p.notificationKey);
  put('customEventKey', p.customEventKey);
  if (node.type === 'auditTask') {
    attrs.auditTask = 'true';
    put('auditType', p.auditType);
    put('auditSubType', p.auditSubType);
    put('auditContent', p.auditContent);
    put('auditCategory', p.auditCategory);
    put('auditPayload', p.auditPayload);
    put('auditCreator', p.auditCreator);
  }
  put('mappingIn', p.mappingIn);
  put('mappingOut', p.mappingOut);
  put('completionCondition', p.completionCondition);
  put('securityPolicyKey', p.securityPolicyKey);
  put('sequenceKey', p.sequenceKey);
  put('businessStatus', p.businessStatus);
  put('caseViewPageKey', p.caseViewPageKey);
  put('category', p.category);
  put('discretionaryParentId', p.discretionaryParentId);
  put('planningTableId', p.planningTableId);
  put('planningTableParentId', p.planningTableParentId);
  put('delegateExpression', p.delegateExpression);
  put('className', p.className);
  put('expression', p.expression);
  put('scriptFormat', p.scriptFormat);
  put('script', p.script);
  put('httpMethod', p.httpMethod);
  put('httpUrl', p.httpUrl);
  put('httpHeaders', p.httpHeaders);
  put('httpBody', p.httpBody);
  put('signalRef', p.signalRef);
  put('variableName', p.variableName);
  put('variableChangeType', p.variableChangeType);
  put('channelKey', p.channelKey);
  put('correlation', p.correlation);
  put('definitionType', p.definitionType);
  put('multiplicity', p.multiplicity);
  put('timerCycle', p.timerCycle);
  put('lifecycleKind', p.lifecycleKind);
  if (p.lifecycleOrder != null) attrs.lifecycleOrder = String(p.lifecycleOrder);
  put('lifecycleProcess', p.lifecycleProcess);
  put('lifecycleCondition', p.lifecycleCondition);
  put('lifecycleEntryCondition', p.lifecycleEntryCondition);
  put('lifecycleReturnStageId', p.lifecycleReturnStageId);
  put('lifecycleReturnCondition', p.lifecycleReturnCondition);
  put('lifecyclePreset', p.lifecyclePreset);
  put('approvalApproveStageId', p.approvalApproveStageId);
  put('approvalRejectStageId', p.approvalRejectStageId);
  put('lifecycleTransition', p.lifecycleTransition);
  put('emailTo', p.emailTo);
  put('emailSubject', p.emailSubject);
  put('emailBody', p.emailBody);
  put('assigneeType', p.assigneeType);
  put('assigneeExpression', p.assigneeExpression);
  put('routingDecisionKey', p.routingDecisionKey);
  put('automationKind', p.automationKind);
  put('documentTemplate', p.documentTemplate);
  put('documentTemplateKey', p.documentTemplateKey);
  put('documentOutputFormat', p.documentOutputFormat);
  put('documentOutputVariable', p.documentOutputVariable);
  put('documentName', p.documentName);
  put('duplicateKeyFields', p.duplicateKeyFields);
  put('updateVariables', p.updateVariables);
  if (p.approvalLinkEnabled !== undefined) {
    attrs.approvalLinkEnabled = String(p.approvalLinkEnabled);
  }
  if (p.waitForChild !== undefined) attrs.waitForChild = String(p.waitForChild);
  put('assignmentTarget', p.assignmentTarget);
  if (p.authorityEnforce !== undefined) {
    attrs.authorityEnforce = String(p.authorityEnforce);
  }
  put('authorityAmountVariable', p.authorityAmountVariable);
  if (p.segregationOfDuties !== undefined) {
    attrs.segregationOfDuties = String(p.segregationOfDuties);
  }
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
  graph: CmmnGraph, key: string, name: string, tenantId?: string,
): Promise<string> {
  // IDREF32/40: fallback sang tenant default chỉ đúng ở tenant
  // default tường minh (child deploy tenant trống, case chạy
  // tenant "default" — IDREF24). Ngoài default — và khi caller
  // quên truyền tenantId — XML lưu phải khai false
  // (fail-closed): child resolve trong chính tenant của case,
  // không để XML export gây hiểu nhầm xuyên tenant. Backend
  // validator + compiler vẫn là hàng rào authoritative.
  // IDREF46: tenant rỗng tường minh = default (nhất quán
  // header); undefined (caller quên truyền) vẫn fail-closed.
  const fallbackToDefaultTenant = tenantId !== undefined
    && normalizeTenantId(tenantId) === DEFAULT_TENANT_ID;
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
      // assignmentTarget compile xuống assignee/candidateGroups;
      // chưa có target thì giữ legacy assignee/candidates nguyên trạng.
      const target = parseAssignmentTarget(p.assignmentTarget);
      const compiled = target ? compileAssignmentTarget(target) : null;
      attrs.assignee = compiled ? compiled.assignee : p.assignee || undefined;
      attrs.candidateGroups = compiled
        ? compiled.candidateGroups : p.candidates || undefined;
      attrs.candidateUsers = compiled?.candidateUsers;
      attrs.formKey = p.formKey || undefined;
    }
    if (node.type === 'processTask') {
      attrs.processRef = p.processKey || undefined;
      attrs.fallbackToDefaultTenant = fallbackToDefaultTenant;
    }
    if (node.type === 'caseTask') attrs.caseRef = p.caseKey || undefined;
    if (node.type === 'decisionTask') {
      attrs.decisionRef = p.decisionServiceKey
        ? undefined : p.decisionKey || undefined;
      attrs.decisionTableReferenceKey = p.decisionServiceKey
        ? undefined : p.decisionKey || undefined;
    }
    if (node.type === 'timerEvent') {
      attrs.timerExpression = create('cmmn:Expression', {
        body: p.timerDuration || 'PT4H',
      });
    }
    // isBlocking của cmmn:Task (human/process/case/decision kế thừa Task).
    if (p.blocking !== undefined
      && ['humanTask', 'processTask', 'caseTask', 'decisionTask', 'task',
        'serviceTask', 'scriptTask', 'httpTask', 'auditTask']
        .includes(node.type)) {
      attrs.isBlocking = p.blocking;
    }
    const flowableType = TASK_FLOWABLE_TYPE[node.type];
    if (flowableType) attrs.type = flowableType;
    if (node.type === 'serviceTask') {
      attrs.delegateExpression = p.delegateExpression
        || (!p.className && !p.expression && p.recordActionKey
          ? '${recordActionTask}' : undefined)
        || (!p.className && !p.expression && p.automationKind
          ? '${lifecycleAutomationTask}' : undefined)
        || (!p.className && !p.expression && p.serviceKey
          ? '${serviceRegistryTask}' : undefined);
      attrs.class = p.className || undefined;
      attrs.expression = p.expression || undefined;
    }
    if (node.type === 'auditTask') {
      // Deploy compiler cũng gắn delegate này (422 khi thiếu type).
      attrs.delegateExpression = '${auditTask}';
    }
    if (node.type === 'scriptTask') {
      attrs.scriptFormat = p.scriptFormat || 'groovy';
    }
    if (node.type === 'signalEventListener') {
      attrs.signalRef = p.signalRef || undefined;
    }
    if (node.type === 'variableEventListener') {
      attrs.variableName = p.variableName || undefined;
      attrs.variableChangeType = p.variableChangeType || undefined;
    }
    if (node.type === 'caseFileItem') {
      attrs.multiplicity = p.multiplicity || undefined;
    }
    const el = create(DEF_TYPE[node.type], attrs);
    const extensionValues: El[] = [];
    if (node.type === 'scriptTask' && p.script) {
      extensionValues.push(create('flowable:Script', { body: p.script }));
    }
    if (node.type === 'httpTask') {
      const field = (name: string, value?: string) => {
        if (value) {
          extensionValues.push(create('flowable:Field', {
            name,
            ...(value.includes('${')
              ? { expression: value } : { stringValue: value }),
          }));
        }
      };
      field('requestMethod', p.httpMethod || 'GET');
      field('requestUrl', p.httpUrl);
      field('requestHeaders', p.httpHeaders);
      field('requestBody', p.httpBody);
    }
    if (node.type === 'genericEventListener') {
      // Event Registry: eventType = eventKey, channelKey inbound,
      // correlation "name=${expr}", mappingOut -> eventOutParameter.
      if (p.eventKey) {
        extensionValues.push(create('flowable:EventType', { body: p.eventKey }));
      }
      if (p.channelKey) {
        extensionValues.push(create('flowable:ChannelKey', { body: p.channelKey }));
      }
      for (const mapping of parseMappings(p.correlation)) {
        extensionValues.push(create('flowable:EventCorrelationParameter', {
          name: mapping.source, type: 'string', value: mapping.target,
        }));
      }
      for (const mapping of parseMappings(p.mappingOut)) {
        extensionValues.push(create('flowable:EventOutParameter', {
          source: mapping.source, sourceType: 'string', target: mapping.target,
        }));
      }
    }
    const ref = referenceAttrs(node);
    if (Object.keys(ref).length > 0) {
      extensionValues.push(create('sr:Reference', ref));
    }
    // Extension runtime đọc thật: form/sla reference, sr:service+mapping
    // cho service task (delegate serviceRegistryTask).
    if (p.formKey) {
      extensionValues.push(create('form:Reference', { key: p.formKey }));
    }
    if (p.slaKey) {
      extensionValues.push(create('sla:Reference', { key: p.slaKey }));
    }
    if (node.type === 'serviceTask' && p.recordActionKey) {
      extensionValues.push(create('sr:RecordAction', {
        actionKey: p.recordActionKey,
        targetVariable: p.recordTargetVariable || undefined,
        resultVariable: p.recordResultVariable || undefined,
        inputVariables: p.recordInputVariables || undefined,
        idempotency: p.recordIdempotency || undefined,
      }));
    }
    if (node.type === 'serviceTask' && p.serviceKey
      && !p.className && !p.expression && !p.recordActionKey) {
      extensionValues.push(create('sr:Service', {
        key: p.serviceKey, operation: p.operationKey || undefined,
      }));
      const inputs = parseMappings(p.mappingIn)
        .map((m) => ({ name: m.source, variable: m.target }));
      if (inputs.length > 0) {
        extensionValues.push(create('sr:InputMapping', {
          body: JSON.stringify(inputs),
        }));
      }
      const outputs = parseMappings(p.mappingOut)
        .map((m) => ({
          path: m.source, variable: m.target,
          missing: 'ignore', nullValue: 'setToNull',
        }));
      if (outputs.length > 0) {
        extensionValues.push(create('sr:OutputMapping', {
          body: JSON.stringify(outputs),
        }));
      }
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
    if (!p.repeatable && !p.required && !p.manualActivation
      && !p.completionNeutralRule) return undefined;
    const rule = (type: string, body = '${true}') => create(type, {
      condition: create('cmmn:Expression', { body }),
    });
    return create('cmmn:PlanItemControl', {
      repetitionRule: p.repeatable ? rule('cmmn:RepetitionRule') : undefined,
      requiredRule: p.required ? rule('cmmn:RequiredRule') : undefined,
      manualActivationRule: p.manualActivation
        ? rule('cmmn:ManualActivationRule') : undefined,
      completionNeutralRule: p.completionNeutralRule
        ? rule('cmmn:CompletionNeutralRule', p.completionNeutralRule)
        : undefined,
    });
  };

  // Planning table lồng nhóm: planningTableId = nhóm con,
  // planningTableParentId = nhóm cha hoặc owner (stage/humanTask).
  // Export lồng cmmn:PlanningTable trong planningTable cha thay vì
  // flatten mọi discretionary item vào table của owner.
  const ownerElFor = (node: CmmnNode): El => {
    const tableOwner = node.props.discretionaryParentId
      ? nodeById.get(node.props.discretionaryParentId) : undefined;
    if (tableOwner && (tableOwner.type === 'humanTask'
      || tableOwner.type === 'stage')) return defOf.get(tableOwner.id);
    const parent = parentOf(node);
    return parent ? stageElOf(parent) : planModel;
  };
  const ownerTableFor = (host: El): El => {
    if (!host.planningTable) {
      host.planningTable = create('cmmn:PlanningTable', {
        id: `${host.id}_planningTable`, tableItems: [],
      });
    }
    return host.planningTable;
  };
  const groupTables = new Map<string, El>();
  const groupTableFor = (
    groupId: string, ownerEl: El, parentId: string | undefined,
    seen: Set<string> = new Set(),
  ): El => {
    const existing = groupTables.get(groupId);
    if (existing) return existing;
    const table = create('cmmn:PlanningTable', {
      id: groupId, tableItems: [],
    });
    groupTables.set(groupId, table);
    // Parent là nhóm khác (có item nào đó khai báo) -> lồng vào nhóm
    // cha; parent là owner/trống/cycle -> lồng vào table của owner.
    const parentGroup = parentId && parentId !== groupId
      && !seen.has(parentId)
      && graph.nodes.some((n) => n.props.discretionary
        && (n.props.planningTableId === parentId
          || n.props.planningTableParentId === parentId))
      && !nodeById.has(parentId)
      ? parentId : undefined;
    if (parentGroup) {
      const parentNode = graph.nodes.find(
        (n) => n.props.planningTableId === parentGroup,
      );
      groupTableFor(
        parentGroup, ownerEl, parentNode?.props.planningTableParentId,
        new Set([...seen, groupId]),
      ).tableItems.push(table);
    } else {
      ownerTableFor(ownerEl).tableItems.push(table);
    }
    return table;
  };

  const caseFileItems: El[] = [];
  const caseFileItemDefinitions: El[] = [];
  for (const node of graph.nodes) {
    if (node.type === 'caseFileItem') {
      // OMG case file: definition ở definitions, item ở caseFileModel;
      // không có planItem (engine OSS không chạy case file — deploy chặn).
      const definition = create('cmmn:CaseFileItemDefinition', {
        id: `${node.id}_definition`, name: node.label,
        definitionType: node.props.definitionType || undefined,
        structureRef: node.props.dataObjectKey || undefined,
      });
      caseFileItemDefinitions.push(definition);
      defOf.get(node.id).definitionRef = definition;
      caseFileItems.push(defOf.get(node.id));
      continue;
    }
    const parent = parentOf(node);
    // Definition hoist lên stage bao (planFragment không chứa definitions);
    // stage con cũng là definition của stage cha.
    const definitionHost = parent ? stageElOf(parent) : planModel;
    definitionHost.planItemDefinitions.push(defOf.get(node.id));
    if (node.props.discretionary) {
      // Planning table lồng trong humanTask nếu discretionaryParentId trỏ
      // humanTask; còn lại hoist lên stage bao gần nhất (planFragment
      // không có planningTable trong schema CMMN). planningTableId ->
      // nhóm lồng trong table owner/nhóm cha (giữ cấu trúc, không flatten).
      const host = ownerElFor(node);
      const table = node.props.planningTableId
        ? groupTableFor(
          node.props.planningTableId, host,
          node.props.planningTableParentId,
        )
        : ownerTableFor(host);
      const item = create('cmmn:DiscretionaryItem', {
        id: `di_${node.id}`, name: node.label,
        definitionRef: defOf.get(node.id), itemControl: itemControl(node),
        entryCriteria: [], exitCriteria: [],
      });
      if (node.props.applicabilityRule) {
        // Planning table applicability: rule nằm trên planningTable
        // chứa item (nhóm lồng nếu có), item tham chiếu qua refs.
        const rule = create('cmmn:ApplicabilityRule', {
          id: `${node.id}_applicability`,
          condition: create('cmmn:Expression', {
            body: node.props.applicabilityRule,
          }),
        });
        table.applicabilityRules = [
          ...(table.applicabilityRules || []), rule,
        ];
        item.applicabilityRuleRefs = [rule];
      }
      table.tableItems.push(item);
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
    if (source.type === 'caseFileItem') {
      // OMG CaseFileItemOnPart: sourceRef trỏ caseFileItem, standardEvent
      // là transition (create/update/delete/...).
      sentry.onParts.push(create('cmmn:CaseFileItemOnPart', {
        id: `${edge.id}_onPart`, sourceRef: defOf.get(source.id),
        standardEvent: edge.standardEvent || defaultStandardEvent(source.type),
      }));
    } else if (sourceItem && sourceItem.$type === 'cmmn:PlanItem') {
      sentry.onParts.push(create('cmmn:PlanItemOnPart', {
        id: `${edge.id}_onPart`, sourceRef: sourceItem,
        standardEvent: edge.standardEvent || defaultStandardEvent(source.type),
      }));
    } else {
      // Discretionary source không có PlanItem cho onPart (sourceRef chỉ
      // nhận PlanItem, trỏ DiscretionaryItem engine có thể reject); giữ
      // source + standardEvent trong sr:reference attr riêng (không mượn
      // key/eventKey) để import khôi phục edge nguyên vẹn. Engine chỉ
      // thấy ifPart — partial đã biết.
      sentry.extensionElements = create('cmmn:ExtensionElements', {
        values: [create('sr:Reference', {
          sentrySourceId: source.id,
          sentryStandardEvent: edge.standardEvent
            || defaultStandardEvent(source.type),
        })],
      });
    }
    if (edge.generated) {
      const values = sentry.extensionElements?.values || [];
      values.push(create('sr:Reference', { sentryGenerated: 'true' }));
      sentry.extensionElements = create('cmmn:ExtensionElements', { values });
    }
    if (edge.condition) {
      sentry.ifPart = create('cmmn:IfPart', {
        condition: create('cmmn:Expression', { body: edge.condition }),
      });
    }
    fragmentEl(parentOf(target)).sentries.push(sentry);
    sentryOf.set(edge.id, sentry);
    if (target.type === 'caseFileItem') {
      // Case file item không có planItem để gắn criterion; giữ target
      // trong sr:reference để import khôi phục edge (validator cảnh báo).
      const values = sentry.extensionElements?.values || [];
      values.push(create('sr:Reference', { sentryTargetId: target.id }));
      sentry.extensionElements = create('cmmn:ExtensionElements', { values });
      continue;
    }
    const criterion = create(
      edge.kind === 'exit' ? 'cmmn:ExitCriterion' : 'cmmn:EntryCriterion',
      { id: `${edge.id}_criterion`, sentryRef: sentry },
    );
    const targetItem = itemOf.get(target.id);
    if (edge.kind === 'exit') targetItem.exitCriteria.push(criterion);
    else targetItem.entryCriteria.push(criterion);
  }

  // completionCondition -> exit sentry thật (ifPart) + exitCriterion trên
  // item của stage/fragment, engine thấy được; sr:reference vẫn giữ text
  // để import phân biệt với exit sentry thường.
  for (const node of graph.nodes) {
    const condition = node.props.completionCondition;
    if (!condition || !isContainer(node.type)) continue;
    const sentryId = `${node.id}_completionSentry`;
    if (sentryOf.has(sentryId)) continue;
    const sentry = create('cmmn:Sentry', {
      id: sentryId, name: 'completion', onParts: [],
      ifPart: create('cmmn:IfPart', {
        condition: create('cmmn:Expression', { body: condition }),
      }),
    });
    fragmentEl(parentOf(node)).sentries.push(sentry);
    sentryOf.set(sentryId, sentry);
    itemOf.get(node.id)?.exitCriteria.push(create('cmmn:ExitCriterion', {
      id: `${sentryId}_criterion`, sentryRef: sentry,
    }));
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

  // Engine CMMN resolve process/decision task qua khai báo
  // <process>/<decision> ở definitions (externalRef = key đích);
  // thiếu khai báo decision task fail "decisionKey is null".
  const externalRefs = (type: CmmnNodeType, prop: 'processKey' | 'decisionKey') =>
    [...new Set(graph.nodes
      .filter((n) => n.type === type && n.props[prop])
      .map((n) => n.props[prop] as string)
      // Expression key (${decVar}) không khai báo được:
      // id="${decVar}" invalid NCName, deploy 422. Compiler
      // dịch sang decisionRefExpression/processRefExpression.
      .filter((ref) => !ref.trim().startsWith('${')
        && !ref.trim().startsWith('#{')))];
  const processDecls = externalRefs('processTask', 'processKey')
    .map((ref) => create('cmmn:Process', {
      id: ref, name: ref, externalRef: ref,
    }));
  const decisionDecls = externalRefs('decisionTask', 'decisionKey')
    .map((ref) => create('cmmn:Decision', {
      id: ref, name: ref, externalRef: ref,
    }));

  const definitions = create('cmmn:Definitions', {
    id: `Definitions_${key}`,
    targetNamespace: 'http://orchestrate.example/cmmn',
    caseFileItemDefinitions: caseFileItemDefinitions.length
      ? caseFileItemDefinitions : undefined,
    processes: processDecls.length ? processDecls : undefined,
    decisions: decisionDecls.length ? decisionDecls : undefined,
    cases: [create('cmmn:Case', {
      id: key, name: name || key, casePlanModel: planModel,
      // cmmn:caseRoles/cmmn:role/@name; group mapping ở sr:reference
      // attr caseRoles (extensionElements dưới) để roundtrip đủ.
      caseRoles: (() => {
        const roles = parseCaseRoles(graph.caseProps?.caseRoles);
        return roles.length ? create('cmmn:CaseRoles', {
          role: roles.map((role) => create('cmmn:Role', {
            id: `role_${role.name.replace(/[^A-Za-z0-9_]/g, '_')}`,
            name: role.name,
          })),
        }) : undefined;
      })(),
      caseFileModel: caseFileItems.length
        ? create('cmmn:CaseFile', {
          id: 'caseFileModel', caseFileItems,
        }) : undefined,
      documentation: graph.caseProps?.documentation
        ? [create('cmmn:Documentation', {
          text: graph.caseProps.documentation,
        })] : undefined,
      extensionElements: (() => {
        const attrs: Record<string, string> = {};
        for (const field of CMMN_CASE_PROP_FIELDS) {
          if (field === 'documentation') continue;
          const value = graph.caseProps?.[field];
          if (value) attrs[field] = String(value);
        }
        const contract = formatDataContract(graph.variables)
          .split('\n').join('; ');
        if (contract) attrs.dataContract = contract;
        return Object.keys(attrs).length
          ? create('cmmn:ExtensionElements', {
            values: [create('sr:Reference', attrs)],
          }) : undefined;
      })(),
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
  'cmmn:Task': 'task',
  'cmmn:EventListener': 'genericEventListener',
  'cmmn:CaseFileItem': 'caseFileItem',
};

/** cmmn:Task/eventListener -> node type theo flowable:type/attr. */
function refineXmlType(def: El, base: CmmnNodeType): CmmnNodeType {
  if (def.$type === 'cmmn:Task') {
    const reference = (def.extensionElements?.values || [])
      .find((value: El) => value.$type === 'sr:Reference');
    if (reference?.auditTask === 'true') return 'auditTask';
    if (def.type === 'java') return 'serviceTask';
    if (def.type === 'script') return 'scriptTask';
    if (def.type === 'http') return 'httpTask';
    return 'task';
  }
  if (def.$type === 'cmmn:EventListener') {
    if (def.signalRef) return 'signalEventListener';
    if (def.variableName) return 'variableEventListener';
    return 'genericEventListener';
  }
  return base;
}

function propsFromDefinition(def: El, type: CmmnNodeType): CmmnNodeProps {
  const props: CmmnNodeProps = {};
  const values: El[] = def.extensionElements?.values || [];
  const reference = values.find((value) => value.$type === 'sr:Reference');
  if (reference) {
    props.serviceKey = reference.serviceKey || reference.key || undefined;
    props.operationKey = reference.operationKey || undefined;
    props.formKey = reference.formKey || undefined;
    props.slaKey = reference.slaKey || undefined;
    props.eventKey = reference.eventKey || undefined;
    props.dataObjectKey = reference.dataObjectKey || undefined;
    props.processKey = reference.processKey || undefined;
    props.caseKey = reference.caseKey || undefined;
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
    props.mappingIn = reference.mappingIn || undefined;
    props.mappingOut = reference.mappingOut || undefined;
    props.completionCondition = reference.completionCondition || undefined;
    props.parentId = reference.parentId || undefined;
    props.securityPolicyKey = reference.securityPolicyKey || undefined;
    props.sequenceKey = reference.sequenceKey || undefined;
    props.businessStatus = reference.businessStatus || undefined;
    props.caseViewPageKey = reference.caseViewPageKey || undefined;
    props.category = reference.category || undefined;
    props.discretionaryParentId = reference.discretionaryParentId || undefined;
    props.planningTableId = reference.planningTableId || undefined;
    props.planningTableParentId = reference.planningTableParentId || undefined;
    props.delegateExpression = reference.delegateExpression || undefined;
    props.className = reference.className || undefined;
    props.expression = reference.expression || undefined;
    props.scriptFormat = reference.scriptFormat || undefined;
    props.script = reference.script || undefined;
    props.httpMethod = reference.httpMethod || undefined;
    props.httpUrl = reference.httpUrl || undefined;
    props.httpHeaders = reference.httpHeaders || undefined;
    props.httpBody = reference.httpBody || undefined;
    props.signalRef = reference.signalRef || undefined;
    props.variableName = reference.variableName || undefined;
    props.variableChangeType = reference.variableChangeType || undefined;
    props.channelKey = reference.channelKey || undefined;
    props.correlation = reference.correlation || undefined;
    props.definitionType = reference.definitionType || undefined;
    props.multiplicity = reference.multiplicity || undefined;
    props.timerCycle = reference.timerCycle || undefined;
    props.lifecycleKind = reference.lifecycleKind === 'alternate'
      ? 'alternate' : reference.lifecycleKind === 'primary' ? 'primary' : undefined;
    props.lifecycleOrder = reference.lifecycleOrder != null
      && Number.isFinite(Number(reference.lifecycleOrder))
      ? Number(reference.lifecycleOrder) : undefined;
    props.lifecycleProcess = reference.lifecycleProcess || undefined;
    props.lifecycleCondition = reference.lifecycleCondition || undefined;
    props.lifecycleEntryCondition = reference.lifecycleEntryCondition || undefined;
    props.lifecycleReturnStageId = reference.lifecycleReturnStageId || undefined;
    props.lifecycleReturnCondition = reference.lifecycleReturnCondition || undefined;
    props.lifecyclePreset = reference.lifecyclePreset || undefined;
    props.approvalApproveStageId = reference.approvalApproveStageId || undefined;
    props.approvalRejectStageId = reference.approvalRejectStageId || undefined;
    props.lifecycleTransition = ['auto', 'user', 'resolve'].includes(reference.lifecycleTransition)
      ? reference.lifecycleTransition : undefined;
    props.emailTo = reference.emailTo || undefined;
    props.emailSubject = reference.emailSubject || undefined;
    props.emailBody = reference.emailBody || undefined;
    props.assigneeType = ['user', 'group', 'expression', 'decision', 'initiator']
      .includes(reference.assigneeType) ? reference.assigneeType : undefined;
    props.assigneeExpression = reference.assigneeExpression || undefined;
    props.routingDecisionKey = reference.routingDecisionKey || undefined;
    props.automationKind = ['email', 'generateDocument', 'searchDuplicate',
      'updateVariables'].includes(reference.automationKind)
      ? reference.automationKind : undefined;
    props.documentTemplate = reference.documentTemplate || undefined;
    props.documentTemplateKey = reference.documentTemplateKey || undefined;
    props.documentOutputFormat = ['word', 'pdf', 'text']
      .includes(reference.documentOutputFormat)
      ? reference.documentOutputFormat : undefined;
    props.documentOutputVariable =
      reference.documentOutputVariable || undefined;
    props.documentName = reference.documentName || undefined;
    props.duplicateKeyFields = reference.duplicateKeyFields || undefined;
    props.updateVariables = reference.updateVariables || undefined;
    if (reference.approvalLinkEnabled != null) {
      props.approvalLinkEnabled = reference.approvalLinkEnabled === 'true';
    }
    if (reference.waitForChild != null) {
      props.waitForChild = reference.waitForChild === 'true';
    }
    props.assignmentTarget = reference.assignmentTarget || undefined;
    if (reference.authorityEnforce != null) {
      props.authorityEnforce = reference.authorityEnforce === 'true';
    }
    props.authorityAmountVariable =
      reference.authorityAmountVariable || undefined;
    if (reference.segregationOfDuties != null) {
      props.segregationOfDuties = reference.segregationOfDuties === 'true';
    }
  }
  const recordActionEl = values
    .find((value) => value.$type === 'sr:RecordAction');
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
  const formRef = values.find((value) => value.$type === 'form:Reference');
  if (formRef?.key) props.formKey = formRef.key;
  const slaRef = values.find((value) => value.$type === 'sla:Reference');
  if (slaRef?.key) props.slaKey = slaRef.key;
  const serviceEl = values.find((value) => value.$type === 'sr:Service');
  if (serviceEl) {
    props.serviceKey = props.serviceKey || serviceEl.key || undefined;
    props.operationKey = props.operationKey || serviceEl.operation || undefined;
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
  // isBlocking mặc định true trong schema; chỉ giữ khi non-blocking.
  if (def.isBlocking === false) props.blocking = false;
  if (type === 'serviceTask') {
    props.delegateExpression = props.delegateExpression
      || def.delegateExpression || undefined;
    props.className = props.className || def.class || undefined;
    props.expression = props.expression || def.expression || undefined;
  }
  if (type === 'scriptTask') {
    props.scriptFormat = props.scriptFormat || def.scriptFormat || undefined;
    props.script = props.script || values
      .find((value) => value.$type === 'flowable:Script')?.body || undefined;
  }
  if (type === 'httpTask') {
    const fieldValue = (name: string) => {
      const field = values.find((value) => value.$type === 'flowable:Field'
        && value.name === name);
      return field?.stringValue || field?.expression || undefined;
    };
    props.httpMethod = props.httpMethod || fieldValue('requestMethod');
    props.httpUrl = props.httpUrl || fieldValue('requestUrl');
    props.httpHeaders = props.httpHeaders || fieldValue('requestHeaders');
    props.httpBody = props.httpBody || fieldValue('requestBody');
  }
  if (type === 'signalEventListener') {
    props.signalRef = props.signalRef || def.signalRef || undefined;
  }
  if (type === 'variableEventListener') {
    props.variableName = props.variableName || def.variableName || undefined;
    props.variableChangeType = props.variableChangeType
      || def.variableChangeType || undefined;
  }
  if (type === 'genericEventListener') {
    props.eventKey = props.eventKey || values
      .find((value) => value.$type === 'flowable:EventType')?.body || undefined;
    props.channelKey = props.channelKey || values
      .find((value) => value.$type === 'flowable:ChannelKey')?.body || undefined;
    if (!props.correlation) {
      props.correlation = formatMappings(values
        .filter((value) => value.$type === 'flowable:EventCorrelationParameter')
        .map((value) => ({ source: value.name, target: value.value })));
    }
    if (!props.mappingOut) {
      props.mappingOut = formatMappings(values
        .filter((value) => value.$type === 'flowable:EventOutParameter')
        .map((value) => ({ source: value.source, target: value.target })));
    }
  }
  if (type === 'caseFileItem') {
    props.multiplicity = props.multiplicity
      || (def.multiplicity && def.multiplicity !== 'Unspecified'
        ? def.multiplicity : undefined);
    const definitionType = def.definitionRef?.definitionType;
    props.definitionType = props.definitionType
      || (definitionType
        && !definitionType.endsWith('/Unspecified')
        ? definitionType : undefined);
    props.dataObjectKey = props.dataObjectKey
      || def.definitionRef?.structureRef || undefined;
  }
  if (type === 'stage' && def.autoComplete !== undefined) {
    props.autoComplete = def.autoComplete;
  }
  props.documentation = def.documentation?.[0]?.text || undefined;
  return props;
}

function applyItemControl(props: CmmnNodeProps, item: El): void {
  const control = item.itemControl;
  if (control) {
    if (control.repetitionRule) props.repeatable = true;
    if (control.requiredRule) props.required = true;
    if (control.manualActivationRule) props.manualActivation = true;
    const neutral = control.completionNeutralRule?.condition?.body;
    if (neutral) props.completionNeutralRule = neutral;
  }
  // Applicability rule của discretionary item (planning table).
  const applicability = item.applicabilityRuleRefs?.[0]?.condition?.body;
  if (applicability) props.applicabilityRule = applicability;
}

/** Đọc CMMN XML (import / definition chỉ có xml) về graph editor. */
export async function cmmnXmlToGraph(xml: string): Promise<CmmnGraph> {
  const m = cmmnModdle();
  const { rootElement: definitions } = await m.fromXML(xml);
  const caseEl = (definitions.cases || [])[0];
  const planModel = caseEl?.casePlanModel;
  if (!planModel) throw new Error(tr('cmmn.xMLHasNoCmmnCaseCasePlanModel'));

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
  const definitionById = new Map<string, El>();
  let fallbackX = 90;
  const ensureNode = (def: El): CmmnNode | undefined => {
    if (!def?.id) return undefined;
    const existing = nodeById.get(def.id);
    if (existing) { definitionById.set(def.id, def); return existing; }
    const baseType = XML_TYPE_MAP[def.$type];
    if (!baseType) return undefined;
    const type = refineXmlType(def, baseType);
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
    definitionById.set(node.id, def);
    graph.nodes.push(node);
    return node;
  };

  // Đi theo planItems/planningTable để biết parent + discretionary +
  // itemControl + criteria; definitions không có item vẫn thành node.
  const criteria: { kind: 'entry' | 'exit'; targetId: string; sentry: El }[] = [];
  const declaredParents = new Map<string, string>();
  // Planning table đệ quy: table lồng trong table và lồng trong
  // humanTask đều đọc discretionary item (trước đây bỏ qua). Owner là
  // stage/humanTask chứa table; parentId hình học chỉ đặt khi owner là
  // container, còn discretionaryParentId luôn giữ owner thật.
  const collectTable = (table: El | undefined, parentId: string | undefined,
    ownerId: string | undefined, groupId?: string,
    groupParentId?: string) => {
    for (const item of table?.tableItems || []) {
      if (item.$type === 'cmmn:PlanningTable') {
        // Nhóm lồng: giữ planningTableId + parent chain (nhóm cha
        // hoặc owner) thay vì flatten vào owner.
        collectTable(
          item, parentId, ownerId, item.id,
          groupId ?? (ownerId && ownerId !== 'planModel'
            ? ownerId : undefined),
        );
        continue;
      }
      const node = ensureNode(item.definitionRef);
      if (!node) continue;
      node.props.discretionary = true;
      if (groupId) {
        node.props.planningTableId = groupId;
        node.props.planningTableParentId = groupParentId;
      } else {
        // Item trực tiếp trong table owner: cấu trúc XML là thật,
        // bỏ group props cũ (sr:reference) nếu không khớp.
        delete node.props.planningTableId;
        delete node.props.planningTableParentId;
      }
      if (ownerId && ownerId !== 'planModel') {
        node.props.discretionaryParentId = ownerId;
      }
      const owner = ownerId ? nodeById.get(ownerId) : undefined;
      if (owner && isContainer(owner.type)) node.props.parentId = owner.id;
      else if (parentId && !node.props.parentId) node.props.parentId = parentId;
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
  };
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
    collectTable(fragment.planningTable, parentId, fragment.id);
    // Fragment con: definition stage/planFragment thuộc fragment này.
    for (const def of fragment.planItemDefinitions || []) {
      if (def.$type === 'cmmn:Stage' || def.$type === 'cmmn:PlanFragment') {
        walkFragment(def, def.id);
      }
    }
  };
  walkFragment(planModel);
  // Planning table lồng trong humanTask definition (không nằm trong
  // fragment nào): quét mọi humanTask đã biết + definition của chúng.
  const scannedTables = new Set<string>();
  const scanHumanTables = () => {
    let added = false;
    for (const node of [...graph.nodes]) {
      if (node.type !== 'humanTask') continue;
      const def = definitionById.get(node.id);
      if (!def?.planningTable || scannedTables.has(node.id)) continue;
      scannedTables.add(node.id);
      const before = graph.nodes.length;
      collectTable(def.planningTable, node.props.parentId, node.id);
      if (graph.nodes.length > before) added = true;
    }
    if (added) scanHumanTables();
  };
  scanHumanTables();
  // Case file model (OMG): item không nằm trong fragment nào.
  const collectCaseFileItems = (items: El[] | undefined) => {
    for (const item of items || []) {
      ensureNode(item);
      collectCaseFileItems(item.children?.caseFileItems);
    }
  };
  collectCaseFileItems(caseEl.caseFileModel?.caseFileItems);
  for (const [nodeId, parentId] of declaredParents) {
    const node = nodeById.get(nodeId);
    const parent = nodeById.get(parentId);
    if (node && parent && isContainer(parent.type)) node.props.parentId = parentId;
  }

  const sentryGenerated = (sentry: El): boolean => (sentry.extensionElements?.values || [])
    .some((value: El) => value.$type === 'sr:Reference'
      && value.sentryGenerated === 'true');
  for (const { kind, targetId, sentry } of criteria) {
    const condition = sentry.ifPart?.condition?.body || undefined;
    const onParts: El[] = (sentry.onParts || [])
      .filter((onPart: El) => (onPart.$type === 'cmmn:PlanItemOnPart'
        && onPart.sourceRef?.definitionRef?.id)
        || (onPart.$type === 'cmmn:CaseFileItemOnPart'
          && onPart.sourceRef?.id));
    if (onParts.length === 0) {
      // Exit sentry ifPart-only trên stage/fragment = completionCondition
      // (của mình sinh ra hoặc XML ngoài): khôi phục vào props, không
      // dựng edge ma.
      const target = nodeById.get(targetId);
      if (kind === 'exit' && condition && target && isContainer(target.type)) {
        target.props.completionCondition = condition;
        continue;
      }
      // Discretionary source: khôi phục từ sr:reference (attr riêng mới,
      // hoặc key/eventKey của bản cũ).
      const reference = (sentry.extensionElements?.values || [])
        .find((value: El) => value.$type === 'sr:Reference'
          && (value.sentrySourceId
            || (typeof value.key === 'string'
              && value.key.startsWith('sentrySource:'))));
      const sourceId = reference?.sentrySourceId
        || reference?.key?.slice('sentrySource:'.length);
      if (sourceId && nodeById.has(sourceId)) {
        graph.edges.push({
          id: sentry.id, kind, source: sourceId, target: targetId,
          condition,
          standardEvent: reference.sentryStandardEvent
            || reference.eventKey || undefined,
          label: sentry.name || undefined,
          waypoints: diWaypoints.get(sentry.id),
          generated: sentryGenerated(sentry) || undefined,
        });
      }
      continue;
    }
    onParts.forEach((onPart, index) => {
      graph.edges.push({
        id: onParts.length > 1 ? `${sentry.id}_${index + 1}` : sentry.id,
        kind,
        source: onPart.$type === 'cmmn:CaseFileItemOnPart'
          ? onPart.sourceRef.id
          : onPart.sourceRef.definitionRef?.id || onPart.sourceRef.id,
        target: targetId,
        condition,
        standardEvent: onPart.standardEvent || undefined,
        label: sentry.name || undefined,
        waypoints: diWaypoints.get(sentry.id),
        generated: sentryGenerated(sentry) || undefined,
      });
    });
  }
  // Sentry target caseFileItem: không criterion, target ở sr:reference.
  const knownSentryIds = new Set(graph.edges.map((e) => e.id));
  const scanSentries = (fragment: El) => {
    for (const sentry of fragment.sentries || []) {
      const reference = (sentry.extensionElements?.values || [])
        .find((value: El) => value.$type === 'sr:Reference'
          && value.sentryTargetId);
      if (!reference || knownSentryIds.has(sentry.id)) continue;
      const onPart = (sentry.onParts || [])[0];
      const sourceId = onPart?.$type === 'cmmn:CaseFileItemOnPart'
        ? onPart.sourceRef?.id
        : onPart?.sourceRef?.definitionRef?.id
          || onPart?.sourceRef?.id || reference.sentrySourceId;
      if (sourceId && nodeById.has(sourceId)
        && nodeById.has(reference.sentryTargetId)) {
        graph.edges.push({
          id: sentry.id, kind: 'entry', source: sourceId,
          target: reference.sentryTargetId,
          condition: sentry.ifPart?.condition?.body || undefined,
          standardEvent: onPart?.standardEvent
            || reference.sentryStandardEvent || undefined,
          label: sentry.name || undefined,
          waypoints: diWaypoints.get(sentry.id),
          generated: sentryGenerated(sentry) || undefined,
        });
      }
    }
    for (const def of fragment.planItemDefinitions || []) {
      if (def.$type === 'cmmn:Stage' || def.$type === 'cmmn:PlanFragment') {
        scanSentries(def);
      }
    }
  };
  scanSentries(planModel);
  const ids = new Set(graph.nodes.map((n) => n.id));
  graph.edges = graph.edges.filter(
    (edge) => ids.has(edge.source) && ids.has(edge.target),
  );
  const caseReference = (caseEl.extensionElements?.values || [])
    .find((value: El) => value.$type === 'sr:Reference');
  const xmlCaseRoles = formatCaseRoles(
    (caseEl.caseRoles?.role || [])
      .filter((role: El) => role.name)
      .map((role: El) => ({ name: String(role.name), groups: [] })),
  );
  if (caseReference || caseEl.documentation?.[0]?.text || xmlCaseRoles) {
    const caseProps: Record<string, string> = {};
    for (const field of CMMN_CASE_PROP_FIELDS) {
      if (field !== 'documentation' && caseReference?.[field]) {
        caseProps[field] = caseReference[field];
      }
    }
    // sr:reference giữ cả group mapping; XML ngoài chỉ có tên role.
    if (!caseProps.caseRoles && xmlCaseRoles) {
      caseProps.caseRoles = xmlCaseRoles;
    }
    if (caseEl.documentation?.[0]?.text) {
      caseProps.documentation = caseEl.documentation[0].text;
    }
    if (Object.keys(caseProps).length) {
      graph.caseProps = caseProps as CmmnGraph['caseProps'];
    }
    if (caseReference?.dataContract) {
      const variables = parseDataContract(
        String(caseReference.dataContract).split(';').join('\n'),
      );
      if (variables.length) graph.variables = variables;
    }
  }
  return graph;
}

/** Key reference hợp lệ: chữ đầu, sau là chữ/số/_/./- (không khoảng trắng). */
export const CMMN_KEY_PATTERN = /^[A-Za-z][\w.-]*$/;
const IDENT_PATTERN = /^[A-Za-z_][\w.]*$/;
const DURATION_PATTERN = /^P(?:\d+(?:[.,]\d+)?[YMWD])*(?:T(?:\d+(?:[.,]\d+)?[HMS])*)?$/;
const CONTRACT_TYPES = new Set([
  'string', 'number', 'integer', 'long', 'double', 'boolean', 'date',
  'datetime', 'object', 'array', 'any',
]);

export interface CmmnProblemItem {
  message: string;
  nodeId?: string;
  edgeId?: string;
}

/**
 * Validate client: cấu trúc + format reference (key/assignee/candidates/
 * timer/condition/mapping/data contract/case props) trước khi gọi backend.
 */
export function cmmnLocalProblemItems(graph: CmmnGraph): CmmnProblemItem[] {
  const problems: CmmnProblemItem[] = [];
  const add = (message: string, nodeId?: string, edgeId?: string) => {
    problems.push({ message, nodeId, edgeId });
  };
  if (graph.nodes.length === 0) add(tr('cmmn.theCaseHasNoPlanItemsYet'));
  const byId = new Map(graph.nodes.map((n) => [n.id, n]));
  const seenIds = new Set<string>();
  const checkKey = (label: string, value: string | undefined, node: CmmnNode) => {
    if (value && !CMMN_KEY_PATTERN.test(value.trim())) {
      add(`"${node.label}" ${label} "${value}" sai format key `
        + tr('cmmn.firstCharacterNoSpaces'), node.id);
    }
  };
  // One row per distinct bad condition on a node: the Lifecycle
  // entry condition and the sentry edge generated from it are the
  // same condition, not two problems.
  const reportedConditions = new Set<string>();
  const checkCondition = (label: string, value: string | undefined,
    nodeId?: string, edgeId?: string, ownerId?: string) => {
    if (!value) return;
    // Full EL grammar, not just the ${...} wrapper: ${approved &&}
    // must flag here, not at case start.
    if (!isValidCondition(value)) {
      const key = `${ownerId ?? nodeId ?? ''}|${value.trim()}`;
      if (reportedConditions.has(key)) return;
      reportedConditions.add(key);
      add(tr('cmmn.hasABadConditionFormatEG', [label, value]),
        nodeId, edgeId);
    }
  };
  const checkPeople = (label: string, value: string | undefined,
    nodeId?: string) => {
    if (!value) return;
    for (const part of value.split(',').map((v) => v.trim()).filter(Boolean)) {
      if (!IDENT_PATTERN.test(part) && !/^\$\{[\s\S]+\}$/.test(part)) {
        add(tr('cmmn.hasABadFormatUserGroupOr', [label, part]), nodeId);
      }
    }
  };

  for (const node of graph.nodes) {
    if (seenIds.has(node.id)) add(tr('cmmn.nodeIdIsDuplicated', [node.id]), node.id);
    seenIds.add(node.id);
    if (!CMMN_KEY_PATTERN.test(node.id)) {
      add(`Node id "${node.id}" sai format key.`, node.id);
    }
    const p = node.props;
    if (node.type === 'processTask' && !p.processKey) {
      add(tr('cmmn.processTaskHasNoTargetProcessSelected', [node.label]), node.id);
    }
    if (node.type === 'caseTask' && !p.caseKey) {
      add(tr('cmmn.caseTaskHasNoTargetCaseSelected', [node.label]), node.id);
    }
    if (node.type === 'decisionTask' && !p.decisionKey
      && !p.decisionServiceKey) {
      add(tr('cmmn.decisionTaskHasNoDecisionSelected', [node.label]), node.id);
    }
    if (node.type === 'auditTask' && !p.auditType) {
      add(tr('cmmn.auditTaskHasNoAuditType', [node.label]), node.id);
    }
    if (p.decisionKey && p.decisionServiceKey) {
      add(tr('common.taskSelectsOnlyADecisionOrDecision', [node.label]),
        node.id);
    }
    if (node.type === 'serviceTask' && !p.serviceKey && !p.delegateExpression
      && !p.automationKind && !p.className && !p.expression
      && !p.notificationKey) {
      add(tr('cmmn.serviceTaskHasNoServiceDelegateClass', [node.label]),
        node.id);
    }
    if (node.type === 'scriptTask' && !p.script) {
      add(tr('cmmn.scriptTaskHasNoScript', [node.label]), node.id);
    }
    if (node.type === 'httpTask' && !p.httpUrl) {
      add(tr('cmmn.hTTPTaskHasNoURL', [node.label]), node.id);
    }
    if (node.type === 'signalEventListener' && !p.signalRef) {
      add(tr('cmmn.signalEventHasNoSignalReference', [node.label]), node.id);
    }
    if (node.type === 'variableEventListener' && !p.variableName) {
      add(tr('cmmn.variableEventHasNoVariableName', [node.label]), node.id);
    }
    if (node.type === 'genericEventListener' && !p.eventKey) {
      add(tr('cmmn.eventListenerHasNoEventSelectedEvent', [node.label]),
        node.id);
    }
    if (node.type === 'caseFileItem') {
      // Same wording as the server problem so the panel dedupes and
      // the warning matches real deploy behaviour (deploy allowed).
      add(tr('cmmn.problemCaseFile', [node.label]), node.id);
    }
    if (node.type === 'timerEvent') {
      if (!p.timerDuration) {
        add(tr('cmmn.timerEventHasNoDuration', [node.label]), node.id);
      } else if (!DURATION_PATTERN.test(p.timerDuration.trim())
        || p.timerDuration.trim() === 'P' || p.timerDuration.trim() === 'PT') {
        add(`Timer event "${node.label}" duration "${p.timerDuration}" `
          + tr('cmmn.isNotISO8601EGPT4H'), node.id);
      }
      if (p.timerCycle && !/^R\d*\//.test(p.timerCycle.trim())) {
        add(`Timer event "${node.label}" cycle "${p.timerCycle}" `
          + tr('cmmn.isNotAnISO8601RepeatingInterval'), node.id);
      }
    }
    for (const [label, value] of [
      ['form', p.formKey], ['SLA', p.slaKey], ['service', p.serviceKey],
      ['event', p.eventKey], ['data', p.dataObjectKey],
      ['process', p.processKey], ['case', p.caseKey],
      ['decision', p.decisionKey], ['routing decision', p.routingDecisionKey],
      ['channel', p.channelKey],
      ['security policy', p.securityPolicyKey],
      ['sequence', p.sequenceKey], ['case view page', p.caseViewPageKey],
    ] as [string, string | undefined][]) checkKey(label, value, node);
    if (p.assigneeType === 'decision' && !p.routingDecisionKey) {
      add(tr('cmmn.routesByDecisionButHasNotSelected', [node.label])
        + 'routing decision key.', node.id);
    }
    if (p.assigneeType === 'expression' && !p.assigneeExpression) {
      add(tr('cmmn.routesByExpressionButHasNotEntered', [node.label])
        + 'assignee expression.', node.id);
    }
    if (node.type === 'humanTask') {
      const problem = assignmentTargetProblem(p.assignmentTarget);
      if (problem) add(`"${node.label}": ${problem}.`, node.id);
    }
    checkPeople(`"${node.label}" assignee`, p.assignee, node.id);
    checkPeople(`"${node.label}" candidates`, p.candidates, node.id);
    checkCondition(`"${node.label}" ${tr('cmmn.fieldEntryCriterion')}`, p.lifecycleCondition, node.id);
    checkCondition(`"${node.label}" ${tr('cmmn.fieldCompletion')}`, p.completionCondition, node.id);
    checkCondition(`"${node.label}" ${tr('cmmn.fieldCompletionNeutral')}`,
      p.completionNeutralRule, node.id);
    checkCondition(`"${node.label}" ${tr('cmmn.fieldApplicability')}`,
      p.applicabilityRule, node.id);
    if (p.applicabilityRule && !p.discretionary) {
      add(tr('cmmn.hasAnApplicabilityRuleButHasNot', [node.label])
        + `${tr('common.discretionary')}.`, node.id);
    }
    for (const [label, mapping] of [['mapping in', p.mappingIn],
      ['mapping out', p.mappingOut]] as [string, string | undefined][]) {
      if (!mapping) continue;
      for (const part of mapping.split(';').map((v) => v.trim()).filter(Boolean)) {
        const [source, ...rest] = part.split('=');
        if (!IDENT_PATTERN.test(source.trim())
          || !IDENT_PATTERN.test(rest.join('=').trim())) {
          add(`"${node.label}" ${label} "${part}" sai format source=target.`,
            node.id);
        }
      }
    }
    if (p.parentId) {
      const parent = byId.get(p.parentId);
      if (!parent || !isContainer(parent.type)) {
        add(tr('cmmn.isInsideAContainerThatDoesNot', [node.label]), node.id);
      }
    }
    // Chuỗi parent vòng tròn (backend CmmnValidator cũng chặn): báo ngay
    // ở editor thay vì để step biến mất khỏi Lifecycle.
    {
      const seenChain = new Set<string>([node.id]);
      let cursor = p.parentId;
      while (cursor) {
        if (seenChain.has(cursor)) {
          add(tr('cmmn.parentChainCircular', [node.label]), node.id);
          break;
        }
        seenChain.add(cursor);
        cursor = byId.get(cursor)?.props.parentId;
      }
    }
    for (const targetId of [p.approvalApproveStageId,
      p.approvalRejectStageId]) {
      if (targetId && byId.get(targetId)?.type !== 'stage') {
        add(tr('cmmn.approvalStageMissing', [node.label]), node.id);
        break;
      }
    }
    if (p.lifecycleReturnStageId
      && byId.get(p.lifecycleReturnStageId)?.type !== 'stage') {
      add(tr('cmmn.returnStageMissing', [node.label]), node.id);
    }
    if (p.discretionaryParentId) {
      const owner = byId.get(p.discretionaryParentId);
      if (!owner || (owner.type !== 'stage' && owner.type !== 'humanTask')) {
        add(tr('cmmn.planningTableOwnerIsNotAStage', [node.label]),
          node.id);
      }
      if (!p.discretionary) {
        add(tr('cmmn.hasAPlanningTableOwnerButHas', [node.label])
          + `${tr('common.discretionary')}.`, node.id);
      }
    }
    if (p.planningTableId && !p.discretionary) {
      add(tr('cmmn.hasAPlanningTableGroupButHas', [node.label])
        + `${tr('common.discretionary')}.`, node.id);
    }
    if (p.planningTableId && p.planningTableParentId === p.planningTableId) {
      add(tr('cmmn.planningTableGroupIsItsOwnParent', [node.label]),
        node.id);
    }
    if (p.planningTableId && byId.has(p.planningTableId)) {
      add(`"${node.label}" planning table group id `
        + tr('cmmn.hasADuplicateNodeId', [p.planningTableId]), node.id);
    }
    if (p.planningTableParentId) {
      // Parent chain của nhóm không được vòng tròn.
      const seenGroups = new Set<string>();
      let cursor: string | undefined = p.planningTableParentId;
      while (cursor && !byId.has(cursor)) {
        if (seenGroups.has(cursor)) {
          add(tr('cmmn.planningTableGroupParentChainIsCircular', [node.label])
            + tr('cmmn.at', [cursor]), node.id);
          break;
        }
        seenGroups.add(cursor);
        cursor = graph.nodes.find(
          (n) => n.props.planningTableId === cursor,
        )?.props.planningTableParentId;
      }
    }
    if (p.planningTableParentId && !byId.has(p.planningTableParentId)
      && !graph.nodes.some(
        (n) => n.props.planningTableId === p.planningTableParentId,
      )) {
      add(`"${node.label}" planning table parent `
        + tr('cmmn.isNotAGroupOwner', [p.planningTableParentId]), node.id);
    }
    if (isContainer(node.type)
      && !graph.nodes.some((n) => n.props.parentId === node.id)) {
      add(node.type === 'planFragment'
        ? tr('cmmn.problemPlanFragmentEmpty', [node.label])
        : tr('cmmn.problemStageEmpty', [node.label]), node.id);
    }
  }

  // Case props + data contract.
  const cp = graph.caseProps || {};
  for (const [label, value] of [
    ['security policy', cp.securityPolicyKey], ['sequence', cp.sequenceKey],
    ['case view page', cp.caseViewPageKey],
  ] as [string, string | undefined][]) {
    if (value && !CMMN_KEY_PATTERN.test(value.trim())) {
      add(`Case ${label} "${value}" sai format key.`);
    }
  }
  if (cp.initiator && !IDENT_PATTERN.test(cp.initiator.trim())) {
    add(tr('cmmn.caseInitiatorHasABadVariableName', [cp.initiator]));
  }
  checkPeople('Case candidate starter groups', cp.candidateStarterGroups);
  for (const role of parseCaseRoles(cp.caseRoles)) {
    for (const group of role.groups) {
      // Group id cho phép gạch ngang/chấm (vd loan-reviewers).
      if (!/^[A-Za-z_][\w.-]*$/.test(group)) {
        add(`Case role "${role.name}" group "${group}" sai format `
          + '(role:group1,group2; role2).');
      }
    }
  }
  const seenVars = new Set<string>();
  for (const variable of graph.variables || []) {
    if (!IDENT_PATTERN.test(variable.name)) {
      add(tr('cmmn.dataContractVariableHasABadName', [variable.name]));
    }
    if (seenVars.has(variable.name)) {
      add(tr('cmmn.dataContractVariableIsDuplicated', [variable.name]));
    }
    seenVars.add(variable.name);
    if (variable.type && !CONTRACT_TYPES.has(variable.type.toLowerCase())) {
      add(tr('cmmn.dataContractHasAnUnknownType', [variable.name, variable.type])
        + `(${[...CONTRACT_TYPES].join('/')}).`);
    }
  }

  const seenEdges = new Set<string>();
  for (const edge of graph.edges) {
    const source = byId.get(edge.source);
    const target = byId.get(edge.target);
    if (!source || !target) {
      add(tr('cmmn.sentryPointsToANodeThatDoes', [edge.id]), undefined, edge.id);
      continue;
    }
    if (edge.source === edge.target) {
      add(tr('cmmn.sentryConnectsToItself', [source.label]), source.id, edge.id);
    }
    const key = `${edge.kind}:${edge.source}->${edge.target}`;
    if (seenEdges.has(key)) {
      add(tr('cmmn.sentryIsDuplicated', [edge.kind, source.label, target.label]),
        target.id, edge.id);
    }
    seenEdges.add(key);
    if (edge.standardEvent
      && !(CMMN_STANDARD_EVENTS as readonly string[]).includes(edge.standardEvent)) {
      add(`Sentry "${source.label}" → "${target.label}" standardEvent `
        + tr('cmmn.isInvalid', [edge.standardEvent]), target.id, edge.id);
    }
    checkCondition(`Sentry "${source.label}" → "${target.label}" condition`,
      edge.condition, target.id, edge.id,
      edge.kind === 'exit' ? source.id : target.id);
  }
  return problems;
}

/** Kiểm tra nhanh phía client (chỉ message). */
export function cmmnLocalProblems(graph: CmmnGraph): string[] {
  return cmmnLocalProblemItems(graph).map((item) => item.message);
}

/**
 * Where-used mở rộng: reference node + case props + biến trong sentry
 * condition/completion/data contract. nodeIds rỗng = cấp case.
 */
export function cmmnWhereUsed(
  graph: CmmnGraph,
): { kind: string; key: string; nodeIds: string[] }[] {
  const fields: [string, keyof CmmnNodeProps][] = [
    ['form', 'formKey'], ['sla', 'slaKey'], ['service', 'serviceKey'],
    ['event', 'eventKey'], ['data', 'dataObjectKey'],
    ['process', 'processKey'], ['case', 'caseKey'], ['decision', 'decisionKey'],
    ['channel', 'channelKey'], ['signal', 'signalRef'],
    ['variable', 'variableName'],
    ['security', 'securityPolicyKey'], ['sequence', 'sequenceKey'],
    ['status', 'businessStatus'], ['caseView', 'caseViewPageKey'],
    ['category', 'category'], ['routingDecision', 'routingDecisionKey'],
    ['documentTemplate', 'documentTemplate'],
    ['template', 'documentTemplateKey'],
  ];
  const map = new Map<string, { kind: string; key: string; nodeIds: string[] }>();
  const put = (kind: string, key: string | undefined, nodeId?: string) => {
    if (!key) return;
    const id = `${kind}:${key}`;
    const entry = map.get(id) || { kind, key, nodeIds: [] };
    if (nodeId && !entry.nodeIds.includes(nodeId)) entry.nodeIds.push(nodeId);
    map.set(id, entry);
  };
  for (const node of graph.nodes) {
    for (const [kind, field] of fields) {
      const key = node.props[field];
      if (typeof key === 'string') put(kind, key, node.id);
    }
    const completionVar = node.props.completionCondition
      ?.match(/\$\{\s*!?([A-Za-z_][\w.]*)/)?.[1];
    put('variable', completionVar, node.id);
  }
  const cp = graph.caseProps || {};
  put('security', cp.securityPolicyKey);
  put('sequence', cp.sequenceKey);
  put('status', cp.businessStatus);
  put('caseView', cp.caseViewPageKey);
  put('category', cp.category);
  put('initiator', cp.initiator);
  for (const group of (cp.candidateStarterGroups || '').split(',')) {
    put('starterGroup', group.trim() || undefined);
  }
  for (const role of parseCaseRoles(cp.caseRoles)) {
    put('caseRole', role.name);
    for (const group of role.groups) put('caseRoleGroup', group);
  }
  for (const variable of graph.variables || []) {
    put('variable', variable.name);
  }
  for (const edge of graph.edges) {
    const variable = edge.condition?.match(/\$\{\s*!?([A-Za-z_][\w.]*)/)?.[1];
    put('variable', variable, edge.target);
  }
  return [...map.values()].sort((a, b) => a.kind.localeCompare(b.kind)
    || a.key.localeCompare(b.key));
}

export interface CmmnDiffItem {
  kind: 'add' | 'remove' | 'change';
  label: string;
  nodeId?: string;
  ghost?: {
    id: string; label: string; type: CmmnNodeType;
    x: number; y: number; w?: number; h?: number;
  };
}

/**
 * Graph normalized for change comparison: the canvas round-trip fills
 * defaults (container size, sentry standard event, rounded geometry,
 * empty strings dropped) that the Lifecycle graph may not carry.
 * Comparing raw graphs made merely switching to Diagram report
 * unsaved changes; both sides go through this first.
 */
export function cmmnGraphForCompare(graph: CmmnGraph): CmmnGraph {
  const cleanProps = (props: Record<string, unknown>) => Object.fromEntries(
    Object.entries(props).filter(([, v]) => v !== undefined && v !== null
      && v !== '' && v !== false
      && !(Array.isArray(v) && v.length === 0)));
  const typeById = new Map(graph.nodes.map((n) => [n.id, n.type]));
  return {
    ...graph,
    nodes: graph.nodes.map((node) => ({
      ...node,
      x: Math.round(node.x), y: Math.round(node.y),
      w: isContainer(node.type) ? Math.round(nodeSize(node).w) : undefined,
      h: isContainer(node.type) ? Math.round(nodeSize(node).h) : undefined,
      props: cleanProps(node.props as Record<string, unknown>),
    })),
    edges: graph.edges.map((edge) => {
      const sourceType = typeById.get(edge.source);
      return {
        ...edge,
        label: edge.label || undefined,
        condition: edge.condition || undefined,
        standardEvent: edge.standardEvent && sourceType
          && edge.standardEvent === defaultStandardEvent(sourceType)
          ? undefined : edge.standardEvent,
        waypoints: edge.waypoints?.length
          ? edge.waypoints.map((p) => ({
            x: Math.round(p.x), y: Math.round(p.y),
          })) : undefined,
      };
    }),
    caseProps: graph.caseProps
      ? cleanProps(graph.caseProps as Record<string, unknown>)
      : undefined,
  };
}

/** Diff chi tiết hai graph (server/local): node/sentry/case đổi field nào. */
export function cmmnDetailedDiff(
  rawBefore: CmmnGraph, rawAfter: CmmnGraph,
): CmmnDiffItem[] {
  const before = cmmnGraphForCompare(rawBefore);
  const after = cmmnGraphForCompare(rawAfter);
  const items: CmmnDiffItem[] = [];
  const changedFields = (a: object, b: object): string[] => {
    const keys = new Set([...Object.keys(a), ...Object.keys(b)]);
    return [...keys].filter((k) => JSON.stringify(
      (a as Record<string, unknown>)[k],
    ) !== JSON.stringify((b as Record<string, unknown>)[k]));
  };
  const friendly = (fields: string[]) => [...new Set(fields.map((f) => (
    f === 'x' || f === 'y' || f === 'w' || f === 'h' ? tr('common.position')
      : f === 'label' ? tr('common.name') : f.replace(/^props\./, '')
  )))].join(', ');
  const beforeNodes = new Map(before.nodes.map((n) => [n.id, n]));
  const afterNodes = new Map(after.nodes.map((n) => [n.id, n]));
  for (const node of after.nodes) {
    const old = beforeNodes.get(node.id);
    if (!old) {
      items.push({
        kind: 'add', label: node.label || node.id,
        nodeId: node.id,
      });
    } else {
      // Field-wise compare: JSON key order differs between the
      // Lifecycle graph and the canvas round-trip.
      const fields = [
        ...changedFields(
          { label: old.label, type: old.type, x: old.x, y: old.y, w: old.w, h: old.h },
          { label: node.label, type: node.type, x: node.x, y: node.y, w: node.w, h: node.h },
        ),
        ...changedFields(old.props, node.props).map((f) => `props.${f}`),
      ];
      if (fields.length) items.push({
        kind: 'change',
        label: `${node.label || node.id}: ${friendly(fields) || tr('common.properties')}`,
        nodeId: node.id,
      });
    }
  }
  for (const node of before.nodes) {
    if (!afterNodes.has(node.id)) {
      items.push({
        kind: 'remove', label: node.label || node.id,
        nodeId: node.id,
        ghost: {
          id: node.id, label: node.label, type: node.type,
          x: node.x, y: node.y, w: node.w, h: node.h,
        },
      });
    }
  }
  const beforeEdges = new Map(before.edges.map((e) => [e.id, e]));
  const afterEdges = new Map(after.edges.map((e) => [e.id, e]));
  const nameOf = (id: string) => afterNodes.get(id)?.label
    || beforeNodes.get(id)?.label || id;
  const edgeLabel = (e: CmmnEdge) => `${tr('cmmn.sentry')} `
    + `${nameOf(e.source)} → ${nameOf(e.target)}`;
  for (const edge of after.edges) {
    const old = beforeEdges.get(edge.id);
    if (!old) {
      items.push({ kind: 'add', label: edgeLabel(edge), nodeId: edge.id });
    } else {
      const fields = changedFields(old, edge);
      if (fields.length) items.push({
        kind: 'change',
        label: `${edgeLabel(edge)}: ${friendly(fields)}`,
        nodeId: edge.id,
      });
    }
  }
  for (const edge of before.edges) {
    if (!afterEdges.has(edge.id)) {
      items.push({ kind: 'remove', label: edgeLabel(edge) });
    }
  }
  const caseFields = changedFields(before.caseProps || {}, after.caseProps || {});
  if (caseFields.length) {
    items.push({ kind: 'change', label: `Case: ${friendly(caseFields)}` });
  }
  if (JSON.stringify(before.variables || []) !== JSON.stringify(after.variables || [])) {
    items.push({ kind: 'change', label: tr('cmmn.caseDataContract') });
  }
  return items;
}

/** Diff graph hiện tại với bản đã lưu (revision diff gọn, tương thích cũ). */
export function cmmnGraphDiff(
  before: CmmnGraph, after: CmmnGraph,
): { kind: 'add' | 'remove' | 'change'; label: string; nodeId?: string }[] {
  return cmmnDetailedDiff(before, after).map(({ kind, label, nodeId }) => ({
    kind, label: `${kind === 'add' ? '+' : kind === 'remove' ? '-' : '~'} ${label}`,
    nodeId,
  }));
}
