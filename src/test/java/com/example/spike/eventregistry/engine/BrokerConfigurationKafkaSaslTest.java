package com.example.spike.eventregistry.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;

import com.example.spike.eventregistry.application.EventSecretResolver;
import org.apache.kafka.common.config.SaslConfigs;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

/**
 * EVT-03 Kafka SASL JAAS construction (no broker needed): the login module
 * must follow the mechanism — PlainLoginModule for PLAIN, ScramLoginModule
 * for SCRAM-SHA-256/512 (Amazon MSK) — credentials are escaped for the
 * quoted JAAS options, and an unsupported mechanism fails fast instead of
 * generating a JAAS entry that can never authenticate.
 */
class BrokerConfigurationKafkaSaslTest {

    private Map<String, Object> config(String mechanism, String username,
                                       String password) {
        BrokerProperties properties = new BrokerProperties();
        properties.getKafka().setBootstrapServers("broker.example:9096");
        properties.getKafka().setSecurityProtocol("SASL_SSL");
        properties.getKafka().setSaslMechanism(mechanism);
        properties.getKafka().setUsername(username);
        properties.getKafka().setPasswordSecret("secret://kafka-password");
        MockEnvironment environment = new MockEnvironment();
        if (password != null) {
            environment.setProperty("spike.eventregistry.secrets.kafka-password", password);
        }
        return BrokerConfiguration.kafkaCommonConfig(
                properties, new EventSecretResolver(environment));
    }

    @Test
    void plainMechanismUsesPlainLoginModule() {
        Map<String, Object> config = config("PLAIN", "app-user", "s3cret-value");
        assertThat(config.get(SaslConfigs.SASL_MECHANISM)).isEqualTo("PLAIN");
        assertThat(config.get(SaslConfigs.SASL_JAAS_CONFIG)).isEqualTo(
                "org.apache.kafka.common.security.plain.PlainLoginModule required "
                        + "username=\"app-user\" password=\"s3cret-value\";");
    }

    @Test
    void scramMechanismsUseScramLoginModule() {
        for (String mechanism : new String[] {"SCRAM-SHA-512", "SCRAM-SHA-256"}) {
            Map<String, Object> config = config(mechanism, "msk-user", "s3cret-value");
            assertThat(config.get(SaslConfigs.SASL_MECHANISM)).isEqualTo(mechanism);
            assertThat(config.get(SaslConfigs.SASL_JAAS_CONFIG)).isEqualTo(
                    "org.apache.kafka.common.security.scram.ScramLoginModule required "
                            + "username=\"msk-user\" password=\"s3cret-value\";");
        }
    }

    @Test
    void credentialsWithSpecialCharactersAreEscaped() {
        Map<String, Object> config =
                config("SCRAM-SHA-512", "us\"er", "p\"a\\ss\"word\\");
        assertThat(config.get(SaslConfigs.SASL_JAAS_CONFIG)).isEqualTo(
                "org.apache.kafka.common.security.scram.ScramLoginModule required "
                        + "username=\"us\\\"er\" password=\"p\\\"a\\\\ss\\\"word\\\\\";");
    }

    @Test
    void unsupportedMechanismFailsFastWithoutLeakingPassword() {
        assertThatThrownBy(() -> config("OAUTHBEARER", "app-user", "s3cret-value"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("OAUTHBEARER")
                .hasMessageNotContaining("s3cret-value");
    }

    @Test
    void noCredentialsMeansNoJaasEntry() {
        Map<String, Object> config = config("SCRAM-SHA-512", null, null);
        assertThat(config.get(SaslConfigs.SASL_MECHANISM)).isEqualTo("SCRAM-SHA-512");
        assertThat(config).doesNotContainKey(SaslConfigs.SASL_JAAS_CONFIG);
    }

    @Test
    void noMechanismMeansNoSaslEntries() {
        Map<String, Object> config = config(null, "app-user", "s3cret-value");
        assertThat(config).doesNotContainKeys(
                SaslConfigs.SASL_MECHANISM, SaslConfigs.SASL_JAAS_CONFIG);
    }
}
