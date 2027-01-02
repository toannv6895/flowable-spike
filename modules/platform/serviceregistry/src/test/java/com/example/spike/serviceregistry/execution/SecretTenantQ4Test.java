package com.example.spike.serviceregistry.execution;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.example.spike.serviceregistry.api.AuthTypes;
import com.example.spike.serviceregistry.api.ErrorCodes;
import com.example.spike.serviceregistry.api.ServiceDefinition;
import com.example.spike.serviceregistry.api.ServiceRegistryException;
import org.junit.jupiter.api.Test;

/**
 * Q4-8: a secret reference bound to tenant A must not resolve for
 * tenant B, and no network call happens when resolution fails.
 */
class SecretTenantQ4Test {

    @Test
    void otherTenantCannotResolveAuthSecret() {
        String value = UUID.randomUUID().toString();
        var transport = new Q4TestSupport.FakeTransport()
                .respond(200, "{\"ok\":true}");
        var executor = Q4TestSupport.executor(transport,
                Q4TestSupport.secretsFor("tenant-a",
                        Map.of("secret://api-key", value)));
        var auth = new ServiceDefinition.AuthProfile(AuthTypes.API_KEY,
                null, "secret://api-key", null, null, null, null,
                null);
        var operation = Q4TestSupport.operation("GET", null, null);
        ServiceDefinition tenantB = Q4TestSupport.definition(
                "tenant-b", "http://127.0.0.1:18085", auth, operation);
        assertThatThrownBy(() -> executor.execute(tenantB, operation,
                Map.of(), List.of()))
                .extracting(e -> ((ServiceRegistryException) e)
                        .getErrorCode())
                .isEqualTo(ErrorCodes.SECRET_NOT_FOUND);
        assertThat(transport.calls).isEmpty();

        ServiceDefinition tenantA = Q4TestSupport.definition(
                "tenant-a", "http://127.0.0.1:18085", auth, operation);
        executor.execute(tenantA, operation, Map.of(), List.of());
        assertThat(transport.calls).hasSize(1);
        assertThat(transport.calls.get(0).headers())
                .containsEntry("X-API-Key", value);
    }
}
