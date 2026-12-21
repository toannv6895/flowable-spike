import { t as tr } from '../../i18n';
import type { ModelingProblem } from '../../api/modeling';
import type { CmmnGraph } from './model';

/**
 * Plain-language text for a server validation problem: element name,
 * what is wrong and what to do — never the raw problem code, engine
 * wording or internal ids. The element label is resolved from the
 * graph when the message quotes its id.
 */
export function problemText(
  problem: ModelingProblem, graph?: CmmnGraph,
): string {
  const quoted = [...(problem.message || '').matchAll(/'([^']+)'/g)]
    .map((match) => match[1]);
  const node = graph?.nodes.find((n) => quoted.includes(n.id));
  // A quoted parser URI / long technical fragment is not an element
  // name; never surface it as one.
  const quotedName = quoted[0] && !quoted[0].includes('://')
    && quoted[0].length <= 80 ? quoted[0] : '';
  const name = node?.label || quotedName;
  const id = problem.id || '';
  if (id.includes('XML_SCHEMA')) {
    const line = problem.message?.match(/line[: ]+(\d+)/i)?.[1];
    const column = problem.message?.match(/column[: ]+(\d+)/i)?.[1];
    return line != null && column != null
      ? tr('cmmn.xmlSchemaInvalidAt', [line, column])
      : tr('cmmn.xmlSchemaInvalid');
  }
  if (/doctype/i.test(problem.message || '')) {
    return tr('cmmn.xmlDoctypeNotAllowed');
  }
  if (id.includes('NODES_EMPTY')) {
    // Same wording as the local empty-graph problem so the panel
    // dedupes local + server into one real line (badge stays 1).
    return tr('cmmn.theCaseHasNoPlanItemsYet');
  }
  if (id.includes('DEFINITION_REF_UNKNOWN')) {
    return tr('cmmn.problemDefinitionRef');
  }
  if (id.includes('SENTRY_REF_UNKNOWN')) {
    return tr('cmmn.problemSentryRef');
  }
  if (id.includes('XML_ID_DUPLICATE')) {
    return tr('cmmn.problemXmlIdDuplicate');
  }
  if (id.includes('CONTENT_XML_MISMATCH')) {
    return tr('cmmn.problemContentXmlMismatch', [name]);
  }
  if (id.includes('SENTRY_EVENT_INVALID')) {
    return tr('cmmn.problemSentryEvent', [name]);
  }
  if (id.includes('APPLICABILITY_RULE_UNSUPPORTED')) {
    return tr('cmmn.problemApplicabilityUnsupported', [name]);
  }
  if (id.includes('SECURITY_POLICY_NOT_FOUND')) {
    return tr('cmmn.problemSecurityPolicyNotFound',
      [quoted[quoted.length - 1] || name]);
  }
  if (id.includes('APPLICABILITY_NOT_DISCRETIONARY')) {
    return tr('cmmn.problemApplicabilityNotDiscretionary', [name]);
  }
  if (id.includes('APPLICABILITY')) {
    return tr('cmmn.problemApplicability', [name]);
  }
  if (id.includes('PLAN_FRAGMENT_EMPTY')) {
    return tr('cmmn.problemPlanFragmentEmpty', [name]);
  }
  if (id.includes('STAGE_EMPTY')) {
    return tr('cmmn.problemStageEmpty', [name]);
  }
  if (id.includes('EDGE_SOURCE_UNKNOWN') || id.includes('SENTRY_SOURCE')) {
    return tr('cmmn.problemEdgeMissingSource');
  }
  if (id.includes('EDGE_TARGET_UNKNOWN') || id.includes('SENTRY_TARGET')) {
    return tr('cmmn.problemEdgeMissingTarget');
  }
  if (id.includes('ASSIGNEE_MISSING')) {
    return tr('cmmn.problemAssigneeMissing', [name]);
  }
  if (id.includes('CASE_FILE')) {
    return tr('cmmn.problemCaseFile', [name]);
  }
  if (id.includes('COMPLETION_NEUTRAL')) {
    return tr('cmmn.problemCompletionNeutral', [name]);
  }
  if (id.includes('CASE_ROLE')) {
    return tr('cmmn.problemCaseRoles');
  }
  if (id.includes('SENTRY_CONDITION_INVALID')) {
    return tr('cmmn.problemSentryCondition', [quoted[0] || name]);
  }
  if (id.includes('SENTRY_BEAN_UNKNOWN')) {
    return tr('cmmn.problemSentryBean', [quoted[0] || name]);
  }
  if (id.includes('SENTRY_VARIABLE_UNDECLARED')) {
    return tr('cmmn.problemSentryVariable', [quoted[0] || name]);
  }
  if (id.includes('SLA_REFERENCE_NOT_FOUND')) {
    return tr('cmmn.problemSlaNotFound',
      [quoted[quoted.length - 1] || name]);
  }
  if (id.includes('FORM_REFERENCE_NOT_FOUND')) {
    return tr('cmmn.problemFormNotFound',
      [quoted[quoted.length - 1] || name]);
  }
  if (id.includes('DECISION_SERVICE_DECISION_NOT_FOUND')) {
    return tr('cmmn.problemDecisionServiceDecisionNotFound',
      [quoted[1] || name, quoted[2] || '']);
  }
  if (id.includes('DECISION_SERVICE_EMPTY')) {
    return tr('cmmn.problemDecisionServiceEmpty',
      [quoted[1] || quoted[quoted.length - 1] || name]);
  }
  if (id.includes('DECISION_SERVICE_NOT_FOUND')) {
    return tr('cmmn.problemDecisionServiceNotFound',
      [quoted[quoted.length - 1] || name]);
  }
  if (id.includes('CASE_SELF_REFERENCE')) {
    return tr('cmmn.problemCaseSelfReference',
      [quoted[1] || name]);
  }
  if (id.includes('REFERENCE_NOT_DEPLOYED')) {
    return tr('cmmn.problemReferenceNotDeployed',
      [quoted[quoted.length - 1] || name]);
  }
  if (id.includes('REFERENCE_NOT_FOUND') || id.includes('NOT_FOUND')) {
    return tr('cmmn.problemReferenceNotFound',
      [quoted[quoted.length - 1] || name]);
  }
  if (name) return tr('cmmn.problemNamed', [name]);
  return tr('cmmn.problemGeneric');
}

/**
 * Server problems that are not already shown as local problems: one
 * line per distinct issue. Same rendered text dedupes, and a server
 * sentry-condition error whose condition text already appears in a
 * local row is the same issue in different words.
 */
export function serverProblemsNotInLocal(
  localMessages: string[],
  problems: ModelingProblem[],
  graph?: CmmnGraph,
): ModelingProblem[] {
  const seen = new Set(localMessages);
  return problems.filter((problem) => {
    const text = problemText(problem, graph);
    if (seen.has(text)) return false;
    if ((problem.id || '').includes('SENTRY_CONDITION_INVALID')) {
      const condition = /'([^']+)'/.exec(problem.message || '')?.[1];
      if (condition && localMessages.some(
        (message) => message.includes(condition))) return false;
    }
    seen.add(text);
    return true;
  });
}

/** Node a server problem points at, when its id appears in the message. */
export function problemNodeId(
  problem: ModelingProblem, graph: CmmnGraph,
): string | undefined {
  const message = problem.message || '';
  return graph.nodes.find((node) => message.includes(`'${node.id}'`)
    || message.includes(`"${node.id}"`))?.id;
}
