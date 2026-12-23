package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import com.example.spike.form.infrastructure.persistence.FormDefinitionRepository;
import com.example.spike.bpmn.application.BpmnValidator;
import com.example.spike.cmmn.application.CmmnReferenceChecker;
import com.example.spike.engineshared.api.ProblemIds;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * Step 7c cluster B DB-state probe (design §4.1): BPMN validate of
 * a form reference must not materialise the form seed (no DB
 * write), CMMN form existence must materialise it, and page /
 * security-policy existence stays tenant-scoped. Runs against the
 * real Spring wiring and database, fresh tenant per run.
 */
@SpringBootTest
class Step7cClusterBSeedProbeTest {

    private static final String SEED_FORM = "loanApplication";

    @Autowired private BpmnValidator bpmnValidator;
    @Autowired private CmmnReferenceChecker cmmnChecker;
    @Autowired private FormDefinitionRepository formRepository;

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void bpmnValidateDoesNotMaterialiseFormSeedCmmnDoes()
            throws Exception {
        String tenant = "step7c-b-"
                + UUID.randomUUID().toString().substring(0, 8);
        assertThat(formRepository
                .findFirstByTenantIdAndFormKeyOrderByVersionDesc(
                        tenant, SEED_FORM))
                .as("fresh tenant has no form seed row")
                .isEmpty();

        var content = mapper.readTree("""
                {"nodes":[
                  {"id":"start","type":"startEvent","props":{}},
                  {"id":"review","type":"userTask",
                   "props":{"formKey":"loanApplication"}},
                  {"id":"end","type":"endEvent","props":{}}],
                 "edges":[
                  {"id":"f1","source":"start","target":"review"},
                  {"id":"f2","source":"review","target":"end"}]}
                """);
        var problems = bpmnValidator.validateProblems(
                tenant, "probeProcess", content, null);
        assertThat(problems)
                .as("BPMN validate warns: seed not stored yet")
                .anyMatch(p -> ProblemIds.BPMN_FORM_REFERENCE_NOT_FOUND
                        .equals(p.id()));
        assertThat(formRepository
                .findFirstByTenantIdAndFormKeyOrderByVersionDesc(
                        tenant, SEED_FORM))
                .as("BPMN validate wrote nothing (COUNT_AS_EXISTING)")
                .isEmpty();

        assertThat(cmmnChecker.formExists(tenant, SEED_FORM))
                .as("CMMN form existence materialises the seed")
                .isTrue();
        assertThat(formRepository
                .findFirstByTenantIdAndFormKeyOrderByVersionDesc(
                        tenant, SEED_FORM))
                .as("seed row now stored for the tenant")
                .isPresent();

        // After materialisation the same BPMN validate is clean of
        // the form warning, and cross-tenant reads stay missing.
        var after = bpmnValidator.validateProblems(
                tenant, "probeProcess", content, null);
        assertThat(after).noneMatch(
                p -> ProblemIds.BPMN_FORM_REFERENCE_NOT_FOUND
                        .equals(p.id()));
        String otherTenant = tenant + "-other";
        assertThat(cmmnChecker.pageExists(otherTenant, "caseView"))
                .isFalse();
        assertThat(cmmnChecker.securityPolicyExists(
                otherTenant, "noSuchPolicy")).isFalse();
    }
}
