package com.example.spike.eventregistry.engine;

import java.util.HashMap;
import java.util.Map;

import com.example.spike.eventregistry.application.EventSecretResolver;
import com.example.spike.secrets.api.SecretContext;
import jakarta.jms.ConnectionFactory;
import org.apache.activemq.artemis.jms.client.ActiveMQConnectionFactory;
import org.apache.kafka.clients.CommonClientConfigs;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.config.SaslConfigs;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.listener.RabbitListenerEndpointRegistry;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jms.config.DefaultJmsListenerContainerFactory;
import org.springframework.jms.config.JmsListenerEndpointRegistry;
import org.springframework.jms.core.JmsTemplate;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.core.ProducerFactory;
import org.springframework.kafka.listener.ContainerProperties;

/**
 * Live broker beans for EVT-03. The OSS Event Registry Spring processors
 * (KafkaChannelDefinitionProcessor / RabbitChannelDefinitionProcessor /
 * JmsChannelModelProcessor) are created by Flowable's auto-configuration
 * only when the matching operations bean exists, and the engine collects
 * ChannelModelProcessor beans at startup. So creating these beans only
 * when a broker is enabled is the whole switch: disabled means no
 * processor, channels stay CONFIG_ONLY and the app starts broker-free.
 * Connection details come from {@link BrokerProperties} (server-side),
 * passwords only via secret:// references.
 */
@Configuration(proxyBeanMethods = false)
public class BrokerConfiguration {

    private static final Logger LOG = LoggerFactory.getLogger(BrokerConfiguration.class);
    private static final int CONNECTION_TIMEOUT_MS = 5000;

    // ---------------------------------------------------------------- Kafka

    @Bean
    @ConditionalOnProperty(prefix = "spike.eventregistry.kafka", name = "enabled",
            havingValue = "true")
    @ConditionalOnMissingBean(ProducerFactory.class)
    ProducerFactory<Object, Object> kafkaProducerFactory(BrokerProperties properties,
                                                         EventSecretResolver secrets) {
        Map<String, Object> config = kafkaCommonConfig(properties, secrets);
        config.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        config.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        config.put(ProducerConfig.ACKS_CONFIG, "all");
        return new DefaultKafkaProducerFactory<>(config);
    }

    @Bean
    @ConditionalOnProperty(prefix = "spike.eventregistry.kafka", name = "enabled",
            havingValue = "true")
    @ConditionalOnMissingBean(ConsumerFactory.class)
    ConsumerFactory<Object, Object> kafkaConsumerFactory(BrokerProperties properties,
                                                         EventSecretResolver secrets) {
        Map<String, Object> config = kafkaCommonConfig(properties, secrets);
        config.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        config.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        config.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        config.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false);
        return new DefaultKafkaConsumerFactory<>(config);
    }

    @Bean
    @ConditionalOnProperty(prefix = "spike.eventregistry.kafka", name = "enabled",
            havingValue = "true")
    @ConditionalOnMissingBean(KafkaTemplate.class)
    KafkaTemplate<Object, Object> kafkaTemplate(ProducerFactory<Object, Object> producerFactory) {
        return new KafkaTemplate<>(producerFactory);
    }

    @Bean
    @ConditionalOnProperty(prefix = "spike.eventregistry.kafka", name = "enabled",
            havingValue = "true")
    @ConditionalOnMissingBean(KafkaAdmin.class)
    KafkaAdmin kafkaAdmin(BrokerProperties properties, EventSecretResolver secrets) {
        Map<String, Object> config = kafkaCommonConfig(properties, secrets);
        config.put(AdminClientConfig.REQUEST_TIMEOUT_MS_CONFIG, CONNECTION_TIMEOUT_MS);
        KafkaAdmin admin = new KafkaAdmin(config);
        // Broker may start after the app; listener containers retry on their own.
        admin.setFatalIfBrokerNotAvailable(false);
        admin.setAutoCreate(false);
        return admin;
    }

    @Bean(name = "kafkaListenerContainerFactory")
    @ConditionalOnProperty(prefix = "spike.eventregistry.kafka", name = "enabled",
            havingValue = "true")
    @ConditionalOnMissingBean(name = "kafkaListenerContainerFactory")
    ConcurrentKafkaListenerContainerFactory<Object, Object> kafkaListenerContainerFactory(
            ConsumerFactory<Object, Object> consumerFactory) {
        var factory = new ConcurrentKafkaListenerContainerFactory<Object, Object>();
        factory.setConsumerFactory(consumerFactory);
        // Flowable's listener adapter acknowledges after the pipeline ran.
        factory.getContainerProperties().setAckMode(ContainerProperties.AckMode.MANUAL);
        // No custom error handler: Flowable's retry-topic support decorates
        // this factory and installs its own handler when retry is configured.
        return factory;
    }

    @Bean
    @ConditionalOnProperty(prefix = "spike.eventregistry.kafka", name = "enabled",
            havingValue = "true")
    @ConditionalOnMissingBean(KafkaListenerEndpointRegistry.class)
    KafkaListenerEndpointRegistry kafkaListenerEndpointRegistry() {
        return new KafkaListenerEndpointRegistry();
    }

    static Map<String, Object> kafkaCommonConfig(BrokerProperties properties,
                                                 EventSecretResolver secrets) {
        BrokerProperties.Kafka kafka = properties.getKafka();
        Map<String, Object> config = new HashMap<>();
        config.put(CommonClientConfigs.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers());
        config.put(CommonClientConfigs.REQUEST_TIMEOUT_MS_CONFIG, CONNECTION_TIMEOUT_MS);
        config.put(CommonClientConfigs.DEFAULT_API_TIMEOUT_MS_CONFIG, CONNECTION_TIMEOUT_MS);
        if (kafka.getSecurityProtocol() != null && !kafka.getSecurityProtocol().isBlank()) {
            config.put(CommonClientConfigs.SECURITY_PROTOCOL_CONFIG, kafka.getSecurityProtocol());
        }
        if (kafka.getSaslMechanism() != null && !kafka.getSaslMechanism().isBlank()) {
            config.put(SaslConfigs.SASL_MECHANISM, kafka.getSaslMechanism());
            String password = secrets.resolve(operatorContext(
                    kafkaDestination(kafka.getBootstrapServers())),
                    kafka.getPasswordSecret());
            if (password != null && kafka.getUsername() != null) {
                // Login module follows the mechanism: PLAIN vs SCRAM (MSK).
                config.put(SaslConfigs.SASL_JAAS_CONFIG, KafkaSaslJaas.jaasConfig(
                        kafka.getSaslMechanism(), kafka.getUsername(), password));
            }
        }
        return config;
    }

    /** Broker passwords are operator config, never tenant-authored. */
    private static SecretContext operatorContext(
            SecretContext.Destination destination) {
        return SecretContext.operator(SecretContext.Purpose.OPERATOR,
                destination);
    }

    private static SecretContext.Destination kafkaDestination(
            String bootstrapServers) {
        if (bootstrapServers == null || bootstrapServers.isBlank()) {
            return null;
        }
        String first = bootstrapServers.split(",")[0].trim();
        return SecretContext.Destination.fromUrl("kafka://" + first);
    }

    // --------------------------------------------------------------- Rabbit

    @Bean
    @ConditionalOnProperty(prefix = "spike.eventregistry.rabbit", name = "enabled",
            havingValue = "true")
    @ConditionalOnMissingBean(CachingConnectionFactory.class)
    CachingConnectionFactory rabbitConnectionFactory(BrokerProperties properties,
                                                     EventSecretResolver secrets) {
        BrokerProperties.Rabbit rabbit = properties.getRabbit();
        CachingConnectionFactory factory =
                new CachingConnectionFactory(rabbit.getHost(), rabbit.getPort());
        factory.setUsername(rabbit.getUsername());
        String password = secrets.resolve(operatorContext(
                SecretContext.Destination.of(
                        rabbit.isSsl() ? "amqps" : "amqp",
                        rabbit.getHost(), rabbit.getPort())),
                rabbit.getPasswordSecret());
        // RabbitMQ local default only when the default guest user is used;
        // real deployments set password-secret (secret://...).
        factory.setPassword(password == null && "guest".equals(rabbit.getUsername())
                ? "guest" : password);
        factory.setVirtualHost(rabbit.getVirtualHost());
        factory.setConnectionTimeout(CONNECTION_TIMEOUT_MS);
        factory.setPublisherConfirmType(CachingConnectionFactory.ConfirmType.CORRELATED);
        factory.setPublisherReturns(true);
        if (rabbit.isSsl()) {
            try {
                factory.getRabbitConnectionFactory().useSslProtocol();
            } catch (Exception e) {
                throw new IllegalStateException("RabbitMQ SSL setup failed", e);
            }
        }
        return factory;
    }

    @Bean
    @ConditionalOnProperty(prefix = "spike.eventregistry.rabbit", name = "enabled",
            havingValue = "true")
    @ConditionalOnMissingBean(RabbitTemplate.class)
    RabbitTemplate rabbitTemplate(CachingConnectionFactory connectionFactory) {
        RabbitTemplate template = new RabbitTemplate(connectionFactory);
        template.setMandatory(true);
        template.setConfirmCallback((correlation, ack, cause) -> {
            if (!ack) {
                LOG.warn("RabbitMQ publisher confirm NACK: {}", cause);
            }
        });
        template.setReturnsCallback(returned ->
                LOG.warn("RabbitMQ message returned unroutable: exchange={} routingKey={} "
                                + "replyText={}", returned.getExchange(),
                        returned.getRoutingKey(), returned.getReplyText()));
        return template;
    }

    @Bean
    @ConditionalOnProperty(prefix = "spike.eventregistry.rabbit", name = "enabled",
            havingValue = "true")
    @ConditionalOnMissingBean(RabbitAdmin.class)
    RabbitAdmin rabbitAdmin(CachingConnectionFactory connectionFactory) {
        return new RabbitAdmin(connectionFactory);
    }

    @Bean(name = "rabbitListenerContainerFactory")
    @ConditionalOnProperty(prefix = "spike.eventregistry.rabbit", name = "enabled",
            havingValue = "true")
    @ConditionalOnMissingBean(name = "rabbitListenerContainerFactory")
    SimpleRabbitListenerContainerFactory rabbitListenerContainerFactory(
            CachingConnectionFactory connectionFactory) {
        SimpleRabbitListenerContainerFactory factory =
                new SimpleRabbitListenerContainerFactory();
        factory.setConnectionFactory(connectionFactory);
        factory.setErrorHandler(error ->
                LOG.warn("RabbitMQ channel listener error: {}", error.getMessage()));
        return factory;
    }

    @Bean
    @ConditionalOnProperty(prefix = "spike.eventregistry.rabbit", name = "enabled",
            havingValue = "true")
    @ConditionalOnMissingBean(RabbitListenerEndpointRegistry.class)
    RabbitListenerEndpointRegistry rabbitListenerEndpointRegistry() {
        return new RabbitListenerEndpointRegistry();
    }

    // ------------------------------------------------------------------ JMS

    @Bean
    @ConditionalOnProperty(prefix = "spike.eventregistry.jms", name = "enabled",
            havingValue = "true")
    @ConditionalOnMissingBean(ConnectionFactory.class)
    ConnectionFactory jmsConnectionFactory(BrokerProperties properties,
                                           EventSecretResolver secrets) {
        BrokerProperties.Jms jms = properties.getJms();
        ActiveMQConnectionFactory factory = new ActiveMQConnectionFactory(jms.getBrokerUrl());
        if (jms.getUsername() != null && !jms.getUsername().isBlank()) {
            factory.setUser(jms.getUsername());
            String password = secrets.resolve(operatorContext(
                        SecretContext.Destination.fromUrl(
                                jms.getBrokerUrl())),
                        jms.getPasswordSecret());
            if (password != null) {
                factory.setPassword(password);
            }
        }
        return factory;
    }

    @Bean
    @ConditionalOnProperty(prefix = "spike.eventregistry.jms", name = "enabled",
            havingValue = "true")
    @ConditionalOnMissingBean(JmsTemplate.class)
    JmsTemplate jmsTemplate(ConnectionFactory connectionFactory, BrokerProperties properties) {
        JmsTemplate template = new JmsTemplate(connectionFactory);
        template.setPubSubDomain(properties.getJms().isPubSubDomain());
        return template;
    }

    @Bean(name = "jmsListenerContainerFactory")
    @ConditionalOnProperty(prefix = "spike.eventregistry.jms", name = "enabled",
            havingValue = "true")
    @ConditionalOnMissingBean(name = "jmsListenerContainerFactory")
    DefaultJmsListenerContainerFactory jmsListenerContainerFactory(
            ConnectionFactory connectionFactory, BrokerProperties properties) {
        DefaultJmsListenerContainerFactory factory = new DefaultJmsListenerContainerFactory();
        factory.setConnectionFactory(connectionFactory);
        factory.setPubSubDomain(properties.getJms().isPubSubDomain());
        // Durable only matters for topic subscriptions named in the channel model.
        factory.setSubscriptionDurable(properties.getJms().isPubSubDomain());
        factory.setErrorHandler(error ->
                LOG.warn("JMS channel listener error: {}", error.getMessage()));
        return factory;
    }

    @Bean
    @ConditionalOnProperty(prefix = "spike.eventregistry.jms", name = "enabled",
            havingValue = "true")
    @ConditionalOnMissingBean(JmsListenerEndpointRegistry.class)
    JmsListenerEndpointRegistry jmsListenerEndpointRegistry() {
        return new JmsListenerEndpointRegistry();
    }
}
