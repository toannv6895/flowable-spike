package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.example.spike.eventregistry.application.ChannelDefinitionService;
import com.example.spike.eventregistry.application.EventDefinitionService;
import com.example.spike.eventregistry.application.EventRuntimeService;
import com.example.spike.eventregistry.domain.ChannelDefinition;
import com.example.spike.eventregistry.domain.EventDefinition;
import com.example.spike.eventregistry.domain.EventRegistryException;
import com.example.spike.eventregistry.domain.PayloadField;
import com.example.spike.eventregistry.engine.EngineJsonGenerator;
import org.flowable.cmmn.api.CmmnRuntimeService;
import org.flowable.cmmn.api.CmmnTaskService;
import org.flowable.engine.HistoryService;
import org.flowable.engine.ManagementService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.TaskService;
import org.flowable.job.api.Job;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * Channel/Event runtime on the real OSS Event Registry engine: internal
 * publish starts the seed BPMN process, boundary correlation matches only
 * the right loanId, CMMN listener activates its human task, the send task
 * publishes back to the internal channel, duplicates are not redelivered.
 */
@SpringBootTest
class EventRegistryRuntimeTest {

    private static final String TENANT = "default";

    @Autowired private EventRuntimeService runtimeService;
    @Autowired private EventDefinitionService eventService;
    @Autowired private ChannelDefinitionService channelService;
    @Autowired private EngineJsonGenerator jsonGenerator;
    @Autowired private RuntimeService processRuntime;
    @Autowired private TaskService taskService;
    @Autowired private ManagementService managementService;
    @Autowired private HistoryService historyService;
    @Autowired private CmmnRuntimeService cmmnRuntime;
    @Autowired private CmmnTaskService cmmnTaskService;

    @Test
    void publishInternalEventStartsProcessWithMappedVariables() {
        String loanId = "L-" + UUID.randomUUID();
        var result = runtimeService.publishInbound(TENANT, "loanInternalInbound", null,
                Map.of("loanId", loanId, "approvedBy", "olivia", "amount", 5000.0),
                null, "test");
        assertThat(result.status()).isEqualTo("RECEIVED");
        assertThat(result.correlationValues()).containsEntry("loanId", loanId);
        runAsyncJobs();

        var instances = processRuntime.createProcessInstanceQuery()
                .processDefinitionKey("loanEventProcess")
                .variableValueEquals("loanId", loanId).list();
        assertThat(instances).hasSize(1);
        String instanceId = instances.get(0).getId();
        assertThat(processRuntime.getVariable(instanceId, "approvedBy")).isEqualTo("olivia");
        assertThat(processRuntime.getVariable(instanceId, "loanAmount")).isEqualTo(5000.0);
        assertThat(taskService.createTaskQuery().processInstanceId(instanceId)
                .taskDefinitionKey("reviewLoan").count()).isEqualTo(1);
    }

    @Test
    void boundaryEventMatchesOnlyCorrectCorrelation() {
        String loanId = "L-" + UUID.randomUUID();
        runtimeService.publishInbound(TENANT, "loanInternalInbound", null,
                Map.of("loanId", loanId, "approvedBy", "olivia", "amount", 100.0), null, "test");
        runAsyncJobs();
        String instanceId = processRuntime.createProcessInstanceQuery()
                .processDefinitionKey("loanEventProcess")
                .variableValueEquals("loanId", loanId).singleResult().getId();

        // Wrong correlation: boundary must not fire, review task stays.
        runtimeService.publishInbound(TENANT, "loanInternalInbound", "loanDisbursed",
                Map.of("loanId", "L-other-" + UUID.randomUUID(), "disbursedAmount", 100.0),
                null, "test");
        runAsyncJobs();
        assertThat(taskService.createTaskQuery().processInstanceId(instanceId).count())
                .isEqualTo(1);

        // Correct correlation: boundary fires, process ends via disbursed path.
        runtimeService.publishInbound(TENANT, "loanInternalInbound", "loanDisbursed",
                Map.of("loanId", loanId, "disbursedAmount", 100.0), null, "test");
        runAsyncJobs();
        assertThat(processRuntime.createProcessInstanceQuery()
                .processInstanceId(instanceId).count()).isZero();
        assertThat(historyService.createHistoricProcessInstanceQuery()
                .processInstanceId(instanceId).singleResult().getEndActivityId())
                .isEqualTo("endDisbursed");
    }

    @Test
    void cmmnEventListenerActivatesHumanTaskOnMatchingCorrelation() {
        String loanId = "L-" + UUID.randomUUID();
        var caseInstance = cmmnRuntime.createCaseInstanceBuilder()
                .caseDefinitionKey("loanEventCase")
                .tenantId(TENANT)
                .variable("loanId", loanId)
                .start();
        assertThat(cmmnTaskService.createTaskQuery().caseInstanceId(caseInstance.getId())
                .count()).isZero();

        runtimeService.publishInbound(TENANT, "loanInternalInbound", null,
                Map.of("loanId", "L-other-" + UUID.randomUUID(),
                        "approvedBy", "olivia", "amount", 10.0), null, "test");
        runAsyncJobs();
        assertThat(cmmnTaskService.createTaskQuery().caseInstanceId(caseInstance.getId())
                .count()).isZero();

        runtimeService.publishInbound(TENANT, "loanInternalInbound", null,
                Map.of("loanId", loanId, "approvedBy", "olivia", "amount", 10.0), null, "test");
        runAsyncJobs();
        assertThat(cmmnTaskService.createTaskQuery().caseInstanceId(caseInstance.getId())
                .taskDefinitionKey("reviewCaseTask").count()).isEqualTo(1);
    }

    @Test
    void sendTaskPublishesToInternalChannelAndStartsProcess() {
        String loanId = "L-" + UUID.randomUUID();
        processRuntime.createProcessInstanceBuilder()
                .processDefinitionKey("loanNotifier")
                .tenantId(TENANT)
                .variable("loanId", loanId)
                .variable("approvedBy", "olivia")
                .variable("loanAmount", 777.0)
                .start();
        runAsyncJobs();
        assertThat(processRuntime.createProcessInstanceQuery()
                .processDefinitionKey("loanEventProcess")
                .variableValueEquals("loanId", loanId).count()).isEqualTo(1);
        assertThat(runtimeService.auditList(TENANT, "loanApproved"))
                .anyMatch(row -> "SENT".equals(row.status())
                        && "loanInternalOutbound".equals(row.channelKey())
                        && "process".equals(row.source()));
    }

    @Test
    void duplicateDedupKeyIsNotDeliveredTwice() {
        String loanId = "L-" + UUID.randomUUID();
        String dedupKey = "dedup-" + UUID.randomUUID();
        Map<String, Object> payload = Map.of("loanId", loanId, "approvedBy", "olivia",
                "amount", 1.0);
        var first = runtimeService.publishInbound(TENANT, "loanInternalInbound", null,
                payload, dedupKey, "test");
        var second = runtimeService.publishInbound(TENANT, "loanInternalInbound", null,
                payload, dedupKey, "test");
        runAsyncJobs();
        assertThat(first.status()).isEqualTo("RECEIVED");
        assertThat(second.status()).isEqualTo("DUPLICATE");
        assertThat(second.duplicate()).isTrue();
        assertThat(processRuntime.createProcessInstanceQuery()
                .processDefinitionKey("loanEventProcess")
                .variableValueEquals("loanId", loanId).count()).isEqualTo(1);
    }

    /** Regression W3-CHAN-2: concurrent same dedupKey delivers once. */
    @Test
    void concurrentDuplicateDedupKeyDeliversOnce() throws Exception {
        String loanId = "L-" + UUID.randomUUID();
        String dedupKey = "dedup-conc-" + UUID.randomUUID();
        Map<String, Object> payload = Map.of("loanId", loanId, "approvedBy", "olivia",
                "amount", 1.0);
        var pool = java.util.concurrent.Executors.newFixedThreadPool(4);
        try {
            var futures = new java.util.ArrayList<java.util.concurrent.Future<EventRuntimeService.PublishResult>>();
            for (int i = 0; i < 4; i++) {
                futures.add(pool.submit(() -> runtimeService.publishInbound(
                        TENANT, "loanInternalInbound", null, payload, dedupKey, "test")));
            }
            var results = new java.util.ArrayList<EventRuntimeService.PublishResult>();
            for (var future : futures) {
                results.add(future.get(60, java.util.concurrent.TimeUnit.SECONDS));
            }
            assertThat(results.stream().filter(r -> "RECEIVED".equals(r.status())).count())
                    .isEqualTo(1);
            assertThat(results.stream().filter(r -> "DUPLICATE".equals(r.status())).count())
                    .isEqualTo(3);
        } finally {
            pool.shutdownNow();
        }
        runAsyncJobs();
        assertThat(processRuntime.createProcessInstanceQuery()
                .processDefinitionKey("loanEventProcess")
                .variableValueEquals("loanId", loanId).count()).isEqualTo(1);
    }

    @Test
    void payloadValidationRejectsMissingCorrelationAndWrongType() {
        assertThatThrownBy(() -> runtimeService.publishInbound(TENANT, "loanInternalInbound",
                null, Map.of("approvedBy", "olivia"), null, "test"))
                .isInstanceOf(EventRegistryException.class)
                .satisfies(e -> assertThat(((EventRegistryException) e).getProblems())
                        .anyMatch(p -> "correlationValueRequired".equals(p.problemId())));
        assertThatThrownBy(() -> runtimeService.publishInbound(TENANT, "loanInternalInbound",
                null, Map.of("loanId", "L-x", "amount", "not-a-number"), null, "test"))
                .isInstanceOf(EventRegistryException.class)
                .satisfies(e -> assertThat(((EventRegistryException) e).getProblems())
                        .anyMatch(p -> "payloadFieldTypeMismatch".equals(p.problemId())));
    }

    @Test
    void deployLatestVersionWinsAndEngineJsonIsGenerated() {
        String key = "versionedEvent" + System.nanoTime();
        EventDefinition v1 = eventService.deploy(TENANT, new EventDefinition(key, "V1", "",
                TENANT, null,
                List.of(new PayloadField("id", "string", false, true, false, null, false)),
                null, null));
        EventDefinition v2 = eventService.deploy(TENANT, new EventDefinition(key, "V2", "",
                TENANT, null,
                List.of(new PayloadField("id", "string", false, true, false, null, false),
                        new PayloadField("note", "string", false, false, false, null, false)),
                null, null));
        assertThat(v1.version()).isEqualTo(1);
        assertThat(v2.version()).isEqualTo(2);
        assertThat(v2.engineStatus()).isEqualTo("DEPLOYED");
        assertThat(eventService.getRequired(TENANT, key, null).version()).isEqualTo(2);
        assertThat(eventService.getRequired(TENANT, key, 1).name()).isEqualTo("V1");
        String json = jsonGenerator.eventJson(v2);
        assertThat(json).contains("\"correlationParameters\"").contains("\"note\"");
    }

    @Test
    void brokerChannelIsConfigOnlyAndTestConnectionIsHonest() {
        ChannelDefinition kafka = channelService.getRequired(TENANT, "orderKafkaInbound", null);
        assertThat(kafka.engineStatus()).isEqualTo("CONFIG_ONLY");
        Map<String, Object> result = runtimeService.testConnection(TENANT, "orderKafkaInbound");
        assertThat(result.get("status")).isEqualTo("BLOCKED");
        String json = jsonGenerator.channelJson(kafka);
        assertThat(json).contains("\"type\":\"kafka\"").contains("\"groupId\":\"spike-orders\"")
                .contains("\"topics\":[\"orders\"]");
        // Sending through a config-only broker channel fails honestly, not fake SENT.
        channelService.deploy(TENANT, new ChannelDefinition("orderKafkaOutbound",
                "Order Kafka outbound", "", TENANT, null, "outbound", "kafka", "orderPlaced",
                "orders-out", "json", null, null, null, null, List.of(), "none", null, null,
                Map.of(), null, null));
        var send = runtimeService.sendOutbound(TENANT, "orderKafkaOutbound", null,
                Map.of("orderId", "O-1"), null, "test");
        assertThat(send.status()).isEqualTo("FAILED");
    }

    /** Async executor is off in this spike; run queued jobs synchronously. */
    private void runAsyncJobs() {
        for (int round = 0; round < 10; round++) {
            List<Job> jobs = managementService.createJobQuery().list();
            if (jobs.isEmpty()) {
                return;
            }
            jobs.forEach(job -> managementService.executeJob(job.getId()));
        }
    }
}
