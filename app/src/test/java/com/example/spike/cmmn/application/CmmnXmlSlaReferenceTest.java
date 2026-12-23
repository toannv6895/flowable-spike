package com.example.spike.cmmn.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import com.example.spike.engineshared.api.ProblemIds;
import com.example.spike.engineshared.api.SlaReferencePort;
import com.example.spike.engineshared.api.ValidationProblem;
import com.example.spike.engineshared.api.XmlInspector;
import com.example.spike.engineshared.application.ModelTypeTaskCompiler;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

/**
 * F-5-11 regression (SLA team design S2, 2026-12-23): the CMMN
 * validator was blind to XML {@code sla:reference} — a ghost key
 * only in the XML validated clean, deployed, then failed case
 * start with 422. The runtime ({@code SlaCmmnEventListener}) reads
 * the reference on exactly three elements — case, stage and
 * humanTask extensionElements — so existence is checked there
 * (and only there: a reference on a milestone/sentry/planFragment
 * or outside extensionElements is never read and must not block),
 * plus graph↔XML agreement for stage/humanTask nodes. Case-level
 * is existence only for now (no graph field; presence-mismatch is
 * decision D-2, still open). Version pins stay unchecked
 * (F-5-10 carry-over, deliberately not pinned here).
 */
class CmmnXmlSlaReferenceTest {

    private static final String KEY = "slaCase";
    private static final String EXISTING = "existingSla";
    private static final String OTHER = "otherSla";
    private static final String GHOST = "ghostSla";

    private final ObjectMapper mapper = new ObjectMapper();
    private final List<String> portCalls = new ArrayList<>();

    /** Existing keys: EXISTING + OTHER in tenant-a, EXISTING in
     *  tenant-b only under a tenant-b-only key. */
    private CmmnValidator validator() {
        Set<String> existing = Set.of(
                "tenant-a:" + EXISTING, "tenant-a:" + OTHER,
                "tenant-b:tenantBSla");
        SlaReferencePort port = (tenantId, key, policy) -> {
            portCalls.add(tenantId + ":" + key);
            return existing.contains(tenantId + ":" + key);
        };
        return new CmmnValidator(new XmlInspector(),
                new CmmnReferenceChecker(null, null, port, null),
                new ModelTypeTaskCompiler());
    }

    private static String ext(String inner) {
        return inner == null ? ""
                : "<extensionElements>" + inner + "</extensionElements>";
    }

    private static String slaRef(String key) {
        return "<sla:reference key=\"" + key + "\"/>";
    }

    /**
     * Minimal clean case: stage1 { task1, mile1 } under the plan
     * model. Each {@code *Ext} is raw extensionElements content
     * for that element (null = none); {@code extraNs} adds
     * namespace declarations on the root.
     */
    private static String xml(String extraNs, String caseExt,
            String planExt, String stageExt, String taskExt,
            String mileExt) {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<definitions"
                + " xmlns=\"http://www.omg.org/spec/CMMN/20151109/MODEL\""
                + " xmlns:sla=\"http://example.com/sla\""
                + (extraNs == null ? "" : " " + extraNs)
                + " targetNamespace=\"http://example.com/spike\">"
                + "<case id=\"" + KEY + "\" name=\"Sla Case\">"
                + ext(caseExt)
                + "<casePlanModel id=\"plan\" name=\"Plan\">"
                + ext(planExt)
                + "<planItem id=\"piStage\" definitionRef=\"stage1\"/>"
                + "<stage id=\"stage1\" name=\"Stage\">"
                + ext(stageExt)
                + "<planItem id=\"piTask\" definitionRef=\"task1\"/>"
                + "<planItem id=\"piMile\" definitionRef=\"mile1\"/>"
                + "<humanTask id=\"task1\" name=\"Task\">"
                + ext(taskExt)
                + "</humanTask>"
                + "<milestone id=\"mile1\" name=\"Mile\">"
                + ext(mileExt)
                + "</milestone>"
                + "</stage>"
                + "</casePlanModel></case></definitions>";
    }

    private static String xml(String caseExt, String stageExt,
            String taskExt) {
        return xml(null, caseExt, null, stageExt, taskExt, null);
    }

    /** Graph mirroring the fixture; sla keys null = absent. */
    private String content(String stageSla, String taskSla)
            throws Exception {
        return "{\"nodes\":["
                + "{\"id\":\"stage1\",\"type\":\"stage\","
                + "\"label\":\"Stage\",\"props\":{"
                + (stageSla == null ? ""
                        : "\"slaKey\":\"" + stageSla + "\"")
                + "}},"
                + "{\"id\":\"task1\",\"type\":\"humanTask\","
                + "\"label\":\"Task\",\"props\":{\"parentId\":\"stage1\""
                + (taskSla == null ? ""
                        : ",\"slaKey\":\"" + taskSla + "\"")
                + "}},"
                + "{\"id\":\"mile1\",\"type\":\"milestone\","
                + "\"label\":\"Mile\","
                + "\"props\":{\"parentId\":\"stage1\"}}"
                + "],\"edges\":[],\"sentries\":[]}";
    }

    private List<ValidationProblem> validate(String tenant,
            String content, String xml) throws Exception {
        return validator().validateProblems(tenant, KEY,
                content == null ? null : mapper.readTree(content), xml);
    }

    private static boolean hasError(List<ValidationProblem> problems,
            String id) {
        return problems.stream().anyMatch(p ->
                id.equals(p.id()) && p.isError());
    }

    private static boolean hasSlaError(
            List<ValidationProblem> problems) {
        return hasError(problems,
                ProblemIds.CMMN_SLA_REFERENCE_NOT_FOUND)
                || problems.stream().anyMatch(p ->
                        ProblemIds.CMMN_CONTENT_XML_MISMATCH
                                .equals(p.id())
                                && p.isError()
                                && p.message().contains("SLA"));
    }

    // ---- existence: the three runtime-read positions ----

    @Test
    void xmlOnlyGhostOnHumanTaskBlocks() throws Exception {
        // F-5-11 origin: no graph, ghost only in XML. Before the
        // fix this validated clean and start failed 422.
        var problems = validate("tenant-a", null,
                xml(null, null, slaRef(GHOST)));
        assertThat(hasError(problems,
                ProblemIds.CMMN_SLA_REFERENCE_NOT_FOUND))
                .as("%s", problems).isTrue();
    }

    @Test
    void graphSilentGhostOnHumanTaskBlocks() throws Exception {
        var problems = validate("tenant-a", content(null, null),
                xml(null, null, slaRef(GHOST)));
        assertThat(hasError(problems,
                ProblemIds.CMMN_SLA_REFERENCE_NOT_FOUND))
                .as("%s", problems).isTrue();
        // Presence mismatch too: XML runs an SLA the editor hides.
        assertThat(hasError(problems,
                ProblemIds.CMMN_CONTENT_XML_MISMATCH))
                .as("%s", problems).isTrue();
    }

    @Test
    void ghostOnCaseAndStageBlocks() throws Exception {
        var caseGhost = validate("tenant-a", null,
                xml(slaRef(GHOST), null, null));
        assertThat(hasError(caseGhost,
                ProblemIds.CMMN_SLA_REFERENCE_NOT_FOUND))
                .as("case: %s", caseGhost).isTrue();

        var stageGhost = validate("tenant-a", content(null, null),
                xml(null, slaRef(GHOST), null));
        assertThat(hasError(stageGhost,
                ProblemIds.CMMN_SLA_REFERENCE_NOT_FOUND))
                .as("stage: %s", stageGhost).isTrue();
    }

    @Test
    void existingKeyOnCaseStageTaskIsClean() throws Exception {
        // Case-level XML-only presence is allowed (existence only,
        // D-2 open); stage/task agree with the graph.
        var problems = validate("tenant-a",
                content(EXISTING, EXISTING),
                xml(slaRef(EXISTING), slaRef(EXISTING),
                        slaRef(EXISTING)));
        assertThat(problems.stream().filter(
                ValidationProblem::isError).toList())
                .as("%s", problems).isEmpty();
    }

    @Test
    void blankKeyBlocks() throws Exception {
        for (String ref : List.of("<sla:reference/>",
                "<sla:reference key=\"\"/>",
                "<sla:reference key=\"   \"/>")) {
            var problems = validate("tenant-a", null,
                    xml(null, null, ref));
            assertThat(hasError(problems,
                    ProblemIds.CMMN_SLA_REFERENCE_NOT_FOUND))
                    .as("%s -> %s", ref, problems).isTrue();
        }
    }

    @Test
    void keyWithSurroundingSpacesTrimsLikeGraph() throws Exception {
        var problems = validate("tenant-a", content(null, EXISTING),
                xml(null, null, slaRef("  " + EXISTING + "  ")));
        assertThat(hasSlaError(problems))
                .as("%s", problems).isFalse();
    }

    @Test
    void crossTenantKeyDoesNotExist() throws Exception {
        var problems = validate("tenant-a", null,
                xml(null, null, slaRef("tenantBSla")));
        assertThat(hasError(problems,
                ProblemIds.CMMN_SLA_REFERENCE_NOT_FOUND))
                .as("%s", problems).isTrue();
        var own = validate("tenant-b", null,
                xml(null, null, slaRef("tenantBSla")));
        assertThat(hasSlaError(own)).as("%s", own).isFalse();
    }

    @Test
    void aliasPrefixAndReboundSlaPrefixAreRecognised()
            throws Exception {
        var alias = validate("tenant-a", null,
                xml("xmlns:x=\"http://example.com/sla\"",
                        null, null, null,
                        "<x:reference key=\"" + GHOST + "\"/>", null));
        assertThat(hasError(alias,
                ProblemIds.CMMN_SLA_REFERENCE_NOT_FOUND))
                .as("alias: %s", alias).isTrue();

        // Prefix sla bound to another namespace: the runtime rule
        // recognises by prefix first, so validate must too.
        String rebound = xml(null, null, slaRef(GHOST))
                .replace("xmlns:sla=\"http://example.com/sla\"",
                        "xmlns:sla=\"http://example.com/other\"");
        var problems = validate("tenant-a", null, rebound);
        assertThat(hasError(problems,
                ProblemIds.CMMN_SLA_REFERENCE_NOT_FOUND))
                .as("rebound: %s", problems).isTrue();
    }

    @Test
    void unrecognisedNamespaceIsNotReadAndNotBlocked()
            throws Exception {
        // Uppercase /SLA and trailing slash: runtime does not
        // recognise these, so validate must not block them.
        for (String ns : List.of("http://example.com/SLA",
                "http://example.com/sla/")) {
            var problems = validate("tenant-a", content(null, null),
                    xml("xmlns:x=\"" + ns + "\"",
                            null, null, null,
                            "<x:reference key=\"" + GHOST + "\"/>",
                            null));
            assertThat(hasSlaError(problems))
                    .as("%s -> %s", ns, problems).isFalse();
        }
    }

    // ---- no over-block: positions the runtime never reads ----

    @Test
    void ghostOnMilestoneAndCasePlanModelIsNotBlocked()
            throws Exception {
        var problems = validate("tenant-a", content(null, null),
                xml(null, null, slaRef(GHOST), null, null,
                        slaRef(GHOST)));
        assertThat(hasSlaError(problems))
                .as("%s", problems).isFalse();
    }

    @Test
    void ghostOutsideExtensionElementsIsNotBlocked()
            throws Exception {
        String direct = xml(null, null, null).replace(
                "<humanTask id=\"task1\" name=\"Task\">",
                "<humanTask id=\"task1\" name=\"Task\">"
                        + slaRef(GHOST));
        var problems = validate("tenant-a", content(null, null),
                direct);
        assertThat(hasSlaError(problems))
                .as("%s", problems).isFalse();
    }

    // ---- agreement graph <-> XML (stage / humanTask) ----

    @Test
    void duplicateGhostBehindExistingKeyBlocks() throws Exception {
        // Runtime reads first-wins; a second ghost must not hide
        // behind the existing key (BPMN GF-1 lesson).
        var problems = validate("tenant-a", content(null, EXISTING),
                xml(null, null, slaRef(EXISTING) + slaRef(GHOST)));
        assertThat(hasError(problems,
                ProblemIds.CMMN_SLA_REFERENCE_NOT_FOUND))
                .as("%s", problems).isTrue();
        assertThat(hasError(problems,
                ProblemIds.CMMN_CONTENT_XML_MISMATCH))
                .as("%s", problems).isTrue();
    }

    @Test
    void duplicateIdenticalKeyIsClean() throws Exception {
        var problems = validate("tenant-a", content(null, EXISTING),
                xml(null, null, slaRef(EXISTING) + slaRef(EXISTING)));
        assertThat(hasSlaError(problems))
                .as("%s", problems).isFalse();
    }

    @Test
    void graphAndXmlDisagreeingExistingKeysMismatch()
            throws Exception {
        var problems = validate("tenant-a", content(null, EXISTING),
                xml(null, null, slaRef(OTHER)));
        assertThat(hasError(problems,
                ProblemIds.CMMN_CONTENT_XML_MISMATCH))
                .as("%s", problems).isTrue();
        assertThat(hasError(problems,
                ProblemIds.CMMN_SLA_REFERENCE_NOT_FOUND))
                .as("%s", problems).isFalse();
    }

    @Test
    void graphKeyMissingFromXmlMismatches() throws Exception {
        var problems = validate("tenant-a", content(EXISTING, null),
                xml(null, null, null));
        assertThat(hasError(problems,
                ProblemIds.CMMN_CONTENT_XML_MISMATCH))
                .as("%s", problems).isTrue();
    }

    @Test
    void xmlExistingKeyHiddenFromGraphMismatches()
            throws Exception {
        var problems = validate("tenant-a", content(null, null),
                xml(null, slaRef(EXISTING), null));
        assertThat(hasError(problems,
                ProblemIds.CMMN_CONTENT_XML_MISMATCH))
                .as("%s", problems).isTrue();
        assertThat(hasError(problems,
                ProblemIds.CMMN_SLA_REFERENCE_NOT_FOUND))
                .as("%s", problems).isFalse();
    }

    // ---- seed-policy side effect stays bounded ----

    @Test
    void existenceLookupDedupedPerKey() throws Exception {
        // MATERIALISE writes on validate; N occurrences of one key
        // must not mean N port calls.
        validate("tenant-a", null,
                xml(slaRef(EXISTING), slaRef(EXISTING),
                        slaRef(EXISTING) + slaRef(EXISTING)));
        assertThat(portCalls.stream()
                .filter(call -> call.endsWith(":" + EXISTING))
                .count()).isEqualTo(1);
    }
}
