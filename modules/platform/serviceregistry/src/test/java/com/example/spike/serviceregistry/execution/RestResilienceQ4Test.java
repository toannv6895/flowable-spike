package com.example.spike.serviceregistry.execution;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;

import com.example.spike.serviceregistry.api.ErrorCodes;
import com.example.spike.serviceregistry.api.ServiceDefinition;
import com.example.spike.serviceregistry.api.ServiceRegistryException;
import org.junit.jupiter.api.Test;

/**
 * Q4-3/Q4-4 + pairwise edges: retry, idempotency, circuit breaker
 * against a scripted fake transport (no network).
 */
class RestResilienceQ4Test {

    private static final String BASE = "http://127.0.0.1:18085";

    private ServiceDefinition def(String tenant, String method,
            ServiceDefinition.ResiliencePolicy policy) {
        return Q4TestSupport.definition(tenant, BASE,
                ServiceDefinition.AuthProfile.none(),
                Q4TestSupport.operation(method, policy, null));
    }

    private static ServiceDefinition.CircuitBreakerPolicy breaker(
            int threshold, long openMs) {
        return new ServiceDefinition.CircuitBreakerPolicy(
                threshold, openMs, 1);
    }

    @Test
    void oldDefinitionWithoutResilienceRunsOnce() {
        var transport = new Q4TestSupport.FakeTransport()
                .respond(503, "{}").respond(200, "{\"ok\":true}");
        var executor = Q4TestSupport.executor(transport,
                Q4TestSupport.secretsFor("t1", Map.of()));
        ServiceDefinition definition = def("t1", "GET", null);
        assertThatThrownBy(() -> executor.execute(definition,
                definition.operations().get("op"), Map.of(), List.of()))
                .isInstanceOf(ServiceRegistryException.class)
                .extracting(e -> ((ServiceRegistryException) e)
                        .getErrorCode())
                .isEqualTo("SERVICE_HTTP_503");
        assertThat(transport.calls).hasSize(1);
    }

    @Test
    void flaky5xxRetriesUntilSuccess() {
        var transport = new Q4TestSupport.FakeTransport()
                .respond(503, "{}").respond(502, "{}")
                .respond(200, "{\"ok\":true}");
        var executor = Q4TestSupport.executor(transport,
                Q4TestSupport.secretsFor("t1", Map.of()));
        ServiceDefinition definition = def("t1", "GET",
                Q4TestSupport.resilience(3, null, null));
        var result = executor.execute(definition,
                definition.operations().get("op"), Map.of(), List.of());
        assertThat(result.get("ok").asBoolean()).isTrue();
        assertThat(transport.calls).hasSize(3);
    }

    @Test
    void retryExhaustedFailsWithLastStatus() {
        var transport = new Q4TestSupport.FakeTransport()
                .respond(503, "{}").respond(503, "{}")
                .respond(503, "{}").respond(200, "{}");
        var executor = Q4TestSupport.executor(transport,
                Q4TestSupport.secretsFor("t1", Map.of()));
        ServiceDefinition definition = def("t1", "GET",
                Q4TestSupport.resilience(3, null, null));
        assertThatThrownBy(() -> executor.execute(definition,
                definition.operations().get("op"), Map.of(), List.of()))
                .extracting(e -> ((ServiceRegistryException) e)
                        .getErrorCode())
                .isEqualTo("SERVICE_HTTP_503");
        assertThat(transport.calls).hasSize(3);
    }

    @Test
    void transportFailureRetriesThenSucceeds() {
        var transport = new Q4TestSupport.FakeTransport()
                .fail("connection reset").respond(200, "{\"ok\":true}");
        var executor = Q4TestSupport.executor(transport,
                Q4TestSupport.secretsFor("t1", Map.of()));
        ServiceDefinition definition = def("t1", "GET",
                Q4TestSupport.resilience(3, null, null));
        executor.execute(definition, definition.operations().get("op"),
                Map.of(), List.of());
        assertThat(transport.calls).hasSize(2);
    }

    @Test
    void postWithoutIdempotencyKeyNeverRetries() {
        var transport = new Q4TestSupport.FakeTransport()
                .respond(503, "{}").respond(200, "{}");
        var executor = Q4TestSupport.executor(transport,
                Q4TestSupport.secretsFor("t1", Map.of()));
        ServiceDefinition definition = def("t1", "POST",
                Q4TestSupport.resilience(3, null, null));
        assertThatThrownBy(() -> executor.execute(definition,
                definition.operations().get("op"), Map.of(), List.of()))
                .isInstanceOf(ServiceRegistryException.class);
        assertThat(transport.calls).hasSize(1);
    }

    @Test
    void postWithIdempotencyKeyRetriesWithStableKey() {
        var transport = new Q4TestSupport.FakeTransport()
                .respond(503, "{}").respond(200, "{\"ok\":true}");
        var executor = Q4TestSupport.executor(transport,
                Q4TestSupport.secretsFor("t1", Map.of()));
        ServiceDefinition definition = def("t1", "POST",
                Q4TestSupport.resilience(3, "{{uuid}}", null));
        executor.execute(definition, definition.operations().get("op"),
                Map.of(), List.of());
        assertThat(transport.calls).hasSize(2);
        String first = transport.calls.get(0).headers()
                .get("Idempotency-Key");
        assertThat(first).isNotBlank();
        assertThat(transport.calls.get(1).headers()
                .get("Idempotency-Key")).isEqualTo(first);
    }

    @Test
    void nonRetryable4xxDoesNotRetry() {
        var transport = new Q4TestSupport.FakeTransport()
                .respond(400, "{}").respond(200, "{}");
        var executor = Q4TestSupport.executor(transport,
                Q4TestSupport.secretsFor("t1", Map.of()));
        ServiceDefinition definition = def("t1", "GET",
                Q4TestSupport.resilience(3, null, null));
        assertThatThrownBy(() -> executor.execute(definition,
                definition.operations().get("op"), Map.of(), List.of()))
                .extracting(e -> ((ServiceRegistryException) e)
                        .getErrorCode())
                .isEqualTo("SERVICE_HTTP_400");
        assertThat(transport.calls).hasSize(1);
    }

    @Test
    void breakerOpensAndFailsFastWithoutNetwork() {
        var transport = new Q4TestSupport.FakeTransport()
                .respond(503, "{}").respond(503, "{}")
                .respond(200, "{}");
        var executor = Q4TestSupport.executor(transport,
                Q4TestSupport.secretsFor("t1", Map.of()));
        ServiceDefinition definition = def("t1", "GET",
                Q4TestSupport.resilience(1, null, breaker(2, 60_000)));
        var op = definition.operations().get("op");
        assertThatThrownBy(() -> executor.execute(definition, op,
                Map.of(), List.of()))
                .isInstanceOf(ServiceRegistryException.class);
        assertThatThrownBy(() -> executor.execute(definition, op,
                Map.of(), List.of()))
                .isInstanceOf(ServiceRegistryException.class);
        assertThatThrownBy(() -> executor.execute(definition, op,
                Map.of(), List.of()))
                .extracting(e -> ((ServiceRegistryException) e)
                        .getErrorCode())
                .isEqualTo(ErrorCodes.SERVICE_CIRCUIT_OPEN);
        // Third execution never reached the transport.
        assertThat(transport.calls).hasSize(2);
    }

    @Test
    void breakerHalfOpenProbeSuccessCloses() throws Exception {
        var transport = new Q4TestSupport.FakeTransport()
                .respond(503, "{}").respond(200, "{\"ok\":true}")
                .respond(200, "{\"ok\":true}");
        var executor = Q4TestSupport.executor(transport,
                Q4TestSupport.secretsFor("t1", Map.of()));
        ServiceDefinition definition = def("t1", "GET",
                Q4TestSupport.resilience(1, null, breaker(1, 120)));
        var op = definition.operations().get("op");
        assertThatThrownBy(() -> executor.execute(definition, op,
                Map.of(), List.of()))
                .isInstanceOf(ServiceRegistryException.class);
        assertThatThrownBy(() -> executor.execute(definition, op,
                Map.of(), List.of()))
                .extracting(e -> ((ServiceRegistryException) e)
                        .getErrorCode())
                .isEqualTo(ErrorCodes.SERVICE_CIRCUIT_OPEN);
        Thread.sleep(180);
        executor.execute(definition, op, Map.of(), List.of());
        executor.execute(definition, op, Map.of(), List.of());
        assertThat(transport.calls).hasSize(3);
    }

    @Test
    void breakerHalfOpenProbeFailureReopens() throws Exception {
        var transport = new Q4TestSupport.FakeTransport()
                .respond(503, "{}").respond(503, "{}")
                .respond(200, "{}");
        var executor = Q4TestSupport.executor(transport,
                Q4TestSupport.secretsFor("t1", Map.of()));
        ServiceDefinition definition = def("t1", "GET",
                Q4TestSupport.resilience(1, null, breaker(1, 120)));
        var op = definition.operations().get("op");
        assertThatThrownBy(() -> executor.execute(definition, op,
                Map.of(), List.of()))
                .isInstanceOf(ServiceRegistryException.class);
        Thread.sleep(180);
        assertThatThrownBy(() -> executor.execute(definition, op,
                Map.of(), List.of()))
                .extracting(e -> ((ServiceRegistryException) e)
                        .getErrorCode())
                .isEqualTo("SERVICE_HTTP_503");
        assertThatThrownBy(() -> executor.execute(definition, op,
                Map.of(), List.of()))
                .extracting(e -> ((ServiceRegistryException) e)
                        .getErrorCode())
                .isEqualTo(ErrorCodes.SERVICE_CIRCUIT_OPEN);
        assertThat(transport.calls).hasSize(2);
    }

    @Test
    void pairwiseRetryExhaustedCountsOnceForBreaker() {
        var transport = new Q4TestSupport.FakeTransport()
                .respond(503, "{}").respond(503, "{}")
                .respond(503, "{}").respond(200, "{\"ok\":true}");
        var executor = Q4TestSupport.executor(transport,
                Q4TestSupport.secretsFor("t1", Map.of()));
        // Threshold 2: one exhausted execution (3 attempts) must
        // count as ONE failure, so the next execution still runs.
        ServiceDefinition definition = def("t1", "GET",
                Q4TestSupport.resilience(3, null, breaker(2, 60_000)));
        var op = definition.operations().get("op");
        assertThatThrownBy(() -> executor.execute(definition, op,
                Map.of(), List.of()))
                .isInstanceOf(ServiceRegistryException.class);
        executor.execute(definition, op, Map.of(), List.of());
        assertThat(transport.calls).hasSize(4);
    }

    @Test
    void pairwiseBreakerIsTenantIsolated() {
        var transport = new Q4TestSupport.FakeTransport()
                .respond(503, "{}").respond(200, "{\"ok\":true}");
        var executor = Q4TestSupport.executor(transport,
                Q4TestSupport.secretsFor("t1", Map.of()));
        var policy = Q4TestSupport.resilience(1, null,
                breaker(1, 60_000));
        ServiceDefinition tenantA = def("t1", "GET", policy);
        ServiceDefinition tenantB = def("t2", "GET", policy);
        assertThatThrownBy(() -> executor.execute(tenantA,
                tenantA.operations().get("op"), Map.of(), List.of()))
                .isInstanceOf(ServiceRegistryException.class);
        // Tenant B is unaffected by tenant A's open breaker.
        executor.execute(tenantB, tenantB.operations().get("op"),
                Map.of(), List.of());
        assertThat(transport.calls).hasSize(2);
    }
}
