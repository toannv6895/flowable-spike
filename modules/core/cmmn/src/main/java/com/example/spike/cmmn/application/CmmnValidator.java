package com.example.spike.cmmn.application;

import com.example.spike.cmmn.api.CmmnValidation;
import com.example.spike.engineshared.api.EngineDefaults;
import com.example.spike.engineshared.api.ModelTaskCompiler;
import com.example.spike.engineshared.api.ProblemIds;
import com.example.spike.engineshared.api.ValidationProblem;
import com.example.spike.engineshared.api.XmlInspector;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Validates CMMN editor content (plan-item graph plus XML) against
 * the same bar deploy and case start enforce (validate ⇔
 * deployable): node types/parents, process/case/decision/form/SLA/
 * page/decision-service references in the caller's tenant (missing
 * or undeployed references that would fail at case start are
 * errors), case props/roles, data contract, edges, sentries and
 * condition syntax, XML well-formedness/schema/case-id agreement,
 * XML references and content⇔XML agreement. Missing case
 * references and timer expressions are warnings (draft can still
 * be saved); a case task referencing itself warns about recursion
 * instead of blocking the first deploy.
 *
 * <p>Step 7f: the checks live as rules in the {@code Cmmn*Rules}
 * families over one explicit {@link CmmnValidationContext}; this
 * class is only the orchestrator. {@link #RULES} is the exact
 * execution order of the pre-split {@code validateProblems} —
 * problem order is behaviour. {@code phase} is metadata only:
 * never sort or regroup rules by phase.
 */
@Component
public class CmmnValidator implements CmmnValidation {

    private final XmlInspector xmlInspector;
    private final CmmnReferenceChecker referenceChecker;
    private final CmmnXmlSchemaChecker schemaChecker;

    @org.springframework.beans.factory.annotation.Autowired
    public CmmnValidator(XmlInspector xmlInspector,
                         CmmnReferenceChecker referenceChecker,
                         CmmnXmlSchemaChecker schemaChecker) {
        this.xmlInspector = xmlInspector;
        this.referenceChecker = referenceChecker;
        this.schemaChecker = schemaChecker;
    }

    /** Hand-built wiring (tests): schema dry-run over the same
     *  deploy pipeline the compiler instance drives. */
    public CmmnValidator(XmlInspector xmlInspector,
                         CmmnReferenceChecker referenceChecker,
                         ModelTaskCompiler modelTaskCompiler) {
        this(xmlInspector, referenceChecker,
                new CmmnXmlSchemaChecker(
                        CmmnDeployCompiler.createDefault(
                                modelTaskCompiler)));
    }

    /** One validation rule; {@code phase} is metadata only and
     *  must never drive ordering. */
    private record Rule(String name, String phase,
                        Consumer<CmmnValidationContext> run) {
    }

    /**
     * The rule registry: exact pre-split order — graph collection,
     * parents, node references, case props, data contract, edges,
     * sentries, sentry variables, then the XML head and XML rules
     * in old {@code validateXml} order, then condition syntax.
     * Graph/XML rules after their collection/head rule are no-ops
     * when that rule did not activate the phase (missing content,
     * empty graph, blank XML), matching the old early returns.
     */
    private static final List<Rule> RULES = List.of(
            new Rule("graph.collect", "graph",
                    CmmnGraphRules::collectGraph),
            new Rule("graph.parents", "graph",
                    CmmnGraphRules::validateParents),
            new Rule("graph.nodeReferences", "graph",
                    CmmnNodeReferenceRules::validateNodeReferences),
            new Rule("graph.caseProps", "graph",
                    CmmnCaseRules::validateCaseProps),
            new Rule("graph.dataContract", "graph",
                    CmmnCaseRules::validateDataContract),
            new Rule("graph.edges", "graph",
                    CmmnSentryRules::validateEdges),
            new Rule("graph.sentries", "graph",
                    CmmnSentryRules::validateSentries),
            new Rule("graph.sentryVariables", "graph",
                    CmmnSentryRules::validateSentryVariables),
            new Rule("xml.head", "xml",
                    CmmnXmlRules::validateXmlHead),
            new Rule("xml.references", "xml",
                    CmmnXmlRules::validateXmlReferences),
            new Rule("xml.slaReferences", "xml",
                    CmmnXmlRules::validateXmlSlaReferences),
            new Rule("xml.srReferences", "xml",
                    CmmnSrReferenceRules::validateXmlSrReferences),
            new Rule("xml.decisionTasks", "xml",
                    CmmnSrReferenceRules::validateXmlDecisionTasks),
            new Rule("xml.wrongModelDecisionTasks", "xml",
                    CmmnSrReferenceRules
                            ::validateXmlWrongModelDecisionTasks),
            new Rule("xml.processTasks", "xml",
                    CmmnSrReferenceRules::validateXmlProcessTasks),
            new Rule("xml.contentMatchesXml", "xml",
                    CmmnXmlRules::validateContentMatchesXml),
            new Rule("xml.sentries", "xml",
                    CmmnXmlRules::validateXmlSentries),
            new Rule("xml.caseFileMultiplicity", "xml",
                    CmmnXmlRules::validateXmlCaseFileMultiplicity),
            new Rule("condition.syntax", "condition",
                    CmmnSentryRules::validateConditionSyntax));

    public List<ValidationProblem> validateProblems(String tenantId, String key,
                                            JsonNode content, String xml) {
        String tenant = tenantId == null || tenantId.isBlank()
                ? EngineDefaults.DEFAULT_TENANT : tenantId;
        var ctx = new CmmnValidationContext(xmlInspector,
                referenceChecker, schemaChecker, tenant, key, content, xml);
        for (Rule rule : RULES) {
            rule.run().accept(ctx);
        }
        // One line per distinct problem (id + message): overlapping
        // checks must not bury the modeller in duplicate rows.
        List<ValidationProblem> deduped = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (ValidationProblem problem : ctx.problems) {
            if (seen.add(dedupeKey(problem))) {
                deduped.add(problem);
            }
        }
        return deduped;
    }

    @Override
    public ValidationProblem.ValidationResult validate(
            String tenantId, String key, JsonNode content, String xml) {
        var problems = validateProblems(tenantId, key, content, xml);
        return new ValidationProblem.ValidationResult(
                problems.stream().noneMatch(ValidationProblem::isError),
                problems);
    }

    /**
     * INT-REV-RUNTIME-5 (carry-over, same root): one ghost
     * decision service on one node was reported twice — the
     * graph/XML decision-service check
     * (CMMN_DECISION_SERVICE_NOT_FOUND) and the sr:reference
     * check (CMMN_DECISION_SERVICE_REFERENCE_NOT_FOUND) —
     * because dedupe keyed on id+message. Both families
     * dedupe on node+key; every other problem keeps
     * id+message.
     */
    private static String dedupeKey(ValidationProblem problem) {
        if (ProblemIds.CMMN_DECISION_SERVICE_NOT_FOUND
                .equals(problem.id())
                || ProblemIds
                        .CMMN_DECISION_SERVICE_REFERENCE_NOT_FOUND
                        .equals(problem.id())) {
            var node = Pattern.compile(
                    "^(?:Node|Task) '([^']+)'")
                    .matcher(problem.message());
            var service = Pattern.compile(
                    "decision service (?:reference )?'([^']+)'")
                    .matcher(problem.message());
            if (node.find() && service.find()) {
                return "decisionServiceNotFound\n" + node.group(1)
                        + "\n" + service.group(1);
            }
        }
        return problem.id() + "\n" + problem.message();
    }
}
