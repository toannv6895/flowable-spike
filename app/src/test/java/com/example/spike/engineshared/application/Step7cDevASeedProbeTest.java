package com.example.spike.engineshared.application;

import com.example.spike.bpmn.application.BpmnValidator;
import com.example.spike.cmmn.application.CmmnReferenceChecker;
import com.example.spike.engineshared.domain.ModelingSeedDefinitions;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.example.spike.decisionservice.api.DecisionServiceConstants;
import com.example.spike.decisionservice.infrastructure.persistence.DecisionServiceDefinitionEntity;
import com.example.spike.decisionservice.infrastructure.persistence.DecisionServiceDefinitionRepository;
import com.example.spike.history.application.HistoryLevelConfigService;
import com.example.spike.engineshared.api.HistoryLevelPort;
import com.example.spike.engineshared.api.ProblemIds;
import com.example.spike.engineshared.api.ValidationProblem;
import com.example.spike.notification.api.NotificationModelConstants;
import com.example.spike.notification.infrastructure.persistence.NotificationDefinitionEntity;
import com.example.spike.notification.infrastructure.persistence.NotificationDefinitionRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import tools.jackson.databind.ObjectMapper;

/**
 * Step 7c cluster A DB-state probe (design §4.1, contract-freeze
 * fixture): BPMN/CMMN validate over the notification and
 * decision-service reference catalogs must keep the exact
 * seed/soft-delete/cross-tenant verdicts and must not write —
 * COUNT_AS_EXISTING never materialises a seed row, for either
 * standard. Problem list and seed-row state are captured
 * before/after validate on fresh tenants.
 */
@SpringBootTest(properties =
        "spike.form.files.directory=target/test-content-files")
class Step7cDevASeedProbeTest {

    @Autowired
    private BpmnValidator bpmnValidator;
    @Autowired
    private CmmnReferenceChecker cmmnChecker;
    @Autowired
    private ModelingDefinitionService definitions;
    @Autowired
    private NotificationDefinitionRepository notifications;
    @Autowired
    private DecisionServiceDefinitionRepository decisionServices;
    @Autowired
    private HistoryLevelPort historyLevels;
    @Autowired
    private HistoryLevelConfigService historyConfig;

    private final ObjectMapper mapper = new ObjectMapper();

    private String freshTenant(String label) {
        return "step7ca-" + label + "-" + System.nanoTime();
    }

    private String bpmnXml(String notificationKey,
                           String decisionServiceKey) {
        return "<?xml version=\"1.0\"?>"
                + "<definitions xmlns=\"http://www.omg.org/spec/BPMN/20100524/MODEL\" "
                + "xmlns:flowable=\"http://flowable.org/bpmn\" "
                + "xmlns:sr=\"http://example.org/sr\" "
                + "targetNamespace=\"http://example.org/army\">"
                + "<process id=\"probeProc\" isExecutable=\"true\">"
                + "<startEvent id=\"start\"/>"
                + "<serviceTask id=\"notify\"><extensionElements>"
                + "<sr:reference notificationKey=\""
                + notificationKey + "\"/>"
                + "</extensionElements></serviceTask>"
                + "<serviceTask id=\"decide\"><extensionElements>"
                + "<sr:reference decisionServiceKey=\""
                + decisionServiceKey + "\"/>"
                + "</extensionElements></serviceTask>"
                + "<endEvent id=\"end\"/>"
                + "<sequenceFlow id=\"f1\" sourceRef=\"start\" targetRef=\"notify\"/>"
                + "<sequenceFlow id=\"f2\" sourceRef=\"notify\" targetRef=\"decide\"/>"
                + "<sequenceFlow id=\"f3\" sourceRef=\"decide\" targetRef=\"end\"/>"
                + "</process></definitions>";
    }

    private List<ValidationProblem> validate(String tenant,
                                             String xml)
            throws Exception {
        return bpmnValidator.validateProblems(tenant, "probeProc",
                mapper.readTree("{\"nodes\":[],\"edges\":[]}"), xml);
    }

    private static boolean hasProblem(
            List<ValidationProblem> problems, String problemId) {
        return problems.stream()
                .anyMatch(p -> problemId.equals(p.id()));
    }

    private long seedRows(String tenant) {
        return notifications
                .findByTenantIdAndNotificationKeyOrderByVersionDesc(
                        tenant, NotificationModelConstants.SEED_KEY)
                .size()
                + decisionServices
                .findByTenantIdAndDecisionServiceKeyOrderByVersionDesc(
                        tenant, DecisionServiceConstants.SEED_KEY)
                .size();
    }

    private void saveSeedDmn(String tenant) throws Exception {
        definitions.save(tenant, "dmn",
                com.example.spike.engineshared.domain.ModelingSeedDefinitions.DMN_KEY,
                com.example.spike.engineshared.domain.ModelingSeedDefinitions.DMN_NAME,
                mapper.readTree(com.example.spike.engineshared.domain.ModelingSeedDefinitions.DMN_CONTENT),
                com.example.spike.engineshared.domain.ModelingSeedDefinitions.DMN_XML);
    }

    @Test
    void freshTenantSeedVerdictsAndNoValidateWrites()
            throws Exception {
        String tenant = freshTenant("fresh");
        String xml = bpmnXml(NotificationModelConstants.SEED_KEY,
                DecisionServiceConstants.SEED_KEY);
        assertThat(seedRows(tenant)).isZero();
        // Notification seed counts before materialisation; the
        // decision seed does not resolve while its DMN is absent.
        var problems = validate(tenant, xml);
        assertThat(hasProblem(problems,
                ProblemIds.BPMN_NOTIFICATION_REFERENCE_NOT_FOUND))
                .isFalse();
        assertThat(hasProblem(problems,
                ProblemIds.BPMN_DECISION_SERVICE_REFERENCE_NOT_FOUND))
                .isTrue();
        // CMMN checker: notification seed resolvable as in BPMN.
        // Decision seed resolvable here even before the DMN was
        // saved — pre-port asymmetry preserved verbatim: the
        // checker reads seed-DMN presence through
        // ModelingDefinitionService.exists, which materialises
        // the loanDecision seed definition on request, while the
        // BPMN validator reads its definition repository raw and
        // blocks. (CmmnSeedDecisionServiceStartTest's two
        // packaged-missing failures on the 7b tree are this same
        // pre-existing behaviour, not a 7c change.)
        assertThat(cmmnChecker.notificationResolvable(tenant,
                NotificationModelConstants.SEED_KEY)).isTrue();
        assertThat(cmmnChecker.decisionServiceResolvable(tenant,
                DecisionServiceConstants.SEED_KEY)).isTrue();
        var packaged = cmmnChecker.decisionService(tenant,
                DecisionServiceConstants.SEED_KEY);
        assertThat(packaged.exists()).isTrue();
        assertThat(packaged.packaged())
                .extracting(
                        CmmnReferenceChecker.PackagedDecision::decisionKey)
                .containsExactly(
                        DecisionServiceConstants.SEED_DECISION_KEY);
        // Neither validate nor the checker materialised a seed.
        assertThat(seedRows(tenant)).isZero();

        saveSeedDmn(tenant);
        problems = validate(tenant, xml);
        assertThat(hasProblem(problems,
                ProblemIds.BPMN_NOTIFICATION_REFERENCE_NOT_FOUND))
                .isFalse();
        assertThat(hasProblem(problems,
                ProblemIds.BPMN_DECISION_SERVICE_REFERENCE_NOT_FOUND))
                .isFalse();
        assertThat(cmmnChecker.decisionServiceResolvable(tenant,
                DecisionServiceConstants.SEED_KEY)).isTrue();
        assertThat(seedRows(tenant)).isZero();
    }

    @Test
    void softDeletedSeedsDoNotResolveAndAreNotResurrected()
            throws Exception {
        String tenant = freshTenant("deleted");
        saveSeedDmn(tenant);
        var notification = new NotificationDefinitionEntity(
                UUID.randomUUID().toString(), tenant,
                NotificationModelConstants.SEED_KEY, "Seed", 1,
                "{}", Instant.now());
        notification.setDeleted(true);
        notifications.save(notification);
        var decision = new DecisionServiceDefinitionEntity(
                UUID.randomUUID().toString(), tenant,
                DecisionServiceConstants.SEED_KEY, "Seed", 1,
                "{\"outputDecisions\":[{\"decisionKey\":"
                        + "\"loanDecision\"}]}",
                Instant.now());
        decision.setDeleted(true);
        decisionServices.save(decision);
        assertThat(seedRows(tenant)).isEqualTo(2);

        var problems = validate(tenant, bpmnXml(
                NotificationModelConstants.SEED_KEY,
                DecisionServiceConstants.SEED_KEY));
        assertThat(hasProblem(problems,
                ProblemIds.BPMN_NOTIFICATION_REFERENCE_NOT_FOUND))
                .isTrue();
        assertThat(hasProblem(problems,
                ProblemIds.BPMN_DECISION_SERVICE_REFERENCE_NOT_FOUND))
                .isTrue();
        assertThat(cmmnChecker.notificationResolvable(tenant,
                NotificationModelConstants.SEED_KEY)).isFalse();
        assertThat(cmmnChecker.decisionServiceResolvable(tenant,
                DecisionServiceConstants.SEED_KEY)).isFalse();
        assertThat(cmmnChecker.decisionService(tenant,
                DecisionServiceConstants.SEED_KEY).exists())
                .isFalse();
        // Validate wrote nothing: still exactly the deleted rows.
        assertThat(seedRows(tenant)).isEqualTo(2);
    }

    @Test
    void crossTenantReferencesReadAsMissing() throws Exception {
        String owner = freshTenant("owner");
        String other = freshTenant("other");
        notifications.save(new NotificationDefinitionEntity(
                UUID.randomUUID().toString(), owner, "probeNotice",
                "Probe", 1, "{}", Instant.now()));
        decisionServices.save(new DecisionServiceDefinitionEntity(
                UUID.randomUUID().toString(), owner, "probeService",
                "Probe", 1,
                "{\"outputDecisions\":[{\"decisionKey\":"
                        + "\"probeDmn\"}]}",
                Instant.now()));
        String xml = bpmnXml("probeNotice", "probeService");

        var ownerProblems = validate(owner, xml);
        assertThat(hasProblem(ownerProblems,
                ProblemIds.BPMN_NOTIFICATION_REFERENCE_NOT_FOUND))
                .isFalse();
        assertThat(hasProblem(ownerProblems,
                ProblemIds.BPMN_DECISION_SERVICE_REFERENCE_NOT_FOUND))
                .isFalse();

        var otherProblems = validate(other, xml);
        assertThat(hasProblem(otherProblems,
                ProblemIds.BPMN_NOTIFICATION_REFERENCE_NOT_FOUND))
                .isTrue();
        assertThat(hasProblem(otherProblems,
                ProblemIds.BPMN_DECISION_SERVICE_REFERENCE_NOT_FOUND))
                .isTrue();
        assertThat(cmmnChecker.notificationResolvable(other,
                "probeNotice")).isFalse();
        assertThat(cmmnChecker.decisionService(other,
                "probeService").exists()).isFalse();
    }

    @Test
    void historyLevelPortOverlaysConfiguredLevelOnly() {
        String tenant = freshTenant("history");
        String xml = "<?xml version=\"1.0\"?>"
                + "<definitions xmlns=\"http://www.omg.org/spec/BPMN/20100524/MODEL\" "
                + "targetNamespace=\"http://example.org/army\">"
                + "<process id=\"probeProc\" isExecutable=\"true\"/>"
                + "</definitions>";
        // No config: XML unchanged.
        assertThat(historyLevels.applyToXml(tenant,
                HistoryLevelPort.ModelKind.BPMN, "probeProc", xml))
                .isEqualTo(xml);
        historyConfig.put(tenant, "bpmn", "probeProc", "full",
                "probe");
        String overlaid = historyLevels.applyToXml(tenant,
                HistoryLevelPort.ModelKind.BPMN, "probeProc", xml);
        assertThat(overlaid).contains("historyLevel")
                .contains("full");
        // CMMN kind without config stays unchanged.
        assertThat(historyLevels.applyToXml(tenant,
                HistoryLevelPort.ModelKind.CMMN, "probeProc", xml))
                .isEqualTo(xml);
    }
}
