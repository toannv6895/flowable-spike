package com.example.spike.cmmn.application;

import com.example.spike.engineshared.application.ModelingDefinitionService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import com.example.spike.decisionservice.api.DecisionServiceConstants;
import com.example.spike.decisionservice.infrastructure.persistence.DecisionServiceDefinitionEntity;
import com.example.spike.decisionservice.infrastructure.persistence.DecisionServiceDefinitionRepository;
import com.example.spike.engineshared.api.EngineException;
import com.example.spike.engineshared.domain.ModelingSeedDefinitions;
import com.example.spike.engineshared.api.EngineModelTypes;
import com.example.spike.engineshared.api.ProblemIds;
import org.flowable.dmn.api.DmnRepositoryService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import tools.jackson.databind.ObjectMapper;

/**
 * Wave-1b CMMN dev round 4: reopen hẹp của
 * cmmn-regression-adversarial-3 (adv-5). Seed
 * {@code loanDecisionService} đóng gói DMN {@code loanDecision} có
 * model nhưng chưa deploy trong engine (ensureSeed lưu thẳng, không
 * deploy DMN): validate sạch, deploy case 200, start lần đầu 422
 * "DMN model 'loanDecision' has no decision 'loanDecision'" — chỉ
 * hết sau khi evaluate một lần (đường evaluate tự deploy). §7.1:
 * validate sạch phải start được lần đầu, không cần evaluate trước;
 * DMN đóng gói thật sự thiếu / chỉ có ở tenant khác vẫn bị chặn
 * fail-closed và không deploy lén dữ liệu tenant khác.
 *
 * <p>Tenant tươi mỗi test + service entity lưu thẳng như ensureSeed
 * tái hiện đúng trạng thái seed trên stack tươi mà không phụ thuộc
 * trạng thái engine của tenant {@code default} dùng chung giữa các
 * test. DMN deployment bị xoá sau deploy case để chứng minh chính
 * start (không chỉ deploy) bảo đảm DMN đóng gói đã deploy.
 */
@SpringBootTest(properties =
        "spike.form.files.directory=target/test-content-files")
class CmmnSeedDecisionServiceStartTest {

    private static final String CASE_KEY = "seedDecisionCase";

    @Autowired
    private ModelingDefinitionService definitions;
    @Autowired
    private com.example.spike.design.application.EngineValidationService validation;
    @Autowired
    private CmmnRuntimeService cmmnRuntime;
    @Autowired
    private DecisionServiceDefinitionRepository serviceRepository;
    @Autowired
    private DmnRepositoryService dmnRepository;

    private final ObjectMapper mapper = new ObjectMapper();

    private String freshTenant(String label) {
        return "army-cmmn-adv5-" + label + "-" + System.nanoTime();
    }

    /** Seed-shaped service row, saved direct like ensureSeed does. */
    private void saveSeedService(String tenant) {
        saveService(tenant, DecisionServiceConstants.SEED_KEY,
                DecisionServiceConstants.SEED_DECISION_KEY);
    }

    private void saveService(String tenant, String serviceKey,
                             String dmnKey) {
        String content = """
                {"key":"%s","name":"%s",
                 "outputDecisions":[{"decisionKey":"%s",
                   "inputMappings":[
                     {"source":"amount","target":"salary"},
                     {"source":"salary","target":"salary"},
                     {"source":"riskTier","target":"riskTier"}],
                   "outputMappings":[
                     {"source":"approved","target":"approved"},
                     {"source":"decision","target":"decision"}]}],
                 "encapsulatedDecisions":[],"inputMappings":[],
                 "outputMappings":[]}
                """.formatted(serviceKey,
                DecisionServiceConstants.SEED_NAME, dmnKey);
        serviceRepository.save(new DecisionServiceDefinitionEntity(
                UUID.randomUUID().toString(), tenant, serviceKey,
                DecisionServiceConstants.SEED_NAME, 1, content,
                Instant.now()));
    }

    private void saveCase(String tenant) throws Exception {
        saveCase(tenant, CASE_KEY,
                DecisionServiceConstants.SEED_KEY);
    }

    private void saveCase(String tenant, String caseKey,
                          String serviceKey) throws Exception {
        String content = """
                {"nodes":[
                  {"id":"decide","type":"decisionTask","label":"D",
                   "x":100,"y":100,
                   "props":{"decisionServiceKey":"%s"}},
                  {"id":"main","type":"humanTask","label":"M",
                   "x":300,"y":100,"props":{"assignee":"olivia"}}],
                 "edges":[],"sentries":[]}
                """.formatted(serviceKey);
        String xml = """
                <?xml version="1.0"?>
                <definitions xmlns="http://www.omg.org/spec/CMMN/20151109/MODEL"
                    xmlns:flowable="http://flowable.org/cmmn"
                    xmlns:sr="http://orchestrate.example/sr"
                    targetNamespace="http://example.com/spike">
                  <case id="%s" name="%s">
                    <casePlanModel id="plan" name="Plan">
                      <planItem id="pi_decide" definitionRef="decide"/>
                      <planItem id="pi_main" definitionRef="main"/>
                      <decisionTask id="decide" name="D">
                        <extensionElements>
                          <sr:reference decisionServiceKey="%s"/>
                        </extensionElements>
                      </decisionTask>
                      <humanTask id="main" name="M"
                          flowable:assignee="olivia"/>
                    </casePlanModel>
                  </case>
                </definitions>
                """.formatted(caseKey, caseKey, serviceKey);
        definitions.save(tenant, EngineModelTypes.CMMN, caseKey, caseKey,
                mapper.readTree(content), xml);
    }

    private long deployedSeedDecisions(String tenant) {
        return dmnRepository.createDecisionQuery()
                .decisionKey(DecisionServiceConstants.SEED_DECISION_KEY)
                .decisionTenantId(tenant).count();
    }

    private void deleteDmnDeployments(String tenant) {
        dmnRepository.createDeploymentQuery()
                .deploymentTenantId(tenant).list()
                .forEach(deployment -> dmnRepository
                        .deleteDeployment(deployment.getId()));
    }

    @Test
    void seedServiceFirstStartWithoutEvaluate() throws Exception {
        String tenant = freshTenant("seed");
        // DMN model exists in the tenant, never deployed to the
        // engine; service row is the seed shape (no DMN deploy).
        definitions.save(tenant, EngineModelTypes.DMN,
                ModelingSeedDefinitions.DMN_KEY,
                ModelingSeedDefinitions.DMN_NAME,
                mapper.readTree(ModelingSeedDefinitions.DMN_CONTENT),
                ModelingSeedDefinitions.DMN_XML);
        saveSeedService(tenant);
        saveCase(tenant);
        assertThat(deployedSeedDecisions(tenant)).isZero();

        var result = validation.validate(tenant, EngineModelTypes.CMMN,
                CASE_KEY, null, null);
        assertThat(result.valid())
                .as("problems: %s", result.problems()).isTrue();
        cmmnRuntime.deploy(tenant, CASE_KEY);
        // Recreate the fresh-stack seed state (packaged DMN not in
        // the engine) so the first start itself is what is proven,
        // even if case deploy also ensures the packaged DMN.
        deleteDmnDeployments(tenant);
        assertThat(deployedSeedDecisions(tenant)).isZero();

        var started = cmmnRuntime.start(tenant, CASE_KEY,
                Map.of("salary", 2000, "riskTier", "LOW",
                        "amount", 2000));
        assertThat(started.caseInstanceId()).isNotBlank();
        var view = cmmnRuntime.caseView(tenant,
                started.caseInstanceId());
        assertThat(view.variables().get("approved")).isEqualTo(true);
        assertThat(view.variables().get("decision"))
                .isEqualTo("APPROVE");
        assertThat(deployedSeedDecisions(tenant)).isPositive();

        // Ensuring is idempotent: a second start publishes no new
        // DMN version.
        long deployments = dmnRepository.createDeploymentQuery()
                .deploymentTenantId(tenant).count();
        cmmnRuntime.start(tenant, CASE_KEY,
                Map.of("salary", 2000, "riskTier", "LOW",
                        "amount", 2000));
        assertThat(dmnRepository.createDeploymentQuery()
                .deploymentTenantId(tenant).count())
                .isEqualTo(deployments);
    }

    /**
     * Tenant {@code default} (nơi seed thật sống): DMN đóng gói phải
     * có mặt ở cả blank engine tenant (evaluate/Work) lẫn explicit
     * {@code default} (case chạy), và start tự khôi phục cả hai khi
     * deployment bị xoá. Key riêng để không phụ thuộc trạng thái
     * seed dùng chung của context test.
     */
    @Test
    void defaultTenantEnsurePublishesBlankAndExplicit()
            throws Exception {
        String tenant = "default";
        String suffix = String.valueOf(System.nanoTime());
        String dmnKey = "adv5Decision" + suffix;
        String serviceKey = "adv5Service" + suffix;
        String caseKey = "adv5Case" + suffix;
        definitions.save(tenant, EngineModelTypes.DMN, dmnKey, dmnKey,
                mapper.readTree(ModelingSeedDefinitions.DMN_CONTENT),
                ModelingSeedDefinitions.DMN_XML
                        .replace("loanDecision", dmnKey));
        saveService(tenant, serviceKey, dmnKey);
        saveCase(tenant, caseKey, serviceKey);
        assertThat(blankDecisions(dmnKey)).isZero();
        assertThat(deployedDecisions(tenant, dmnKey)).isZero();

        var result = validation.validate(tenant, EngineModelTypes.CMMN,
                caseKey, null, null);
        assertThat(result.valid())
                .as("problems: %s", result.problems()).isTrue();
        cmmnRuntime.deploy(tenant, caseKey);
        assertThat(blankDecisions(dmnKey)).isPositive();
        assertThat(deployedDecisions(tenant, dmnKey)).isPositive();

        deleteDmnDeploymentsNamed(dmnKey);
        assertThat(blankDecisions(dmnKey)).isZero();
        assertThat(deployedDecisions(tenant, dmnKey)).isZero();
        var started = cmmnRuntime.start(tenant, caseKey,
                Map.of("salary", 2000, "riskTier", "LOW",
                        "amount", 2000));
        assertThat(cmmnRuntime.caseView(tenant,
                started.caseInstanceId()).variables().get("decision"))
                .isEqualTo("APPROVE");
        assertThat(blankDecisions(dmnKey)).isPositive();
        assertThat(deployedDecisions(tenant, dmnKey)).isPositive();
    }

    private long blankDecisions(String dmnKey) {
        return dmnRepository.createDecisionQuery()
                .decisionKey(dmnKey).decisionWithoutTenantId().count();
    }

    private long deployedDecisions(String tenant, String dmnKey) {
        return dmnRepository.createDecisionQuery()
                .decisionKey(dmnKey).decisionTenantId(tenant).count();
    }

    private void deleteDmnDeploymentsNamed(String name) {
        dmnRepository.createDeploymentQuery()
                .deploymentWithoutTenantId().list().stream()
                .filter(d -> name.equals(d.getName()))
                .forEach(d -> dmnRepository.deleteDeployment(d.getId()));
        dmnRepository.createDeploymentQuery()
                .deploymentTenantId("default").list().stream()
                .filter(d -> name.equals(d.getName()))
                .forEach(d -> dmnRepository.deleteDeployment(d.getId()));
    }

    @Test
    void packagedDmnMissingStillBlocked() throws Exception {
        // Non-seed packaged DMN: the seed key loanDecision
        // materialises in every tenant (EXP-W5-5), so only a custom
        // decision can be genuinely missing -- and it must block.
        String tenant = freshTenant("missing");
        String suffix = String.valueOf(System.nanoTime());
        String serviceKey = "missingSvc" + suffix;
        String dmnKey = "missingDecision" + suffix;
        saveService(tenant, serviceKey, dmnKey);
        saveCase(tenant, CASE_KEY, serviceKey);

        var result = validation.validate(tenant, EngineModelTypes.CMMN,
                CASE_KEY, null, null);
        assertThat(result.valid()).isFalse();
        assertThat(result.problems())
                .anyMatch(problem -> ProblemIds
                        .CMMN_DECISION_SERVICE_DECISION_NOT_FOUND
                        .equals(problem.id()));
        assertThatThrownBy(() -> cmmnRuntime.deploy(tenant, CASE_KEY))
                .isInstanceOf(EngineException.class)
                .extracting(e -> ((EngineException) e).getStatus())
                .isEqualTo(422);
        assertThat(deployedDecisions(tenant, dmnKey)).isZero();
    }

    @Test
    void packagedDmnOnlyInOtherTenantFailsClosed() throws Exception {
        // Custom (non-seed) DMN owned by another tenant: no
        // cross-tenant fallback, nothing deployed into this tenant.
        String owner = freshTenant("owner");
        String tenant = freshTenant("other");
        String suffix = String.valueOf(System.nanoTime());
        String serviceKey = "otherSvc" + suffix;
        String dmnKey = "otherDecision" + suffix;
        definitions.save(owner, EngineModelTypes.DMN, dmnKey, dmnKey,
                mapper.readTree(ModelingSeedDefinitions.DMN_CONTENT),
                ModelingSeedDefinitions.DMN_XML
                        .replace("loanDecision", dmnKey));
        saveService(tenant, serviceKey, dmnKey);
        saveCase(tenant, CASE_KEY, serviceKey);

        var result = validation.validate(tenant, EngineModelTypes.CMMN,
                CASE_KEY, null, null);
        assertThat(result.valid()).isFalse();
        assertThatThrownBy(() -> cmmnRuntime.deploy(tenant, CASE_KEY))
                .isInstanceOf(EngineException.class);
        // Nothing of the other tenant was deployed into this tenant.
        assertThat(deployedDecisions(tenant, dmnKey)).isZero();
        assertThat(deployedDecisions(owner, dmnKey)).isZero();
    }
}
