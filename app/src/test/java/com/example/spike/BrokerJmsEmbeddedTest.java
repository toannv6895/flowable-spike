package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.example.spike.eventregistry.application.ChannelDefinitionService;
import com.example.spike.eventregistry.application.EventRuntimeService;
import com.example.spike.eventregistry.domain.ChannelDefinition;
import org.apache.activemq.artemis.api.core.TransportConfiguration;
import org.apache.activemq.artemis.core.config.impl.ConfigurationImpl;
import org.apache.activemq.artemis.core.remoting.impl.invm.InVMAcceptorFactory;
import org.apache.activemq.artemis.jms.server.config.impl.JMSConfigurationImpl;
import org.apache.activemq.artemis.jms.server.embedded.EmbeddedJMS;
import org.flowable.engine.ManagementService;
import org.flowable.engine.RuntimeService;
import org.flowable.job.api.Job;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * EVT-03 JMS runtime proof: Apache ActiveMQ Artemis embedded in-VM
 * (vm:// acceptor, no socket, no Docker, no installation). The outbound
 * JMS channel sends through the OSS JmsOperations adapter to a real queue,
 * the inbound channel listener receives it, the pipeline correlates the
 * loanApproved event, audit RECEIVED (source broker) is recorded and the
 * seed BPMN process starts. Redeploying a new channel version must not
 * duplicate delivery (latest-version listener lifecycle).
 */
@SpringBootTest(properties = {
        "spike.eventregistry.jms.enabled=true",
        "spike.eventregistry.jms.broker-url=vm://0"
})
class BrokerJmsEmbeddedTest {

    private static final String TENANT = "default";
    private static EmbeddedJMS embedded;

    @Autowired private ChannelDefinitionService channelService;
    @Autowired private EventRuntimeService runtimeService;
    @Autowired private RuntimeService processRuntime;
    @Autowired private ManagementService managementService;

    @BeforeAll
    static void startEmbeddedArtemis() throws Exception {
        ConfigurationImpl config = new ConfigurationImpl();
        config.setPersistenceEnabled(false);
        config.setSecurityEnabled(false);
        config.setJMXManagementEnabled(false);
        config.addAcceptorConfiguration(new TransportConfiguration(
                InVMAcceptorFactory.class.getName()));
        embedded = new EmbeddedJMS().setConfiguration(config)
                .setJmsConfiguration(new JMSConfigurationImpl());
        embedded.start();
    }

    @AfterAll
    static void stopEmbeddedArtemis() throws Exception {
        if (embedded != null) {
            embedded.stop();
        }
    }

    private ChannelDefinition channel(String key, String direction, String destination) {
        return new ChannelDefinition(key, key, "", TENANT, null, direction, "jms",
                "loanApproved", destination, "json", null, null, null, null,
                List.of(), "none", null, null, Map.of("concurrency", "1"), null, null);
    }

    @Test
    void jmsOutboundToQueueInboundCorrelatesAndAudits() throws Exception {
        String queue = "loan-jms-" + UUID.randomUUID();
        ChannelDefinition inbound = channelService.deploy(TENANT,
                channel("jmsLoanInbound", "inbound", queue));
        assertThat(inbound.engineStatus()).isEqualTo("DEPLOYED");
        ChannelDefinition outbound = channelService.deploy(TENANT,
                channel("jmsLoanOutbound", "outbound", queue));
        assertThat(outbound.engineStatus()).isEqualTo("DEPLOYED");

        Map<String, Object> test = runtimeService.testConnection(TENANT, "jmsLoanInbound");
        assertThat(test.get("status")).isEqualTo("OK");

        String loanId = "L-JMS-" + UUID.randomUUID();
        var send = runtimeService.sendOutbound(TENANT, "jmsLoanOutbound", null,
                Map.of("loanId", loanId, "approvedBy", "olivia", "amount", 7000.0),
                null, "test");
        assertThat(send.status()).isEqualTo("SENT");

        awaitAuditReceived(loanId, 1);
        runAsyncJobs();
        var instances = processRuntime.createProcessInstanceQuery()
                .processDefinitionKey("loanEventProcess")
                .variableValueEquals("loanId", loanId).list();
        assertThat(instances).hasSize(1);

        // Latest-version lifecycle: redeploy inbound (v2), send again, the
        // message must be received exactly once (old listener stopped).
        ChannelDefinition inboundV2 = channelService.deploy(TENANT,
                channel("jmsLoanInbound", "inbound", queue));
        assertThat(inboundV2.engineStatus()).isEqualTo("DEPLOYED");
        assertThat(inboundV2.version()).isGreaterThan(inbound.version());

        String loanId2 = "L-JMS2-" + UUID.randomUUID();
        var send2 = runtimeService.sendOutbound(TENANT, "jmsLoanOutbound", null,
                Map.of("loanId", loanId2, "approvedBy", "olivia", "amount", 8000.0),
                null, "test");
        assertThat(send2.status()).isEqualTo("SENT");
        awaitAuditReceived(loanId2, 1);
        Thread.sleep(1500);
        assertThat(receivedCount(loanId2)).isEqualTo(1);
    }

    private long receivedCount(String loanId) {
        return runtimeService.auditList(TENANT, "loanApproved").stream()
                .filter(a -> "RECEIVED".equals(a.status()))
                .filter(a -> "broker".equals(a.source()))
                .filter(a -> a.payloadJson() != null && a.payloadJson().contains(loanId))
                .count();
    }

    private void awaitAuditReceived(String loanId, long expected) throws Exception {
        long deadline = System.currentTimeMillis() + 30_000;
        while (System.currentTimeMillis() < deadline) {
            if (receivedCount(loanId) >= expected) {
                return;
            }
            Thread.sleep(250);
        }
        throw new AssertionError("No broker RECEIVED audit for loanId " + loanId
                + " within 30s; audit=" + runtimeService.auditList(TENANT, "loanApproved"));
    }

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
