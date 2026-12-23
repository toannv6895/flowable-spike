package com.example.spike.eventregistry.engine;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import com.example.spike.eventregistry.application.EventSecretResolver;
import com.example.spike.eventregistry.domain.ChannelDefinition;
import com.example.spike.eventregistry.domain.ChannelTypes;
import jakarta.jms.Connection;
import jakarta.jms.ConnectionFactory;
import org.apache.kafka.clients.admin.AdminClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * Real broker connection tests (EVT-03): Kafka AdminClient describeCluster,
 * RabbitMQ connection open, JMS connection start. Short timeouts so the
 * request never hangs; disabled brokers report BLOCKED with the property
 * that enables them instead of a fake OK.
 */
@Component
public class BrokerConnectionTester {

    private static final Logger LOG = LoggerFactory.getLogger(BrokerConnectionTester.class);
    private static final long TIMEOUT_SECONDS = 5;

    private final BrokerProperties properties;
    private final EventSecretResolver secrets;
    private final ObjectProvider<CachingConnectionFactory> rabbitConnectionFactory;
    private final ObjectProvider<ConnectionFactory> jmsConnectionFactory;

    public BrokerConnectionTester(BrokerProperties properties,
                                  EventSecretResolver secrets,
                                  ObjectProvider<CachingConnectionFactory> rabbitConnectionFactory,
                                  ObjectProvider<ConnectionFactory> jmsConnectionFactory) {
        this.properties = properties;
        this.secrets = secrets;
        this.rabbitConnectionFactory = rabbitConnectionFactory;
        this.jmsConnectionFactory = jmsConnectionFactory;
    }

    public Map<String, Object> test(ChannelDefinition channel) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("channelKey", channel.key());
        result.put("type", channel.type());
        result.put("direction", channel.direction());
        result.put("engineStatus", channel.engineStatus());
        if (!properties.isEnabled(channel.type())) {
            result.put("status", "BLOCKED");
            result.put("detail", "Broker " + channel.type() + " is disabled server-side; set "
                    + properties.enableProperty(channel.type())
                    + "=true and restart to deploy a live listener/producer. "
                    + "Definition and generated .channel JSON are stored (CONFIG_ONLY).");
            return result;
        }
        try {
            String detail = switch (channel.type()) {
                case ChannelTypes.KAFKA -> testKafka();
                case ChannelTypes.RABBITMQ -> testRabbit();
                case ChannelTypes.JMS -> testJms();
                default -> throw new IllegalStateException("Not a broker channel");
            };
            result.put("status", "OK");
            result.put("detail", detail);
        } catch (Exception e) {
            LOG.info("Broker test-connection failed for {}: {}", channel.key(), e.getMessage());
            result.put("status", "FAILED");
            result.put("detail", "Connection test failed: " + rootMessage(e));
        }
        return result;
    }

    private String testKafka() throws Exception {
        Map<String, Object> config = BrokerConfiguration.kafkaCommonConfig(properties, secrets);
        try (AdminClient admin = AdminClient.create(config)) {
            var cluster = admin.describeCluster();
            String clusterId = cluster.clusterId().get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
            int nodes = cluster.nodes().get(TIMEOUT_SECONDS, TimeUnit.SECONDS).size();
            return "Kafka cluster " + clusterId + " reachable at "
                    + properties.getKafka().getBootstrapServers() + " (" + nodes + " node(s))";
        }
    }

    private String testRabbit() {
        CachingConnectionFactory factory = rabbitConnectionFactory.getIfAvailable();
        if (factory == null) {
            throw new IllegalStateException("RabbitMQ connection factory bean is missing");
        }
        try (var connection = factory.createConnection()) {
            return "RabbitMQ connection open to " + properties.getRabbit().getHost()
                    + ":" + properties.getRabbit().getPort()
                    + " vhost " + properties.getRabbit().getVirtualHost();
        }
    }

    private String testJms() throws Exception {
        ConnectionFactory factory = jmsConnectionFactory.getIfAvailable();
        if (factory == null) {
            throw new IllegalStateException("JMS connection factory bean is missing");
        }
        try (Connection connection = factory.createConnection()) {
            connection.start();
            return "JMS connection open to " + properties.getJms().getBrokerUrl();
        }
    }

    private String rootMessage(Throwable error) {
        Throwable current = error;
        while (current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        String message = current.getMessage();
        return message == null || message.isBlank()
                ? current.getClass().getSimpleName() : message;
    }
}
