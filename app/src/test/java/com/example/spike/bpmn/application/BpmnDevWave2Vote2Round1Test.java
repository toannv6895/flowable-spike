package com.example.spike.bpmn.application;

import com.example.spike.engineshared.api.XmlInspector;

import com.example.spike.engineshared.api.ExpressionSyntaxChecker;

import com.example.spike.design.application.SimulationService;

import com.example.spike.design.application.BpmnSimulation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Set;

import com.example.spike.engineshared.domain.ModelingSeedDefinitions;
import com.example.spike.engineshared.api.ProblemIds;
import com.example.spike.engineshared.api.ValidationProblem;
import com.example.spike.engineshared.api.SlaReferencePort;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Wave-2 BPMN dev round 1 (second vote) regression tests:
 * runtime-2 dangling SLA reference, runtime-4 simulation warning for a
 * broken condition, adversarial-1..6 content/XML value agreement,
 * ghost XML references, bare service task, XML expression attributes,
 * isExecutable=false and bare-variable syntax.
 */
class BpmnDevWave2Vote2Round1Test {

    private final ObjectMapper mapper = new ObjectMapper();
    private final BpmnValidator validator =
            new BpmnValidator(new XmlInspector());

    private static boolean hasError(List<ValidationProblem> problems,
            String id) {
        return problems.stream().anyMatch(problem ->
                id.equals(problem.id()) && problem.isError());
    }

    /**
     * Port stub with COUNT_AS_EXISTING semantics (step 5): the seed
     * key counts as existing in every tenant, {@code customSla}
     * exists only in {@code customTenant} (any tenant when null),
     * everything else is dangling. Stubbing the exact policy keeps
     * a wrong-policy call from passing silently.
     */
    private static SlaReferencePort slaPort(String customTenant) {
        SlaReferencePort sla = mock(SlaReferencePort.class);
        when(sla.definitionExists(anyString(),
                eq("loanApplicationSLA"),
                eq(SlaReferencePort.SeedPolicy.COUNT_AS_EXISTING)))
                .thenReturn(true);
        when(sla.definitionExists(
                customTenant == null ? anyString() : eq(customTenant),
                eq("customSla"),
                eq(SlaReferencePort.SeedPolicy.COUNT_AS_EXISTING)))
                .thenReturn(true);
        return sla;
    }

    private JsonNode loanContent() throws Exception {
        return mapper.readTree(ModelingSeedDefinitions.BPMN_CONTENT);
    }

    private String loanXml(String key) {
        return ModelingSeedDefinitions.BPMN_XML.replace("loanApproval", key);
    }

    private ObjectNode node(JsonNode content, String id) {
        for (JsonNode node : content.get("nodes")) {
            if (id.equals(node.get("id").asText())) {
                return (ObjectNode) node;
            }
        }
        throw new IllegalArgumentException(id);
    }

    private ObjectNode edge(JsonNode content, String id) {
        for (JsonNode edge : content.get("edges")) {
            if (id.equals(edge.get("id").asText())) {
                return (ObjectNode) edge;
            }
        }
        throw new IllegalArgumentException(id);
    }

    @Test
    void danglingSlaReferenceIsErrorNotWarning() throws Exception {
        BpmnValidator tenantValidator = new BpmnValidator(
                new XmlInspector(), slaPort(null), null, null, null);
        // The seed SLA counts as existing in a fresh tenant: it
        // materialises per tenant on first use (ensureSeed), so
        // the seed process itself must deploy there.
        var seedProblems = tenantValidator.validateProblems("army-bpmn-dev",
                "loanApproval", loanContent(), loanXml("loanApproval"));
        assertThat(hasError(seedProblems,
                ProblemIds.BPMN_SLA_REFERENCE_NOT_FOUND)).isFalse();
        // A custom SLA key naming nothing in the tenant is an
        // error, in editor content and XML alike.
        JsonNode ghost = loanContent();
        node(ghost, "reviewApplication")
                .put("slaKey", "ghostSla");
        var problems = tenantValidator.validateProblems("army-bpmn-dev",
                "loanApproval", ghost,
                loanXml("loanApproval").replace(
                        "loanApplicationSLA", "ghostSla"));
        assertThat(hasError(problems,
                ProblemIds.BPMN_SLA_REFERENCE_NOT_FOUND)).isTrue();
    }

    @Test
    void graphWithoutSlaKeyButXmlGhostSlaIsError() throws Exception {
        // GF-1 reopen: the graph has nodes but no slaKey, the XML
        // carries a ghost sla:reference. Deploy runs the XML, so
        // validate must block it — previously this validated
        // clean, deployed 200, and only failed at process start
        // (the XML SLA existence check ran only for XML-only
        // definitions and the content/XML SLA compare ignored
        // presence mismatch).
        BpmnValidator tenantValidator = new BpmnValidator(
                new XmlInspector(), slaPort(null), null, null, null);
        String tenant = "army-bpmn-dev";
        String key = "loanApproval";
        String seedXml = loanXml(key);
        String noRefXml = seedXml.replace(
                "<sla:reference key=\"loanApplicationSLA\"/>", "");

        // The reopened shape: graph nodes, content without
        // slaKey, XML ghost — both the dangling-reference error
        // and the presence mismatch must fire.
        JsonNode noSlaKey = loanContent();
        node(noSlaKey, "reviewApplication").remove("slaKey");
        var ghost = tenantValidator.validateProblems(tenant, key, noSlaKey,
                seedXml.replace("loanApplicationSLA", "ghostSla"));
        assertThat(hasError(ghost,
                ProblemIds.BPMN_SLA_REFERENCE_NOT_FOUND)).isTrue();
        assertThat(hasError(ghost,
                ProblemIds.BPMN_CONTENT_XML_MISMATCH)).isTrue();

        // Presence mismatch alone blocks even when the XML SLA
        // exists (seed): the diagram must show the SLA that runs.
        var xmlOnlySeed = tenantValidator.validateProblems(tenant, key,
                noSlaKey, seedXml);
        assertThat(hasError(xmlOnlySeed,
                ProblemIds.BPMN_SLA_REFERENCE_NOT_FOUND)).isFalse();
        assertThat(hasError(xmlOnlySeed,
                ProblemIds.BPMN_CONTENT_XML_MISMATCH)).isTrue();

        // Symmetric: slaKey in the graph, no reference in the XML.
        var contentOnlySeed = tenantValidator.validateProblems(tenant, key,
                loanContent(), noRefXml);
        assertThat(hasError(contentOnlySeed,
                ProblemIds.BPMN_SLA_REFERENCE_NOT_FOUND)).isFalse();
        assertThat(hasError(contentOnlySeed,
                ProblemIds.BPMN_CONTENT_XML_MISMATCH)).isTrue();

        // Guards: no SLA on either side, seed on both sides, and
        // an existing custom SLA on both sides all stay clean of
        // SLA/mismatch errors.
        var noSla = tenantValidator.validateProblems(tenant, key, noSlaKey,
                noRefXml);
        assertThat(hasError(noSla,
                ProblemIds.BPMN_SLA_REFERENCE_NOT_FOUND)).isFalse();
        assertThat(hasError(noSla,
                ProblemIds.BPMN_CONTENT_XML_MISMATCH)).isFalse();
        var seed = tenantValidator.validateProblems(tenant, key,
                loanContent(), seedXml);
        assertThat(hasError(seed,
                ProblemIds.BPMN_SLA_REFERENCE_NOT_FOUND)).isFalse();
        assertThat(hasError(seed,
                ProblemIds.BPMN_CONTENT_XML_MISMATCH)).isFalse();
        JsonNode custom = loanContent();
        node(custom, "reviewApplication").put("slaKey", "customSla");
        var customProblems = tenantValidator.validateProblems(tenant, key,
                custom, seedXml.replace("loanApplicationSLA",
                        "customSla"));
        assertThat(hasError(customProblems,
                ProblemIds.BPMN_SLA_REFERENCE_NOT_FOUND)).isFalse();
        assertThat(hasError(customProblems,
                ProblemIds.BPMN_CONTENT_XML_MISMATCH)).isFalse();
    }

    private void assertSlaErrors(List<ValidationProblem> problems,
            boolean notFound, boolean mismatch) {
        assertThat(hasError(problems,
                ProblemIds.BPMN_SLA_REFERENCE_NOT_FOUND))
                .isEqualTo(notFound);
        assertThat(hasError(problems,
                ProblemIds.BPMN_CONTENT_XML_MISMATCH))
                .isEqualTo(mismatch);
    }

    @Test
    void aliasProcessAndDuplicateSlaReferencesMatchRuntime()
            throws Exception {
        // GF-1 ghost alias retest (QA2 REOPEN): the runtime
        // recognises an SLA reference by namespace (any prefix
        // bound to a namespace ending /sla or :sla, or the sla
        // prefix), reads process-level references on start, and
        // the validator extracted only the first canonical-prefix
        // reference per graph node — so an alias ghost validated
        // clean, deployed, and failed at start, an alias seed
        // matched on both sides was blocked as a mismatch, a
        // process-level seed ran hidden, and a duplicate ghost
        // behind a seed was never existence-checked.
        BpmnValidator tenantValidator = new BpmnValidator(
                new XmlInspector(), slaPort("tenant-a"),
                null, null, null);
        String key = "loanApproval";
        String seedXml = loanXml(key);
        String seedRef = "<sla:reference key=\"loanApplicationSLA\"/>";
        String noRefXml = seedXml.replace(seedRef, "");
        JsonNode seedContent = loanContent();
        JsonNode noSlaKey = loanContent();
        node(noSlaKey, "reviewApplication").remove("slaKey");
        JsonNode customContent = loanContent();
        node(customContent, "reviewApplication")
                .put("slaKey", "customSla");

        // Alias prefix bound to the /sla namespace: ghost hidden
        // from the graph blocks, seed hidden blocks as mismatch
        // only, seed matched on both sides is clean.
        String aliasNs = seedXml.replace(
                "xmlns:sla=\"http://example.com/sla\"",
                "xmlns:sla=\"http://example.com/sla\""
                        + " xmlns:xyz=\"http://example.com/sla\"");
        assertSlaErrors(tenantValidator.validateProblems("tenant-b", key,
                noSlaKey, aliasNs.replace(seedRef,
                        "<xyz:reference key=\"ghostAlias\"/>")),
                true, true);
        String aliasSeed = aliasNs.replace(seedRef,
                "<xyz:reference key=\"loanApplicationSLA\"/>");
        assertSlaErrors(tenantValidator.validateProblems("tenant-b", key,
                noSlaKey, aliasSeed), false, true);
        assertSlaErrors(tenantValidator.validateProblems("tenant-b", key,
                seedContent, aliasSeed), false, false);
        // The :sla namespace form the runtime also accepts.
        String colonNs = seedXml.replace(
                "xmlns:sla=\"http://example.com/sla\"",
                "xmlns:sla=\"http://example.com/sla\""
                        + " xmlns:xyz=\"urn:example:sla\"");
        assertSlaErrors(tenantValidator.validateProblems("tenant-b", key,
                noSlaKey, colonNs.replace(seedRef,
                        "<xyz:reference key=\"ghostAlias\"/>")),
                true, true);
        assertSlaErrors(tenantValidator.validateProblems("tenant-b", key,
                seedContent, colonNs.replace(seedRef,
                        "<xyz:reference key=\"loanApplicationSLA\"/>")),
                false, false);
        // A prefix bound elsewhere is not an SLA reference to the
        // runtime, so the validator must not invent one; the sla
        // prefix itself counts whatever namespace it is bound to,
        // exactly as the runtime reads it.
        String otherNs = seedXml.replace(
                "xmlns:sla=\"http://example.com/sla\"",
                "xmlns:sla=\"http://example.com/sla\""
                        + " xmlns:xyz=\"http://example.com/other\"");
        assertSlaErrors(tenantValidator.validateProblems("tenant-b", key,
                noSlaKey, otherNs.replace(seedRef,
                        "<xyz:reference key=\"ghostAlias\"/>")),
                false, false);
        assertSlaErrors(tenantValidator.validateProblems("tenant-b", key,
                noSlaKey, seedXml.replace(
                        "xmlns:sla=\"http://example.com/sla\"",
                        "xmlns:sla=\"http://example.com/other\"")
                        .replace("loanApplicationSLA", "ghostAlias")),
                true, true);

        // Alias custom SLA: owner tenant passes matched, foreign
        // tenant is fail-closed matched and hidden alike.
        String aliasCustom = aliasNs.replace(seedRef,
                "<xyz:reference key=\"customSla\"/>");
        assertSlaErrors(tenantValidator.validateProblems("tenant-a", key,
                customContent, aliasCustom), false, false);
        assertSlaErrors(tenantValidator.validateProblems("tenant-b", key,
                customContent, aliasCustom), true, false);
        assertSlaErrors(tenantValidator.validateProblems("tenant-b", key,
                noSlaKey, aliasCustom), true, true);

        // Process-level reference: the graph has no process SLA
        // field, so seed/alias-seed there is a hidden SLA
        // (mismatch), ghost also dangles, and it stays a mismatch
        // even when the task SLA matches on both sides.
        String processSeed = noRefXml.replace(
                "isExecutable=\"true\">",
                "isExecutable=\"true\"><extensionElements>" + seedRef
                        + "</extensionElements>");
        assertSlaErrors(tenantValidator.validateProblems("tenant-b", key,
                noSlaKey, processSeed), false, true);
        assertSlaErrors(tenantValidator.validateProblems("tenant-b", key,
                noSlaKey, processSeed.replace(
                        "loanApplicationSLA", "ghostProcess")),
                true, true);
        String processAliasSeed = aliasNs.replace(seedRef, "")
                .replace("isExecutable=\"true\">",
                        "isExecutable=\"true\"><extensionElements>"
                                + "<xyz:reference"
                                + " key=\"loanApplicationSLA\"/>"
                                + "</extensionElements>");
        assertSlaErrors(tenantValidator.validateProblems("tenant-b", key,
                noSlaKey, processAliasSeed), false, true);
        assertSlaErrors(tenantValidator.validateProblems("tenant-b", key,
                seedContent, seedXml.replace(
                        "isExecutable=\"true\">",
                        "isExecutable=\"true\"><extensionElements>"
                                + seedRef + "</extensionElements>")),
                false, true);

        // Duplicates on one task: every occurrence is checked in
        // either order, a second different (existing) key is a
        // conflict, an identical duplicate declares the same SLA.
        assertSlaErrors(tenantValidator.validateProblems("tenant-b", key,
                seedContent, seedXml.replace(seedRef, seedRef
                        + "<sla:reference key=\"ghostDup\"/>")),
                true, true);
        assertSlaErrors(tenantValidator.validateProblems("tenant-b", key,
                seedContent, seedXml.replace(seedRef,
                        "<sla:reference key=\"ghostDup\"/>" + seedRef)),
                true, true);
        assertSlaErrors(tenantValidator.validateProblems("tenant-b", key,
                seedContent, aliasNs.replace(seedRef, seedRef
                        + "<xyz:reference key=\"ghostDup\"/>")),
                true, true);
        assertSlaErrors(tenantValidator.validateProblems("tenant-a", key,
                seedContent, seedXml.replace(seedRef, seedRef
                        + "<sla:reference key=\"customSla\"/>")),
                false, true);
        assertSlaErrors(tenantValidator.validateProblems("tenant-b", key,
                seedContent, seedXml.replace(seedRef,
                        seedRef + seedRef)),
                false, false);

        // Blank keys (QA1 supplement): key="", whitespace-only
        // and a missing key attribute all read as a blank SLA
        // key at runtime and failed only at start; they now fail
        // existence + presence like a ghost, on task, alias,
        // process-level and duplicate occurrences alike. A blank
        // slaKey in the graph with no XML reference stays clean.
        assertSlaErrors(tenantValidator.validateProblems("tenant-b", key,
                noSlaKey, seedXml.replace(seedRef,
                        "<sla:reference key=\"\"/>")),
                true, true);
        assertSlaErrors(tenantValidator.validateProblems("tenant-b", key,
                seedContent, seedXml.replace(seedRef,
                        "<sla:reference key=\"   \"/>")),
                true, true);
        assertSlaErrors(tenantValidator.validateProblems("tenant-b", key,
                noSlaKey, seedXml.replace(seedRef,
                        "<sla:reference/>")),
                true, true);
        assertSlaErrors(tenantValidator.validateProblems("tenant-b", key,
                noSlaKey, aliasNs.replace(seedRef,
                        "<xyz:reference key=\"\"/>")),
                true, true);
        assertSlaErrors(tenantValidator.validateProblems("tenant-b", key,
                noSlaKey, processSeed.replace(
                        "loanApplicationSLA", "")),
                true, true);
        assertSlaErrors(tenantValidator.validateProblems("tenant-b", key,
                seedContent, seedXml.replace(seedRef, seedRef
                        + "<sla:reference key=\"\"/>")),
                true, true);
        assertSlaErrors(tenantValidator.validateProblems("tenant-b", key,
                seedContent, seedXml.replace(seedRef,
                        "<sla:reference key=\" \"/>" + seedRef)),
                true, true);
        JsonNode blankContent = loanContent();
        node(blankContent, "reviewApplication").put("slaKey", "");
        assertSlaErrors(tenantValidator.validateProblems("tenant-b", key,
                blankContent, noRefXml), false, false);

        // XML-only (no diagram): presence has nothing to disagree
        // with, so alias/process seed passes; existence still
        // blocks every ghost occurrence.
        JsonNode emptyGraph = mapper.readTree(
                "{\"nodes\":[],\"edges\":[]}");
        assertSlaErrors(tenantValidator.validateProblems("tenant-b", key,
                emptyGraph, aliasSeed), false, false);
        assertSlaErrors(tenantValidator.validateProblems("tenant-b", key,
                emptyGraph, aliasNs.replace(seedRef,
                        "<xyz:reference key=\"ghostAlias\"/>")),
                true, false);
        assertSlaErrors(tenantValidator.validateProblems("tenant-b", key,
                emptyGraph, processSeed), false, false);
        assertSlaErrors(tenantValidator.validateProblems("tenant-b", key,
                emptyGraph, processSeed.replace(
                        "loanApplicationSLA", "ghostProcess")),
                true, false);
        assertSlaErrors(tenantValidator.validateProblems("tenant-b", key,
                emptyGraph, seedXml.replace(seedRef,
                        "<sla:reference key=\"  \"/>")),
                true, false);
        assertSlaErrors(tenantValidator.validateProblems("tenant-b", key,
                emptyGraph, processSeed.replace(
                        "loanApplicationSLA", "")),
                true, false);
    }

    @Test
    void simulationWarnsOnBrokenConditionInsteadOfSilentChoice()
            throws Exception {
        JsonNode content = loanContent();
        edge(content, "flowApprove").put("condition", "${amount >>== }");
        edge(content, "flowReject").put("condition", "${amount <<== }");
        SimulationService service = mock(SimulationService.class);
        when(service.condition(anyString(), anyMap())).thenReturn(null);
        var graph = SimulationService.Graph.parse(content);
        var state = new SimulationService.State();
        state.tokens.add("approvalGateway");
        state.stepCount = 1;
        var simulation = new BpmnSimulation(service, graph, state,
                new SimulationService.Caller("default", "olivia",
                        Set.of()));
        simulation.apply("step", null);
        assertThat(state.awaitingChoice).isNotNull();
        assertThat(state.warnings).anyMatch(warning ->
                warning.contains("flowApprove")
                        && warning.contains("not a valid expression"));
    }

    @Test
    void flowValueMismatchBetweenContentAndXmlIsError()
            throws Exception {
        String key = "armyBpmnFlowMismatch";
        // Condition value differs (reject in diagram, approve in XML).
        JsonNode condition = loanContent();
        edge(condition, "flowApprove")
                .put("condition", "${outcome == 'reject'}");
        assertThat(hasError(validator.validateProblems(key, condition,
                loanXml(key)), ProblemIds.BPMN_CONTENT_XML_MISMATCH))
                .isTrue();
        // Target differs.
        JsonNode target = loanContent();
        edge(target, "flowApprove").put("target", "endRejected");
        assertThat(hasError(validator.validateProblems(key, target,
                loanXml(key)), ProblemIds.BPMN_CONTENT_XML_MISMATCH))
                .isTrue();
        // Source differs.
        JsonNode source = loanContent();
        edge(source, "flowReview").put("source", "start");
        assertThat(hasError(validator.validateProblems(key, source,
                loanXml(key)), ProblemIds.BPMN_CONTENT_XML_MISMATCH))
                .isTrue();
        // Untouched seed stays clean of mismatch errors.
        assertThat(hasError(validator.validateProblems("loanApproval",
                loanContent(), loanXml("loanApproval")),
                ProblemIds.BPMN_CONTENT_XML_MISMATCH)).isFalse();
    }

    @Test
    void ghostXmlDefaultAndSourceRefAreErrors() throws Exception {
        String key = "armyBpmnGhostRef";
        String ghostDefault = loanXml(key)
                .replace("default=\"flowReject\"", "default=\"ghostFlow\"");
        assertThat(hasError(validator.validateProblems(key, loanContent(),
                ghostDefault), ProblemIds.BPMN_CONTENT_XML_MISMATCH))
                .isTrue();
        String ghostSource = loanXml(key).replace(
                "<sequenceFlow id=\"flowReview\" sourceRef=\"reviewApplication\"",
                "<sequenceFlow id=\"flowReview\" sourceRef=\"ghostNode\"");
        assertThat(hasError(validator.validateProblems(key, loanContent(),
                ghostSource), ProblemIds.BPMN_EDGE_SOURCE_UNKNOWN))
                .isTrue();
    }

    @Test
    void assigneeAndFormKeyMismatchAreErrors() throws Exception {
        String key = "armyBpmnAssignMismatch";
        JsonNode assignee = loanContent();
        node(assignee, "reviewApplication").put("assignee", "mallory");
        assertThat(hasError(validator.validateProblems(key, assignee,
                loanXml(key)), ProblemIds.BPMN_CONTENT_XML_MISMATCH))
                .isTrue();
        JsonNode form = loanContent();
        node(form, "reviewApplication").put("formKey", "otherForm");
        assertThat(hasError(validator.validateProblems(key, form,
                loanXml(key)), ProblemIds.BPMN_CONTENT_XML_MISMATCH))
                .isTrue();
    }

    @Test
    void bareServiceTaskCannotBorrowAnotherTasksImplementation()
            throws Exception {
        String key = "armyBpmnBareService";
        JsonNode content = loanContent();
        ArrayNode nodes = (ArrayNode) content.get("nodes");
        ObjectNode bare = nodes.addObject();
        bare.put("id", "bareService").put("type", "serviceTask")
                .put("label", "Bare");
        bare.putObject("props");
        String xml = loanXml(key).replace("</process>",
                "<serviceTask id=\"bareService\" name=\"Bare\"/>"
                        + "</process>");
        assertThat(hasError(validator.validateProblems(key, content, xml),
                ProblemIds.BPMN_SERVICE_IMPLEMENTATION_MISSING)).isTrue();
    }

    @Test
    void brokenXmlExpressionAttributesAreErrors() throws Exception {
        String key = "armyBpmnXmlExpr";
        String delegate = loanXml(key).replace(
                "flowable:delegateExpression=\"${serviceRegistryTask}\"",
                "flowable:delegateExpression=\"${amount >>== }\"");
        assertThat(hasError(validator.validateProblems(key, loanContent(),
                delegate), ProblemIds.BPMN_EXPRESSION_INVALID)).isTrue();
        String assignee = loanXml(key).replace(
                "flowable:assignee=\"olivia\"",
                "flowable:assignee=\"${amount >>== }\"");
        assertThat(hasError(validator.validateProblems(key, loanContent(),
                assignee), ProblemIds.BPMN_EXPRESSION_INVALID)).isTrue();
    }

    @Test
    void nonExecutableMainProcessIsError() throws Exception {
        String key = "armyBpmnNotExecutable";
        String xml = loanXml(key).replace("isExecutable=\"true\"",
                "isExecutable=\"false\"");
        assertThat(hasError(validator.validateProblems(key, loanContent(), xml),
                ProblemIds.BPMN_PROCESS_NOT_EXECUTABLE)).isTrue();
    }

    @Test
    void bareVariableMustBeDottedPath() throws Exception {
        assertThat(ExpressionSyntaxChecker.conditionProblem("amount."))
                .isPresent();
        assertThat(ExpressionSyntaxChecker.conditionProblem("a..b"))
                .isPresent();
        assertThat(ExpressionSyntaxChecker.conditionProblem("a.b.c"))
                .isEmpty();
        String key = "armyBpmnBareVar";
        JsonNode content = loanContent();
        edge(content, "flowApprove").put("condition", "amount.");
        String xml = loanXml(key).replace("${outcome == 'approve'}",
                "amount.");
        assertThat(hasError(validator.validateProblems(key, content, xml),
                ProblemIds.BPMN_CONDITION_INVALID)).isTrue();
    }
}
