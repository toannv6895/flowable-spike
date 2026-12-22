import { t as tr } from '../../i18n';
import type { ModelingProblem } from '../../api/modeling';
import type { BpmnGraph } from './model';
import { safeProblemName } from '../errorText';

/**
 * Plain-language text for a server validation problem: element name,
 * what is wrong and what to do — never the raw problem code, engine
 * wording or internal ids (sổ tay §2, NN/g #9). Mirrors the CMMN
 * problemText so both editors speak the same way. The element label
 * is resolved from the graph when the message quotes its id; a
 * reference key quoted after the element id is shown humanized, not
 * as a raw key.
 */
export function bpmnProblemText(
  problem: ModelingProblem, graph?: BpmnGraph,
): string {
  const quoted = [...(problem.message || '').matchAll(/'([^']+)'/g)]
    .map((match) => match[1]);
  const node = graph?.nodes.find((n) => quoted.includes(n.id));
  const edge = graph?.edges.find((e) => quoted.includes(e.id));
  const name = node?.label || edge?.label
    || safeProblemName(quoted[0] || '') || tr('bpmn.problemGeneric');
  const id = problem.id || '';
  if (id.includes('SCRIPT_UNSAFE')) {
    return tr('bpmn.problemScriptUnsafe', [name]);
  }
  if (id.includes('NODE_ID_DUPLICATE') || id.includes('EDGE_ID_DUPLICATE')) {
    return tr('bpmn.problemDuplicateId', [name]);
  }
  if (id.includes('AUDIT_TYPE_MISSING')) {
    return tr('bpmn.problemAuditType', [name]);
  }
  if (id.includes('SLA_REFERENCE_NOT_FOUND')) {
    return tr('bpmn.problemSlaNotFound', [name]);
  }
  if (id.includes('FORM_REFERENCE_NOT_FOUND')) {
    return tr('bpmn.problemFormNotFound', [name]);
  }
  if (id.includes('CONTENT_XML_MISMATCH')) {
    return tr('bpmn.problemContentXmlMismatch', [name]);
  }
  if (id.includes('LOOP_CONDITION_MISSING')) {
    return tr('bpmn.problemLoopConditionMissing', [name]);
  }
  if (id.includes('TASK_REFERENCE_KEY_BLANK')) {
    return tr('bpmn.problemTaskReferenceKeyBlank', [name]);
  }
  if (id.includes('TASK_REFERENCE_EXPRESSION_INVALID')) {
    return tr('bpmn.problemTaskReferenceExpressionInvalid', [name]);
  }
  if (id.includes('TASK_REFERENCE_UNSUPPORTED_ELEMENT')) {
    return tr('bpmn.problemTaskReferenceUnsupported', [name]);
  }
  if (id.includes('DECISION_REFERENCE_CONFLICT')) {
    return tr('bpmn.problemDecisionReferenceConflict', [name]);
  }
  if (id.includes('TASK_REFERENCE_CONFLICT')) {
    return tr('bpmn.problemTaskReferenceConflict', [name]);
  }
  if (id.includes('INTERFACE_INCOMPLETE')) {
    return tr('bpmn.problemInterfaceIncomplete', [name]);
  }
  if (id.includes('CONDITION_INVALID')) {
    return tr('bpmn.problemCondition', [name]);
  }
  if (id.includes('EXPRESSION_INVALID')) {
    return tr('bpmn.problemExpression', [name]);
  }
  if (id.includes('SEND_TASK_IMPLEMENTATION_INVALID')) {
    return tr('bpmn.problemSendTaskImplementation', [name]);
  }
  if (id.includes('CHOREOGRAPHY_NOT_COMPILABLE')) {
    return tr('bpmn.problemChoreography', [name]);
  }
  if (id.includes('SERVICE_IMPLEMENTATION_MISSING')) {
    return tr('bpmn.problemServiceImplementation', [name]);
  }
  if (id.includes('DMN_DECISION_MISSING')) {
    return tr('bpmn.problemDecisionMissing', [name]);
  }
  if (id.includes('CALL_ELEMENT_MISSING')) {
    return tr('bpmn.problemCallMissing', [name]);
  }
  if (id.includes('PROCESS_NOT_EXECUTABLE')) {
    return tr('bpmn.problemNotExecutable');
  }
  if (id.includes('START_MISSING')) return tr('bpmn.problemStartMissing');
  if (id.includes('END_MISSING')) return tr('bpmn.problemEndMissing');
  if (id.includes('NODES_EMPTY') || id.includes('CONTENT_MISSING')) {
    return tr('bpmn.problemEmpty');
  }
  if (id.includes('XML_STRUCTURE_INVALID')) {
    return tr('bpmn.problemXmlStructure', [name]);
  }
  if (id.includes('EDGE_SOURCE_UNKNOWN')
    || id.includes('EDGE_TARGET_UNKNOWN')
    || id.includes('BOUNDARY_ATTACHED_TO')) {
    return tr('bpmn.problemEdgeRef', [name]);
  }
  if (id.includes('NODE_UNREACHABLE')) {
    return tr('bpmn.problemUnreachable', [name]);
  }
  if (id.includes('TIMER_INVALID') || id.includes('DUE_DATE_INVALID')) {
    return tr('bpmn.problemTimer', [name]);
  }
  if (id.includes('DATA_OBJECT_NAME_MISSING')) {
    return tr('bpmn.problemDataObjectNameMissing', [name]);
  }
  if (id.includes('DECISION_SERVICE') && id.includes('NOT_FOUND')) {
    return tr('bpmn.problemDecisionServiceNotFound', [name]);
  }
  if (id.includes('NOTIFICATION') && id.includes('NOT_FOUND')) {
    return tr('bpmn.problemNotificationNotFound', [name]);
  }
  if (id.includes('REFERENCE_NOT_FOUND') || id.includes('NOT_FOUND')) {
    return tr('bpmn.problemReferenceNotFound', [name]);
  }
  if (safeProblemName(quoted[0] || '')) {
    return tr('bpmn.problemNamed', [name]);
  }
  return tr('bpmn.problemGeneric');
}

/** Node/edge a server problem points at, when quoted in its message. */
export function bpmnProblemElementId(
  problem: ModelingProblem, graph: BpmnGraph,
): string | undefined {
  const message = problem.message || '';
  const quoted = (id: string) => message.includes(`'${id}'`)
    || message.includes(`"${id}"`);
  return graph.nodes.find((node) => quoted(node.id))?.id
    ?? graph.edges.find((edge) => quoted(edge.id))?.id;
}

/**
 * Server problems not already shown: the same issue reported for the
 * diagram and again for the XML renders as one line, and a server
 * condition error already covered by a local row is not repeated.
 */
export function bpmnServerProblemsNotInLocal(
  localMessages: string[],
  problems: ModelingProblem[],
  graph?: BpmnGraph,
): ModelingProblem[] {
  const seen = new Set<string>();
  return problems.filter((problem) => {
    const text = bpmnProblemText(problem, graph);
    if (seen.has(text)) return false;
    if ((problem.id || '').includes('CONDITION_INVALID')) {
      const condition = /'([^']+)'/.exec(
        (problem.message || '').replace(/^[^']*'[^']*'/, ''))?.[1];
      if (condition && localMessages.some(
        (message) => message.includes(condition))) {
        seen.add(text);
        return false;
      }
    }
    seen.add(text);
    return true;
  });
}
