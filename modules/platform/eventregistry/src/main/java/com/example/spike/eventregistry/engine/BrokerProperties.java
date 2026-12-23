package com.example.spike.eventregistry.engine;

import com.example.spike.eventregistry.domain.ChannelTypes;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Server-side broker connection configuration (EVT-03), following the
 * Enterprise pattern: connection/credentials live in server configuration,
 * never in the channel model. Each broker is disabled by default; when
 * disabled its channels stay CONFIG_ONLY and the app starts without a
 * broker. Passwords are secret:// references resolved at bean creation.
 *
 * <pre>
 * spike.eventregistry.kafka.enabled=true
 * spike.eventregistry.kafka.bootstrap-servers=localhost:9092
 * spike.eventregistry.rabbit.enabled=true
 * spike.eventregistry.rabbit.host=localhost
 * spike.eventregistry.jms.enabled=true
 * spike.eventregistry.jms.broker-url=tcp://localhost:61616
 * spike.eventregistry.aws.enabled=true        (SQS/SNS, EVT-06)
 * spike.eventregistry.aws.region=eu-west-1
 * spike.eventregistry.aws.endpoint=http://localhost:4566  (LocalStack)
 * spike.eventregistry.email.enabled=true      (IMAP/SMTP, EVT-06)
 * spike.eventregistry.camel.enabled=true      (File/SQL, EVT-07)
 * </pre>
 */
@Component
@ConfigurationProperties(prefix = "spike.eventregistry")
public class BrokerProperties {

    public static class Kafka {
        private boolean enabled;
        private String bootstrapServers = "localhost:9092";
        private String securityProtocol;
        private String saslMechanism;
        private String username;
        private String passwordSecret;

        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean enabled) { this.enabled = enabled; }
        public String getBootstrapServers() { return bootstrapServers; }
        public void setBootstrapServers(String bootstrapServers) {
            this.bootstrapServers = bootstrapServers;
        }
        public String getSecurityProtocol() { return securityProtocol; }
        public void setSecurityProtocol(String securityProtocol) {
            this.securityProtocol = securityProtocol;
        }
        public String getSaslMechanism() { return saslMechanism; }
        public void setSaslMechanism(String saslMechanism) { this.saslMechanism = saslMechanism; }
        public String getUsername() { return username; }
        public void setUsername(String username) { this.username = username; }
        public String getPasswordSecret() { return passwordSecret; }
        public void setPasswordSecret(String passwordSecret) {
            this.passwordSecret = passwordSecret;
        }
    }

    public static class Rabbit {
        private boolean enabled;
        private String host = "localhost";
        private int port = 5672;
        private String username = "guest";
        private String passwordSecret;
        private String virtualHost = "/";
        private boolean ssl;

        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean enabled) { this.enabled = enabled; }
        public String getHost() { return host; }
        public void setHost(String host) { this.host = host; }
        public int getPort() { return port; }
        public void setPort(int port) { this.port = port; }
        public String getUsername() { return username; }
        public void setUsername(String username) { this.username = username; }
        public String getPasswordSecret() { return passwordSecret; }
        public void setPasswordSecret(String passwordSecret) {
            this.passwordSecret = passwordSecret;
        }
        public String getVirtualHost() { return virtualHost; }
        public void setVirtualHost(String virtualHost) { this.virtualHost = virtualHost; }
        public boolean isSsl() { return ssl; }
        public void setSsl(boolean ssl) { this.ssl = ssl; }
    }

    public static class Jms {
        private boolean enabled;
        private String brokerUrl = "tcp://localhost:61616";
        private String username;
        private String passwordSecret;
        private boolean pubSubDomain;

        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean enabled) { this.enabled = enabled; }
        public String getBrokerUrl() { return brokerUrl; }
        public void setBrokerUrl(String brokerUrl) { this.brokerUrl = brokerUrl; }
        public String getUsername() { return username; }
        public void setUsername(String username) { this.username = username; }
        public String getPasswordSecret() { return passwordSecret; }
        public void setPasswordSecret(String passwordSecret) {
            this.passwordSecret = passwordSecret;
        }
        public boolean isPubSubDomain() { return pubSubDomain; }
        public void setPubSubDomain(boolean pubSubDomain) { this.pubSubDomain = pubSubDomain; }
    }

    /** AWS SQS/SNS (EVT-06). Credentials come from the channel's
     *  credentialsSecretRef (secret://) or the default AWS chain (IAM role). */
    public static class Aws {
        private boolean enabled;
        private String region = "us-east-1";
        private String endpoint;

        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean enabled) { this.enabled = enabled; }
        public String getRegion() { return region; }
        public void setRegion(String region) { this.region = region; }
        public String getEndpoint() { return endpoint; }
        public void setEndpoint(String endpoint) { this.endpoint = endpoint; }
    }

    /** Email IMAP inbound / SMTP outbound (EVT-06). */
    public static class Email {
        private boolean enabled;

        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean enabled) { this.enabled = enabled; }
    }

    /** Apache Camel File/SQL subset (EVT-07); FTP/Azure stay config-only. */
    public static class Camel {
        private boolean enabled;

        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean enabled) { this.enabled = enabled; }
    }

    private Kafka kafka = new Kafka();
    private Rabbit rabbit = new Rabbit();
    private Jms jms = new Jms();
    private Aws aws = new Aws();
    private Email email = new Email();
    private Camel camel = new Camel();

    public Kafka getKafka() { return kafka; }
    public void setKafka(Kafka kafka) { this.kafka = kafka; }
    public Rabbit getRabbit() { return rabbit; }
    public void setRabbit(Rabbit rabbit) { this.rabbit = rabbit; }
    public Jms getJms() { return jms; }
    public void setJms(Jms jms) { this.jms = jms; }
    public Aws getAws() { return aws; }
    public void setAws(Aws aws) { this.aws = aws; }
    public Email getEmail() { return email; }
    public void setEmail(Email email) { this.email = email; }
    public Camel getCamel() { return camel; }
    public void setCamel(Camel camel) { this.camel = camel; }

    /** Whether the live adapter for this channel type is enabled server-side. */
    public boolean isEnabled(String channelType) {
        return switch (channelType == null ? "" : channelType) {
            case ChannelTypes.KAFKA -> kafka.isEnabled();
            case ChannelTypes.RABBITMQ -> rabbit.isEnabled();
            case ChannelTypes.JMS -> jms.isEnabled();
            case ChannelTypes.SQS, ChannelTypes.SNS -> aws.isEnabled();
            case ChannelTypes.EMAIL -> email.isEnabled();
            case ChannelTypes.CAMEL -> camel.isEnabled();
            default -> false;
        };
    }

    /** Property name that enables this broker, for honest BLOCKED messages. */
    public String enableProperty(String channelType) {
        return switch (channelType == null ? "" : channelType) {
            case ChannelTypes.KAFKA -> "spike.eventregistry.kafka.enabled";
            case ChannelTypes.RABBITMQ -> "spike.eventregistry.rabbit.enabled";
            case ChannelTypes.JMS -> "spike.eventregistry.jms.enabled";
            case ChannelTypes.SQS, ChannelTypes.SNS -> "spike.eventregistry.aws.enabled";
            case ChannelTypes.EMAIL -> "spike.eventregistry.email.enabled";
            case ChannelTypes.CAMEL -> "spike.eventregistry.camel.enabled";
            default -> "spike.eventregistry.<broker>.enabled";
        };
    }
}
