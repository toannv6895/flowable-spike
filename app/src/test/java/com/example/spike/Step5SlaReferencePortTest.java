package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Optional;

import com.example.spike.engineshared.api.SlaReferencePort;
import com.example.spike.engineshared.api.SlaReferenceSyntax;
import com.example.spike.bpmn.application.BpmnValidator;
import com.example.spike.cmmn.application.CmmnReferenceChecker;
import com.example.spike.engineshared.api.XmlInspector;
import com.example.spike.engineshared.domain.ModelingSeedDefinitions;
import com.example.spike.engineshared.api.ProblemIds;
import com.example.spike.sla.application.SlaDefinitionService;
import com.example.spike.sla.application.SlaReferencePortAdapter;
import com.example.spike.sla.engine.SlaReference;
import com.example.spike.sla.infrastructure.persistence.SlaDefinitionEntity;
import com.example.spike.sla.infrastructure.persistence.SlaDefinitionRepository;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Step 5 regression: the driven port preserves the BPMN/CMMN seed
 * asymmetry exactly (adversarial M2), recognition is one pure rule
 * shared by validator and runtime (M1), and structural-only
 * validation (port null) still reports graph/XML SLA mismatch and
 * process-level hidden references instead of losing them to an NPE
 * swallowed by the compare catch-all.
 */
class Step5SlaReferencePortTest {

    private static final String SEED = "loanApplicationSLA";

    private final SlaDefinitionRepository repository =
            mock(SlaDefinitionRepository.class);
    private final SlaDefinitionService service =
            mock(SlaDefinitionService.class);
    private final SlaReferencePortAdapter adapter =
            new SlaReferencePortAdapter(repository, service);

    @Test
    void countAsExistingNeverWritesAndSeedCountsUnstored() {
        // Seed: true with no repository read and no materialisation.
        assertThat(adapter.definitionExists("tenant-a", SEED,
                SlaReferencePort.SeedPolicy.COUNT_AS_EXISTING)).isTrue();
        assertThat(adapter.definitionExists(null, SEED,
                SlaReferencePort.SeedPolicy.COUNT_AS_EXISTING)).isTrue();
        verifyNoInteractions(service, repository);

        // Custom: plain repository read, tenant verbatim (blank and
        // cross-tenant included), still no write.
        when(repository.findFirstByTenantIdAndSlaKeyOrderByVersionDesc(
                eq("tenant-a"), eq("customSla")))
                .thenReturn(Optional.of(mock(SlaDefinitionEntity.class)));
        when(repository.findFirstByTenantIdAndSlaKeyOrderByVersionDesc(
                eq(""), eq("customSla"))).thenReturn(Optional.empty());
        assertThat(adapter.definitionExists("tenant-a", "customSla",
                SlaReferencePort.SeedPolicy.COUNT_AS_EXISTING)).isTrue();
        assertThat(adapter.definitionExists("", "customSla",
                SlaReferencePort.SeedPolicy.COUNT_AS_EXISTING)).isFalse();
        assertThat(adapter.definitionExists("tenant-b", "customSla",
                SlaReferencePort.SeedPolicy.COUNT_AS_EXISTING)).isFalse();
        verifyNoInteractions(service);
    }

    @Test
    void materialiseWritesSeedFirstThenReadsVerbatimTenant() {
        when(repository.findFirstByTenantIdAndSlaKeyOrderByVersionDesc(
                anyString(), eq(SEED))).thenReturn(Optional.empty());
        // Result comes from the read after materialisation, exactly
        // as the CMMN checker behaved: ensureSeed, then repository.
        assertThat(adapter.definitionExists("tenant-a", SEED,
                SlaReferencePort.SeedPolicy.MATERIALISE)).isFalse();
        InOrder order = inOrder(service, repository);
        order.verify(service).ensureSeed("tenant-a");
        order.verify(repository)
                .findFirstByTenantIdAndSlaKeyOrderByVersionDesc(
                        "tenant-a", SEED);

        // Blank/null tenant reaches ensureSeed and the read verbatim;
        // normalisation (blank -> default) stays inside ensureSeed.
        assertThat(adapter.definitionExists("", SEED,
                SlaReferencePort.SeedPolicy.MATERIALISE)).isFalse();
        verify(service).ensureSeed("");
        verify(repository)
                .findFirstByTenantIdAndSlaKeyOrderByVersionDesc("", SEED);
        assertThat(adapter.definitionExists(null, SEED,
                SlaReferencePort.SeedPolicy.MATERIALISE)).isFalse();
        verify(service).ensureSeed(null);
        verify(repository)
                .findFirstByTenantIdAndSlaKeyOrderByVersionDesc(null, SEED);

        // Non-seed keys never materialise.
        assertThat(adapter.definitionExists("tenant-a", "ghostSla",
                SlaReferencePort.SeedPolicy.MATERIALISE)).isFalse();
        assertThat(org.mockito.Mockito.mockingDetails(service)
                .getInvocations().stream()
                .filter(invocation -> invocation.getMethod().getName()
                        .equals("ensureSeed")).count()).isEqualTo(3);
    }

    @Test
    void storedOnlyPreservesHandBuiltCheckerSemantics() {
        when(repository.findFirstByTenantIdAndSlaKeyOrderByVersionDesc(
                eq("tenant-a"), eq(SEED))).thenReturn(Optional.empty());
        when(repository.findFirstByTenantIdAndSlaKeyOrderByVersionDesc(
                eq("tenant-b"), eq(SEED)))
                .thenReturn(Optional.of(mock(SlaDefinitionEntity.class)));
        // Unstored seed does not count and is not materialised;
        // a stored seed counts. No write in either case.
        assertThat(adapter.definitionExists("tenant-a", SEED,
                SlaReferencePort.SeedPolicy.STORED_ONLY)).isFalse();
        assertThat(adapter.definitionExists("tenant-b", SEED,
                SlaReferencePort.SeedPolicy.STORED_ONLY)).isTrue();
        verifyNoInteractions(service);
    }

    @Test
    void adapterExceptionsPropagateUnchanged() {
        RuntimeException seedFailure = new RuntimeException("seed race");
        org.mockito.Mockito.doThrow(seedFailure)
                .when(service).ensureSeed("tenant-a");
        assertThatThrownBy(() -> adapter.definitionExists("tenant-a",
                SEED, SlaReferencePort.SeedPolicy.MATERIALISE))
                .isSameAs(seedFailure);

        RuntimeException readFailure = new RuntimeException("db down");
        when(repository.findFirstByTenantIdAndSlaKeyOrderByVersionDesc(
                eq("tenant-a"), eq("customSla"))).thenThrow(readFailure);
        assertThatThrownBy(() -> adapter.definitionExists("tenant-a",
                "customSla",
                SlaReferencePort.SeedPolicy.COUNT_AS_EXISTING))
                .isSameAs(readFailure);
        assertThatThrownBy(() -> adapter.definitionExists("tenant-a",
                "customSla", SlaReferencePort.SeedPolicy.STORED_ONLY))
                .isSameAs(readFailure);
    }

    @Test
    void recognitionRuleTableSharedByValidatorAndRuntime() {
        Object[][] cases = {
                // namespace, prefix, expected
                {"http://example.com/sla", "sla", true},
                {"http://example.com/other", "sla", true},
                {null, "sla", true},
                {"http://example.com/sla", "xyz", true},
                {"urn:example:sla", "xyz", true},
                {"http://example.com/sla", null, true},
                {"http://example.com/other", "xyz", false},
                {null, "xyz", false},
                {null, null, false},
                {"http://example.com/sla2", "xyz", false},
                {"http://example.com/sla/", "xyz", false},
                {"http://example.com/other", "slaX", false},
        };
        for (Object[] c : cases) {
            String namespace = (String) c[0];
            String prefix = (String) c[1];
            boolean expected = (Boolean) c[2];
            assertThat(SlaReferenceSyntax.isSlaReferenceElement(
                    namespace, prefix))
                    .as("syntax ns=%s prefix=%s", namespace, prefix)
                    .isEqualTo(expected);
            assertThat(SlaReference.isSlaElement(namespace, prefix))
                    .as("runtime delegate ns=%s prefix=%s",
                            namespace, prefix)
                    .isEqualTo(expected);
        }
    }

    @Test
    void checkerPolicySelectionProdMaterialiseHandBuiltStoredOnly() {
        SlaReferencePort port = mock(SlaReferencePort.class);
        when(port.definitionExists(anyString(), anyString(),
                org.mockito.ArgumentMatchers.any())).thenReturn(true);

        CmmnReferenceChecker handBuilt =
                new CmmnReferenceChecker(null, null, port, null);
        assertThat(handBuilt.slaExists("tenant-a", SEED)).isTrue();
        verify(port).definitionExists("tenant-a", SEED,
                SlaReferencePort.SeedPolicy.STORED_ONLY);

        CmmnReferenceChecker prod = new CmmnReferenceChecker(null,
                null, port, null, null, null, null, null, null, null,
                null);
        assertThat(prod.slaExists("tenant-a", SEED)).isTrue();
        verify(port).definitionExists("tenant-a", SEED,
                SlaReferencePort.SeedPolicy.MATERIALISE);

        // No null guard, as before the port: unwired checker fails.
        CmmnReferenceChecker unwired =
                new CmmnReferenceChecker(null, null, null, null);
        assertThatThrownBy(() -> unwired.slaExists("tenant-a", SEED))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void structuralOnlyStillReportsSlaMismatchAndProcessGhost()
            throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        JsonNode content =
                mapper.readTree(ModelingSeedDefinitions.BPMN_CONTENT);
        for (JsonNode node : content.get("nodes")) {
            if ("reviewApplication".equals(node.get("id").asText())) {
                ((ObjectNode) node).remove("slaKey");
            }
        }
        String xml = ModelingSeedDefinitions.BPMN_XML;
        // Port null (structural-only): graph/XML presence mismatch
        // for the node reference must still fire, with no existence
        // error invented and no compare lost to a swallowed NPE.
        BpmnValidator structural = new BpmnValidator(new XmlInspector());
        var problems = structural.validateProblems("tenant-a", "loanApproval",
                content, xml);
        assertThat(problems).anyMatch(problem ->
                ProblemIds.BPMN_CONTENT_XML_MISMATCH.equals(problem.id())
                        && problem.isError());
        assertThat(problems).noneMatch(problem ->
                ProblemIds.BPMN_SLA_REFERENCE_NOT_FOUND
                        .equals(problem.id()));

        // Process-level hidden reference, alias prefix, port null:
        // still a mismatch (recognition needs no bean).
        String processGhost = xml.replace(
                "<process id=\"loanApproval\" name=\"Loan Approval\""
                        + " isExecutable=\"true\">",
                "<process id=\"loanApproval\" name=\"Loan Approval\""
                        + " isExecutable=\"true\">"
                        + "<extensionElements>"
                        + "<sla:reference key=\"ghostSla\"/>"
                        + "</extensionElements>");
        var ghostProblems = structural.validateProblems("tenant-a",
                "loanApproval",
                mapper.readTree(ModelingSeedDefinitions.BPMN_CONTENT),
                processGhost);
        assertThat(ghostProblems).anyMatch(problem ->
                ProblemIds.BPMN_CONTENT_XML_MISMATCH.equals(problem.id())
                        && problem.message().contains("ghostSla"));
    }
}
