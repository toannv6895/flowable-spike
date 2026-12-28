package com.example.spike;

import java.util.List;

import com.example.spike.design.api.VersionedModelDeployContribution;
import com.example.spike.design.api.VersionedModelReadContribution;
import com.example.spike.design.application.AppPackageService;
import com.example.spike.dashboard.api.DashboardReferenceRows;
import com.example.spike.design.application.ModelReferenceScanner;
import com.example.spike.design.infrastructure.persistence
        .DesignModelRepository;
import com.example.spike.engineshared.api.EngineDefinitionReader;
import com.example.spike.form.api.FormDefinitions;
import com.example.spike.page.api.PageDefinitions;
import com.example.spike.search.api.VariableExtractorDefinitions;
import com.example.spike.sla.api.SlaDefinitions;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Step 6b B2 hard gate: the versioned-model SPI type set is exactly
 * user/businessApi/test on both surfaces; a missing or duplicated
 * contribution fails construction (startup) instead of silently
 * dropping a model type from reference scans or package deploy.
 */
class VersionedModelContributionTest {

    private static VersionedModelReadContribution read(String type) {
        return new VersionedModelReadContribution() {
            @Override
            public String type() {
                return type;
            }

            @Override
            public List<VersionedRow> rows(String tenant) {
                return List.of();
            }
        };
    }

    private static VersionedModelDeployContribution deploy(String type) {
        return new VersionedModelDeployContribution() {
            @Override
            public String type() {
                return type;
            }

            @Override
            public ObjectNode modelSnapshot(String tenant, String key) {
                return null;
            }

            @Override
            public int modelVersion(String tenant, String key) {
                return 0;
            }

            @Override
            public int deployModel(String tenant, String key,
                                   JsonNode content) {
                return 0;
            }
        };
    }

    private static ModelReferenceScanner scanner(
            List<VersionedModelReadContribution> contributions) {
        return new ModelReferenceScanner(null, null, null, null, null,
                null, null, contributions);
    }

    private static AppPackageService appPackage(
            List<VersionedModelDeployContribution> contributions) {
        return new AppPackageService(null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, contributions, null);
    }

    @Test
    void readContributionSetMustBeExact() {
        scanner(List.of(read("user"), read("businessApi"), read("test")));
        IllegalStateException missing = assertThrows(
                IllegalStateException.class,
                () -> scanner(List.of(read("user"), read("test"))));
        assertTrue(missing.getMessage().contains("exactly"));
        IllegalStateException duplicate = assertThrows(
                IllegalStateException.class,
                () -> scanner(List.of(read("user"), read("user"),
                        read("businessApi"), read("test"))));
        assertTrue(duplicate.getMessage().contains("Duplicate"));
    }

    @Test
    void deployContributionSetMustBeExact() {
        appPackage(List.of(deploy("user"), deploy("businessApi"),
                deploy("test")));
        IllegalStateException missing = assertThrows(
                IllegalStateException.class,
                () -> appPackage(List.of(deploy("businessApi"),
                        deploy("test"))));
        assertTrue(missing.getMessage().contains("exactly"));
        IllegalStateException duplicate = assertThrows(
                IllegalStateException.class,
                () -> appPackage(List.of(deploy("test"), deploy("test"),
                        deploy("user"), deploy("businessApi"))));
        assertTrue(duplicate.getMessage().contains("Duplicate"));
    }

    /** B9: package snapshot/deploy routes variableExtractor to the
     * search.api port and flushes the suppressed reindex. */
    @Test
    void variableExtractorPackageCaseUsesSearchPortAndFlushes() {
        var calls = new java.util.ArrayList<String>();
        VariableExtractorDefinitions port =
                new VariableExtractorDefinitions() {
                    @Override
                    public ObjectNode modelSnapshot(String tenant,
                                                    String key) {
                        calls.add("snapshot:" + tenant + "/" + key);
                        ObjectNode node = new ObjectMapper()
                                .createObjectNode();
                        node.put("key", key);
                        return node;
                    }

                    @Override
                    public int modelVersion(String tenant, String key) {
                        return 7;
                    }

                    @Override
                    public int deployModel(String tenant, String key,
                                           JsonNode content) {
                        calls.add("deploy:" + tenant + "/" + key);
                        return 8;
                    }

                    @Override
                    public void flushPendingReindex(String tenant) {
                        calls.add("flush:" + tenant);
                    }

                    @Override
                    public List<DefinitionRow> rows(String tenant) {
                        return List.of();
                    }
                };
        AppPackageService service = new AppPackageService(null, null,
                null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null,
                null, null, port, null, null, null, null, null, null,
                List.of(deploy("user"), deploy("businessApi"),
                        deploy("test")), null);
        assertEquals("loanFields", service.snapshotModel("t1",
                "variableExtractor", "loanFields").path("key")
                .asText());
        assertEquals(8, service.deployModelSnapshot("t1",
                "variableExtractor", "loanFields",
                new ObjectMapper().createObjectNode(), "actor"));
        assertEquals(List.of("snapshot:t1/loanFields",
                "deploy:t1/loanFields", "flush:t1"), calls);
    }

    /** B10: an extractor scopeDefinitionKey shows up in where-used
     * for the referenced process; the extractor itself is excluded
     * when scanning its own key. */
    @Test
    void scannerFindsExtractorScopeDefinitionKeyReference() {
        DesignModelRepository designModels =
                mock(DesignModelRepository.class);
        when(designModels
                .findByTenantIdOrderByModelTypeAscModelKeyAscVersionDesc(
                        "t1")).thenReturn(List.of());
        EngineDefinitionReader modeling =
                mock(EngineDefinitionReader.class);
        when(modeling.referenceRows("t1")).thenReturn(List.of());
        FormDefinitions forms = mock(FormDefinitions.class);
        when(forms.rows("t1")).thenReturn(List.of());
        PageDefinitions pages = mock(PageDefinitions.class);
        when(pages.rows("t1")).thenReturn(List.of());
        DashboardReferenceRows dashboards =
                mock(DashboardReferenceRows.class);
        when(dashboards.rows("t1")).thenReturn(List.of());
        SlaDefinitions sla = mock(SlaDefinitions.class);
        when(sla.rows("t1")).thenReturn(List.of());
        VariableExtractorDefinitions extractors =
                mock(VariableExtractorDefinitions.class);
        when(extractors.rows("t1")).thenReturn(List.of(
                new VariableExtractorDefinitions.DefinitionRow(
                        "loanFields",
                        "{\"filter\":{\"name\":\"loan\","
                                + "\"scopeDefinitionKey\":"
                                + "\"loanProcess\"}}")));
        ModelReferenceScanner scanner = new ModelReferenceScanner(
                designModels, modeling, forms, pages, dashboards, sla,
                extractors,
                List.of(read("user"), read("businessApi"),
                        read("test")));
        // Versioned contributions return no rows in this fixture.
        assertEquals(List.of("variableExtractor/loanFields"),
                scanner.references("t1", "bpmn", "loanProcess"));
        assertTrue(scanner.references("t1", "variableExtractor",
                "loanFields").isEmpty());
    }
}
