package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import com.example.spike.design.api.DesignException;
import com.example.spike.design.application.SequenceService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import tools.jackson.databind.ObjectMapper;

/**
 * Sequence depth: period reset + timezone, generic scope dimension,
 * format tokens, suffix/min/descending parity, fail-closed
 * validation, concurrency and tenant isolation.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:sequence-depth;DB_CLOSE_DELAY=-1"})
class SequenceDepthTest {

    @Autowired private SequenceService sequences;
    private final ObjectMapper mapper = new ObjectMapper();

    @AfterEach
    void resetClock() {
        sequences.setClock(Clock.systemUTC());
    }

    private void create(String tenant, String json) throws Exception {
        sequences.create(tenant, mapper.readTree(json));
    }

    private void clockAt(String instant) {
        sequences.setClock(Clock.fixed(Instant.parse(instant),
                ZoneOffset.UTC));
    }

    @Test
    void yearlyResetScopeAndFormatTokens() throws Exception {
        String key = "invoice" + System.nanoTime();
        create("seq-tenant", "{\"key\":\"" + key + "\",\"start\":1,"
                + "\"resetPeriod\":\"YEAR\","
                + "\"resetTimezone\":\"Asia/Ho_Chi_Minh\","
                + "\"scopeMode\":\"REQUIRED\","
                + "\"format\":{\"pattern\":\"HD-{yyyy}-{scope}-{seq:4}\"}}");
        // 2026-12-31 17:30 UTC = 2027-01-01 00:30 in Ho Chi Minh.
        clockAt("2026-12-31T17:30:00Z");
        assertThat(sequences.next("seq-tenant", key, "HN")
                .formattedValue()).isEqualTo("HD-2027-HN-0001");
        assertThat(sequences.next("seq-tenant", key, "HN")
                .formattedValue()).isEqualTo("HD-2027-HN-0002");
        // Another scope counts independently.
        assertThat(sequences.next("seq-tenant", key, "SG")
                .formattedValue()).isEqualTo("HD-2027-SG-0001");
        // Previous year is its own period counter.
        clockAt("2026-06-01T00:00:00Z");
        var previous = sequences.next("seq-tenant", key, "HN");
        assertThat(previous.formattedValue())
                .isEqualTo("HD-2026-HN-0001");
        assertThat(previous.periodKey()).isEqualTo("2026");
        // Missing scope fails closed.
        assertThatThrownBy(() -> sequences.next("seq-tenant", key))
                .isInstanceOf(DesignException.class)
                .hasMessageContaining("requires a scope");
        // Counters visible for Hub monitoring.
        assertThat(sequences.counters("seq-tenant", key)).hasSize(3);
    }

    @Test
    void monthlyResetValidationAndUnknownTokenFailClosed()
            throws Exception {
        String key = "bad" + System.nanoTime();
        // Monthly reset without {MM} would repeat formatted values.
        assertThatThrownBy(() -> create("seq-tenant",
                "{\"key\":\"" + key + "\",\"resetPeriod\":\"MONTH\","
                        + "\"format\":{\"pattern\":\"HD-{yyyy}-{seq}\"}}"))
                .isInstanceOf(DesignException.class)
                .hasMessageContaining("{MM}");
        assertThatThrownBy(() -> create("seq-tenant",
                "{\"key\":\"" + key + "\","
                        + "\"format\":{\"pattern\":\"HD-{branch}-{seq}\"}}"))
                .isInstanceOf(DesignException.class)
                .hasMessageContaining("Unknown format token");
        assertThatThrownBy(() -> create("seq-tenant",
                "{\"key\":\"" + key + "\","
                        + "\"format\":{\"pattern\":\"HD-{yyyy}\"}}"))
                .isInstanceOf(DesignException.class)
                .hasMessageContaining("exactly one {seq}");
        assertThatThrownBy(() -> create("seq-tenant",
                "{\"key\":\"" + key + "\",\"resetTimezone\":\"Mars/Olympus\"}"))
                .isInstanceOf(DesignException.class)
                .hasMessageContaining("timezone");
    }

    @Test
    void descendingWithoutMinFailsClosed() {
        String key = "downbad" + System.nanoTime();
        assertThatThrownBy(() -> create("seq-tenant",
                "{\"key\":\"" + key + "\",\"start\":10,"
                        + "\"increment\":-1}"))
                .isInstanceOf(DesignException.class)
                .hasMessageContaining("min");
    }

    @Test
    void suffixMinDescendingAndCycleToBound() throws Exception {
        String key = "down" + System.nanoTime();
        create("seq-tenant", "{\"key\":\"" + key + "\",\"start\":3,"
                + "\"increment\":-1,\"min\":1,\"max\":3,\"cycle\":true,"
                + "\"format\":{\"prefix\":\"N-\",\"digits\":2,"
                + "\"suffix\":\"-X\"}}");
        assertThat(sequences.next("seq-tenant", key).formattedValue())
                .isEqualTo("N-03-X");
        assertThat(sequences.next("seq-tenant", key).formattedValue())
                .isEqualTo("N-02-X");
        assertThat(sequences.next("seq-tenant", key).formattedValue())
                .isEqualTo("N-01-X");
        // Cycle wraps back to max for descending sequences.
        assertThat(sequences.next("seq-tenant", key).formattedValue())
                .isEqualTo("N-03-X");
    }

    @Test
    void legacyDefinitionKeepsCountingAndScopeRejected()
            throws Exception {
        String key = "legacy" + System.nanoTime();
        create("seq-tenant", "{\"key\":\"" + key + "\",\"start\":10,"
                + "\"format\":{\"prefix\":\"Case-\",\"digits\":4}}");
        assertThat(sequences.next("seq-tenant", key).formattedValue())
                .isEqualTo("Case-0010");
        assertThat(sequences.next("seq-tenant", key).formattedValue())
                .isEqualTo("Case-0011");
        assertThatThrownBy(
                () -> sequences.next("seq-tenant", key, "HN"))
                .isInstanceOf(DesignException.class)
                .hasMessageContaining("does not accept a scope");
        // Tenant isolation: another tenant has no such sequence.
        assertThatThrownBy(() -> sequences.next("other-tenant", key))
                .isInstanceOf(DesignException.class);
    }

    @Test
    void concurrentAllocationNeverDuplicates() throws Exception {
        String key = "race" + System.nanoTime();
        create("seq-tenant", "{\"key\":\"" + key + "\",\"start\":1,"
                + "\"scopeMode\":\"OPTIONAL\","
                + "\"format\":{\"pattern\":\"R-{scope}-{seq:5}\"}}");
        int threads = 8;
        int perThread = 25;
        try (var pool = Executors.newFixedThreadPool(threads)) {
            java.util.List<Future<java.util.List<String>>> futures =
                    new java.util.ArrayList<>();
            for (int t = 0; t < threads; t++) {
                Callable<java.util.List<String>> task = () -> {
                    java.util.List<String> out =
                            new java.util.ArrayList<>();
                    for (int i = 0; i < perThread; i++) {
                        out.add(sequences
                                .next("seq-tenant", key, "HN")
                                .formattedValue());
                    }
                    return out;
                };
                futures.add(pool.submit(task));
            }
            Set<String> all = new HashSet<>();
            for (var future : futures) {
                all.addAll(future.get());
            }
            assertThat(all).hasSize(threads * perThread);
        }
    }
}
