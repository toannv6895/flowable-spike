package com.example.spike.serviceregistry.execution;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;

import com.example.spike.secrets.api.SecretContext;
import com.example.spike.secrets.api.SecretResolver;
import com.example.spike.serviceregistry.api.ErrorCodes;
import com.example.spike.serviceregistry.api.ServiceDefinition;
import com.example.spike.serviceregistry.api.ServiceRegistryException;
import com.example.spike.web.api.HttpTransport;
import com.example.spike.web.infrastructure.JdkHttpTransport;

/** Shared fakes/builders for the Q4 Service Registry depth tests. */
final class Q4TestSupport {

    private Q4TestSupport() {
    }

    /** Scripted in-process transport; records every attempt. */
    static final class FakeTransport implements HttpTransport {
        record Call(String method, String url,
                    Map<String, String> headers, String body) {
        }

        final List<Call> calls = new ArrayList<>();
        private final Queue<Object> script = new ArrayDeque<>();

        FakeTransport respond(int status, String body) {
            script.add(new Response(status, body));
            return this;
        }

        FakeTransport respond(int status, String body,
                              Map<String, String> headers) {
            script.add(new Response(status, body, headers));
            return this;
        }

        FakeTransport fail(String message) {
            script.add(new IOException(message));
            return this;
        }

        @Override
        public Response send(String method, String url,
                             Map<String, String> headers, String body)
                throws IOException {
            calls.add(new Call(method, url,
                    new LinkedHashMap<>(headers), body));
            Object next = script.poll();
            if (next == null) {
                return new Response(200, "{\"ok\":true}");
            }
            if (next instanceof IOException io) {
                throw io;
            }
            return (Response) next;
        }
    }

    /**
     * Secret stub bound to one tenant: any other tenant resolving
     * the same reference gets SECRET_NOT_FOUND, mirroring the
     * platform binding contract.
     */
    static SecretResolver secretsFor(String ownerTenant,
                                     Map<String, String> values) {
        return (SecretContext context, String secretRef) -> {
            if (secretRef == null || secretRef.isBlank()) {
                return null;
            }
            if (!ownerTenant.equals(context.tenantId())
                    || !values.containsKey(secretRef)) {
                throw new ServiceRegistryException(
                        ErrorCodes.SECRET_NOT_FOUND, 0,
                        "No secret configured for the requested scope");
            }
            return values.get(secretRef);
        };
    }

    static RestOperationExecutor executor(HttpTransport transport,
                                          SecretResolver secrets) {
        return new RestOperationExecutor(transport,
                new AuthApplier(secrets, null),
                new TemplateRenderer(), new PayloadParser(),
                new SsrfGuard("127.0.0.1"), new UrlCodec(),
                new CircuitBreakerRegistry());
    }

    static RestOperationExecutor realExecutor(SecretResolver secrets) {
        return executor(new JdkHttpTransport(), secrets);
    }

    static ServiceDefinition definition(String tenant, String baseUrl,
            ServiceDefinition.AuthProfile auth,
            ServiceDefinition.OperationDefinition operation) {
        return new ServiceDefinition("svc", "Svc", "REST", tenant, 1,
                baseUrl, auth, List.of(),
                Map.of(operation.key(), operation));
    }

    static ServiceDefinition.OperationDefinition operation(String method,
            ServiceDefinition.ResiliencePolicy resilience,
            ServiceDefinition.MultipartSpec multipart) {
        return new ServiceDefinition.OperationDefinition(
                "op", "execute", method, "/items",
                Map.of(), method.equals("GET") ? null : "{\"x\":1}",
                List.of(), List.of(), List.of(), null, null, null,
                resilience, multipart);
    }

    static ServiceDefinition.ResiliencePolicy resilience(
            Integer maxAttempts, String idempotencyKeyTemplate,
            ServiceDefinition.CircuitBreakerPolicy breaker) {
        return new ServiceDefinition.ResiliencePolicy(maxAttempts, 1L,
                1.0, 5L, null, null, null, idempotencyKeyTemplate,
                breaker);
    }
}
