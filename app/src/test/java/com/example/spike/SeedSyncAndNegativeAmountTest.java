package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import com.example.spike.form.application.ConditionEvaluator;
import com.example.spike.form.application.FlwExpressionEvaluator;
import com.example.spike.form.application.FormDefinitionService;
import com.example.spike.form.application.FormDefinitionValidator;
import com.example.spike.form.application.FormValidationServiceImpl;
import com.example.spike.form.application.FormSubmissionValidator;
import com.example.spike.form.application.RichTextSanitizer;
import com.example.spike.form.api.ValidationProblem;
import com.example.spike.form.infrastructure.persistence.FormDefinitionEntity;
import com.example.spike.form.infrastructure.persistence.FormDefinitionRepository;
import com.example.spike.page.application.PageDefinitionService;
import com.example.spike.page.application.PageDefinitionValidator;
import com.example.spike.page.infrastructure.persistence.PageDefinitionEntity;
import com.example.spike.page.infrastructure.persistence.PageDefinitionRepository;
import com.example.spike.form.api.SeedDefinitionSync;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

/**
 * Seed sync (bug: seed changes never reached an existing DB because
 * seeding was insert-if-absent) and negative money amounts on the seeds
 * (fee / amount / guaranteedAmount min 0, re-checked server-side).
 * Plain unit test over in-memory fake repositories: constructing a
 * service again simulates an app restart against the same database.
 */
class SeedSyncAndNegativeAmountTest {

    private final ObjectMapper mapper = new ObjectMapper();

    // --- in-memory fake repositories --------------------------------------

    private PageDefinitionRepository fakePageRepository(
            List<PageDefinitionEntity> rows) {
        PageDefinitionRepository repository = mock(PageDefinitionRepository.class);
        lenient().when(repository.findFirstByTenantIdAndPageKeyOrderByVersionDesc(
                anyString(), anyString())).thenAnswer(invocation -> rows.stream()
                .filter(e -> e.getTenantId().equals(invocation.getArgument(0))
                        && e.getPageKey().equals(invocation.getArgument(1)))
                .max(Comparator.comparingInt(PageDefinitionEntity::getVersion)));
        lenient().when(repository.findByTenantIdAndPageKeyOrderByVersionDesc(
                anyString(), anyString())).thenAnswer(invocation -> rows.stream()
                .filter(e -> e.getTenantId().equals(invocation.getArgument(0))
                        && e.getPageKey().equals(invocation.getArgument(1)))
                .sorted(Comparator.comparingInt(
                        PageDefinitionEntity::getVersion).reversed())
                .toList());
        lenient().when(repository.save(any(PageDefinitionEntity.class)))
                .thenAnswer(invocation -> {
                    PageDefinitionEntity entity = invocation.getArgument(0);
                    rows.add(entity);
                    return entity;
                });
        return repository;
    }

    private FormDefinitionRepository fakeFormRepository(
            List<FormDefinitionEntity> rows) {
        FormDefinitionRepository repository = mock(FormDefinitionRepository.class);
        lenient().when(repository.findFirstByTenantIdAndFormKeyOrderByVersionDesc(
                anyString(), anyString())).thenAnswer(invocation -> rows.stream()
                .filter(e -> e.getTenantId().equals(invocation.getArgument(0))
                        && e.getFormKey().equals(invocation.getArgument(1)))
                .max(Comparator.comparingInt(FormDefinitionEntity::getVersion)));
        lenient().when(repository.findByTenantIdAndFormKeyOrderByVersionDesc(
                anyString(), anyString())).thenAnswer(invocation -> rows.stream()
                .filter(e -> e.getTenantId().equals(invocation.getArgument(0))
                        && e.getFormKey().equals(invocation.getArgument(1)))
                .sorted(Comparator.comparingInt(
                        FormDefinitionEntity::getVersion).reversed())
                .toList());
        lenient().when(repository.save(any(FormDefinitionEntity.class)))
                .thenAnswer(invocation -> {
                    FormDefinitionEntity entity = invocation.getArgument(0);
                    rows.add(entity);
                    return entity;
                });
        return repository;
    }

    private PageDefinitionService pageService(List<PageDefinitionEntity> rows) {
        return new PageDefinitionService(
                fakePageRepository(rows), new PageDefinitionValidator(new FormValidationServiceImpl()));
    }

    private FormDefinitionService formService(List<FormDefinitionEntity> rows) {
        return new FormDefinitionService(
                fakeFormRepository(rows), new FormDefinitionValidator());
    }

    private JsonNode componentByVariable(JsonNode components, String variable) {
        for (JsonNode component : components) {
            if (variable.equals(component.path("variable").asString(null))) {
                return component;
            }
            JsonNode nested = component.get("components");
            if (nested != null && nested.isArray()) {
                JsonNode found = componentByVariable(nested, variable);
                if (found != null) {
                    return found;
                }
            }
            JsonNode tabs = component.get("tabs");
            if (tabs != null && tabs.isArray()) {
                for (JsonNode tab : tabs) {
                    JsonNode found = componentByVariable(
                            tab.path("components"), variable);
                    if (found != null) {
                        return found;
                    }
                }
            }
        }
        return null;
    }

    private void assertMinZero(JsonNode definition, String variable) {
        JsonNode component = componentByVariable(
                definition.path("components"), variable);
        assertThat(component).as("component %s", variable).isNotNull();
        boolean minZero = false;
        for (JsonNode rule : component.path("validations")) {
            if ("min".equals(rule.path("type").asString())
                    && rule.path("value").asDouble() == 0) {
                minZero = true;
            }
        }
        assertThat(minZero).as("%s has min 0 validation", variable).isTrue();
    }

    // --- seed sync ---------------------------------------------------------

    @Test
    void legacySeedRowsAreAdoptedOnceWithCurrentSeedContent() {
        // Pre-hash rows as an older build left them on the deployed DB:
        // dashboard without column filters, demo page fee without min,
        // loan form amount without min.
        List<PageDefinitionEntity> pageRows = new ArrayList<>(List.of(
                new PageDefinitionEntity("default", "slaDefinitionsPage", 5,
                        "not-json", Instant.now()),
                new PageDefinitionEntity("default", "operationsDashboard", 1,
                        "{\"key\":\"operationsDashboard\",\"components\":[]}",
                        Instant.now()),
                new PageDefinitionEntity("default", "validationEventDemoPage", 3,
                        "{\"key\":\"validationEventDemoPage\",\"components\":"
                                + "[{\"id\":\"fee\",\"type\":\"number\","
                                + "\"variable\":\"fee\"}]}",
                        Instant.now())));
        List<FormDefinitionEntity> formRows = new ArrayList<>(List.of(
                new FormDefinitionEntity("default", "loanApplication", 2,
                        "{\"key\":\"loanApplication\",\"components\":"
                                + "[{\"id\":\"c2\",\"type\":\"number\","
                                + "\"variable\":\"amount\"}],\"outcomes\":[]}",
                        Instant.now())));

        PageDefinitionService pages = pageService(pageRows);
        FormDefinitionService forms = formService(formRows);

        // Corrupt legacy row self-heals instead of failing startup.
        assertThat(pages.getRequired("default", "slaDefinitionsPage", null)
                .path("version").asInt()).isEqualTo(6);
        JsonNode dashboard = pages.getRequired("default", "operationsDashboard", null);
        assertThat(dashboard.path("version").asInt()).isEqualTo(2);
        assertThat(dashboard.path(SeedDefinitionSync.FIELD_SEED_MANAGED).asBoolean())
                .isTrue();
        assertThat(dashboard.path(SeedDefinitionSync.FIELD_SEED_HASH).asString())
                .isNotBlank();
        // Column filters (the reported missing feature) are in the seed.
        assertThat(dashboard.toString()).contains("\"filterable\":true");

        JsonNode demo = pages.getRequired("default", "validationEventDemoPage", null);
        assertThat(demo.path("version").asInt()).isEqualTo(4);
        assertMinZero(demo, "fee");

        JsonNode loan = forms.getRequired("default", "loanApplication", null);
        assertThat(loan.path("version").asInt()).isEqualTo(3);
        assertMinZero(loan, "amount");
        assertMinZero(loan, "guaranteedAmount");

        // Restart against the same DB: hashes match, nothing is re-stored.
        int pageRowCount = pageRows.size();
        int formRowCount = formRows.size();
        pageService(pageRows);
        formService(formRows);
        assertThat(pageRows).hasSize(pageRowCount);
        assertThat(formRows).hasSize(formRowCount);
    }

    @Test
    void userSavedSeedDefinitionIsNeverOverwritten() throws Exception {
        List<PageDefinitionEntity> pageRows = new ArrayList<>();
        PageDefinitionService pages = pageService(pageRows);
        ObjectNode edited = (ObjectNode) pages
                .getRequired("default", "operationsDashboard", null).deepCopy();
        edited.put("name", "Dashboard của tôi");
        JsonNode deployed = pages.deploy("default", edited);
        assertThat(deployed.path(SeedDefinitionSync.FIELD_SEED_MANAGED).asBoolean())
                .isFalse();
        assertThat(deployed.has(SeedDefinitionSync.FIELD_SEED_HASH)).isFalse();

        int rowCount = pageRows.size();
        PageDefinitionService restarted = pageService(pageRows);
        assertThat(pageRows).hasSize(rowCount);
        assertThat(restarted.getRequired("default", "operationsDashboard", null)
                .path("name").asString()).isEqualTo("Dashboard của tôi");
    }

    @Test
    void seedEditedOutsideDeployPathIsLeftAlone() {
        List<FormDefinitionEntity> formRows = new ArrayList<>();
        FormDefinitionService forms = formService(formRows);
        ObjectNode tampered = (ObjectNode) forms
                .getRequired("default", "loanApplication", null).deepCopy();
        // Content changed but the seed hash kept (e.g. direct DB edit):
        // hash mismatch must protect it from the next seed sync.
        tampered.put("name", "Đã sửa tay");
        formRows.add(new FormDefinitionEntity("default", "loanApplication",
                tampered.path("version").asInt() + 1, tampered.toString(),
                Instant.now()));

        int rowCount = formRows.size();
        FormDefinitionService restarted = formService(formRows);
        assertThat(formRows).hasSize(rowCount);
        assertThat(restarted.getRequired("default", "loanApplication", null)
                .path("name").asString()).isEqualTo("Đã sửa tay");
    }

    // --- negative amounts ---------------------------------------------------

    private FormSubmissionValidator submissionValidator() {
        return new FormSubmissionValidator(
                new ConditionEvaluator(new FlwExpressionEvaluator()),
                new RichTextSanitizer());
    }

    private List<String> problemVariables(List<ValidationProblem> problems) {
        return problems.stream().map(ValidationProblem::variable).toList();
    }

    @Test
    void negativeFeeAmountAndGuaranteedAmountAreRejectedServerSide()
            throws Exception {
        PageDefinitionService pages = pageService(new ArrayList<>());
        FormDefinitionService forms = formService(new ArrayList<>());
        FormSubmissionValidator validator = submissionValidator();

        JsonNode demo = pages.getRequired("default", "validationEventDemoPage", null);
        var negativeFee = validator.validate(demo, "submit", mapper.readTree(
                "{\"loanCode\":\"LN-1234\",\"principal\":10000000,"
                        + "\"fee\":-5,\"termMonths\":12}"));
        assertThat(problemVariables(negativeFee.problems())).contains("fee");
        var zeroFee = validator.validate(demo, "submit", mapper.readTree(
                "{\"loanCode\":\"LN-1234\",\"principal\":10000000,"
                        + "\"fee\":0,\"termMonths\":12}"));
        assertThat(problemVariables(zeroFee.problems())).doesNotContain("fee");

        JsonNode loan = forms.getRequired("default", "loanApplication", null);
        var negative = validator.validate(loan, "approve", mapper.readTree(
                "{\"applicant\":\"A\",\"amount\":-1,\"loanType\":\"x\","
                        + "\"confirmed\":true,\"guarantors\":[{\"name\":\"G\","
                        + "\"guaranteedAmount\":-2}]}"));
        assertThat(problemVariables(negative.problems()))
                .contains("amount", "guarantors[0].guaranteedAmount");
        var zero = validator.validate(loan, "approve", mapper.readTree(
                "{\"applicant\":\"A\",\"amount\":0,\"loanType\":\"x\","
                        + "\"confirmed\":true,\"guarantors\":[{\"name\":\"G\","
                        + "\"guaranteedAmount\":0}]}"));
        assertThat(problemVariables(zero.problems()))
                .doesNotContain("amount", "guarantors[0].guaranteedAmount");
    }

    @Test
    void decideCoversInsertCurrentAndChangedSeed() throws Exception {
        JsonNode seed = mapper.readTree("{\"key\":\"k\",\"components\":[]}");
        assertThat(SeedDefinitionSync.decide(null, seed))
                .isEqualTo(SeedDefinitionSync.Decision.INSERT);
        ObjectNode stored = (ObjectNode) seed.deepCopy();
        SeedDefinitionSync.stampSeed(stored);
        stored.put("version", 7);
        stored.put("deployedAt", Instant.now().toString());
        assertThat(SeedDefinitionSync.decide(stored, seed))
                .isEqualTo(SeedDefinitionSync.Decision.SKIP);
        JsonNode changedSeed = mapper.readTree(
                "{\"key\":\"k\",\"components\":[{\"id\":\"a\"}]}");
        assertThat(SeedDefinitionSync.decide(stored, changedSeed))
                .isEqualTo(SeedDefinitionSync.Decision.UPDATE);
    }
}
