package com.example.spike.serviceregistry.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.example.spike.serviceregistry.api.AuthTypes;
import com.example.spike.serviceregistry.api.ErrorCodes;
import com.example.spike.serviceregistry.api.ServiceDefinition;
import com.example.spike.serviceregistry.api.ServiceRegistryException;
import com.example.spike.serviceregistry.infrastructure.persistence.ServiceDefinitionEntity;
import com.example.spike.serviceregistry.infrastructure.persistence.ServiceDefinitionRepository;
import org.junit.jupiter.api.Test;

/**
 * Q4-8 cross-tenant: another tenant cannot read the definition
 * (404, no oracle) and definition validation rejects raw secrets,
 * out-of-range resilience values and mTLS over plain http.
 */
class CrossTenantQ4Test {

    private static ServiceDefinition definition(String tenant,
            ServiceDefinition.AuthProfile auth,
            ServiceDefinition.OperationDefinition operation) {
        return new ServiceDefinition("svc", "Svc", "REST", tenant, 1,
                "https://api.example.com", auth, List.of(),
                Map.of(operation.key(), operation));
    }

    private static ServiceDefinition.OperationDefinition op(
            ServiceDefinition.ResiliencePolicy policy,
            ServiceDefinition.MultipartSpec multipart) {
        return new ServiceDefinition.OperationDefinition(
                "op", "execute", "GET", "/items", Map.of(), null,
                List.of(), List.of(), List.of(), null, null, null,
                policy, multipart);
    }

    @Test
    void otherTenantDefinitionIsNotFound() {
        var repository = mock(ServiceDefinitionRepository.class);
        when(repository
                .findFirstByTenantIdAndServiceKeyOrderByVersionDesc(
                        "tenant-b", "svc"))
                .thenReturn(Optional.empty());
        when(repository
                .findFirstByTenantIdAndServiceKeyOrderByVersionDesc(
                        "tenant-a", "svc"))
                .thenReturn(Optional.of(new ServiceDefinitionEntity(
                        "tenant-a", "svc", 1,
                        "{\"key\":\"svc\",\"type\":\"REST\","
                                + "\"tenantId\":\"tenant-a\","
                                + "\"version\":1,"
                                + "\"baseUrl\":\"https://api.example.com\","
                                + "\"operations\":{}}")));
        var service = new ServiceDefinitionServiceImpl(repository,
                new DefinitionValidator(), "http://127.0.0.1:18085");
        assertThat(service.getRequired("tenant-a", "svc").key())
                .isEqualTo("svc");
        assertThatThrownBy(() -> service.getRequired("tenant-b", "svc"))
                .extracting(e -> ((ServiceRegistryException) e)
                        .getErrorCode())
                .isEqualTo(ErrorCodes.SERVICE_NOT_FOUND);
    }

    @Test
    void validatorRejectsRawMtlsSecretAndHttpMtls() {
        var validator = new DefinitionValidator();
        var rawRef = new ServiceDefinition.AuthProfile("NONE", null,
                null, null, null, null, null, null, null, null, null,
                null, "plain-cert-material", null, null);
        assertThatThrownBy(() -> validator.validate(
                definition("t1", rawRef, op(null, null))))
                .extracting(e -> ((ServiceRegistryException) e)
                        .getErrorCode())
                .isEqualTo(ErrorCodes.DEFINITION_INVALID);

        var mtls = new ServiceDefinition.AuthProfile("NONE", null, null,
                null, null, null, null, null, null, null, null, null,
                "secret://client-p12", "secret://client-pw",
                "secret://ca-pem");
        var httpDef = new ServiceDefinition("svc", "Svc", "REST",
                "t1", 1, "http://api.example.com", mtls, List.of(),
                Map.of("op", op(null, null)));
        assertThatThrownBy(() -> validator.validate(httpDef))
                .extracting(e -> ((ServiceRegistryException) e)
                        .getErrorCode())
                .isEqualTo(ErrorCodes.DEFINITION_INVALID);
        // Same profile over https is accepted.
        validator.validate(definition("t1", mtls, op(null, null)));
    }

    @Test
    void validatorRejectsDigestWithoutSecretAndBadRanges() {
        var validator = new DefinitionValidator();
        var digestNoSecret = new ServiceDefinition.AuthProfile(
                AuthTypes.DIGEST, "alice", null, null, null, null,
                null, null);
        assertThatThrownBy(() -> validator.validate(definition("t1",
                digestNoSecret, op(null, null))))
                .extracting(e -> ((ServiceRegistryException) e)
                        .getErrorCode())
                .isEqualTo(ErrorCodes.DEFINITION_INVALID);

        var badAttempts = new ServiceDefinition.ResiliencePolicy(
                99, null, null, null, null, null, null, null, null);
        assertThatThrownBy(() -> validator.validate(definition("t1",
                ServiceDefinition.AuthProfile.none(),
                op(badAttempts, null))))
                .extracting(e -> ((ServiceRegistryException) e)
                        .getErrorCode())
                .isEqualTo(ErrorCodes.DEFINITION_INVALID);

        var hugeMultipart = new ServiceDefinition.MultipartSpec(
                List.of(new ServiceDefinition.MultipartPart("f", null,
                        null, "x", "TEXT")),
                1024L * 1024 * 1024);
        assertThatThrownBy(() -> validator.validate(definition("t1",
                ServiceDefinition.AuthProfile.none(),
                op(null, hugeMultipart))))
                .extracting(e -> ((ServiceRegistryException) e)
                        .getErrorCode())
                .isEqualTo(ErrorCodes.DEFINITION_INVALID);
    }

    @Test
    void validatorAcceptsFullQ4Definition() {
        var validator = new DefinitionValidator();
        var auth = new ServiceDefinition.AuthProfile(AuthTypes.DIGEST,
                "alice", "secret://digest-pw", null, null, null, null,
                null, null, null, null, null,
                "secret://client-p12", "secret://client-pw",
                "secret://ca-pem");
        var policy = new ServiceDefinition.ResiliencePolicy(3, 200L,
                2.0, 5000L, List.of(503), 2000L, 10000L, "{{uuid}}",
                new ServiceDefinition.CircuitBreakerPolicy(5, 30000L,
                        1));
        var multipart = new ServiceDefinition.MultipartSpec(
                List.of(new ServiceDefinition.MultipartPart("doc",
                        "a.txt", "text/plain", "{{content}}", "TEXT")),
                1024L * 1024);
        validator.validate(definition("t1", auth,
                op(policy, multipart)));
    }
}
