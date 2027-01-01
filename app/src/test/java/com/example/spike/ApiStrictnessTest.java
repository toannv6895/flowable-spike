package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.jackson.autoconfigure.JacksonProperties;
import org.springframework.mock.env.MockEnvironment;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;

/**
 * T5 seeded regression L40: unknown fields on typed DTOs are
 * rejected, and the application.properties switch binds to Boot's
 * JacksonProperties (property name verified against Boot 4.0.10
 * configuration metadata, not assumed).
 */
class ApiStrictnessTest {

    record TypedBody(String name) {
    }

    @Test
    void failOnUnknownPropertyBinds() {
        MockEnvironment env = new MockEnvironment();
        env.setProperty(
                "spring.jackson.deserialization.fail-on-unknown-properties",
                "true");
        JacksonProperties props = Binder.get(env)
                .bind("spring.jackson", JacksonProperties.class)
                .orElseThrow(() -> new IllegalStateException("no bind"));
        assertThat(props.getDeserialization())
                .containsEntry(
                        DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES,
                        true);
    }

    @Test
    void unknownFieldIsRejectedNotDropped() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        mapper = mapper.rebuild()
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .build();
        ObjectMapper strict = mapper;
        assertThat(strict.readValue("{\"name\":\"a\"}", TypedBody.class)
                .name()).isEqualTo("a");
        assertThatThrownBy(() -> strict.readValue(
                "{\"name\":\"a\",\"surprise\":1}", TypedBody.class))
                .hasMessageContaining("surprise");
    }
}
