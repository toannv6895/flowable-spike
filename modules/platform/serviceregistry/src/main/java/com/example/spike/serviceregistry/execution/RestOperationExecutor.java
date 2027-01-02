package com.example.spike.serviceregistry.execution;

import java.net.URI;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import javax.net.ssl.SSLContext;

import com.example.spike.serviceregistry.api.AuthTypes;
import com.example.spike.serviceregistry.api.ErrorCodes;
import com.example.spike.serviceregistry.api.ErrorMapping;
import com.example.spike.serviceregistry.api.ServiceDefinition;
import com.example.spike.serviceregistry.api.ServiceRegistryException;
import com.example.spike.serviceregistry.api.ServiceTypes;
import com.example.spike.web.api.EgressTarget;
import com.example.spike.web.api.HttpTransport;
import com.example.spike.web.api.HttpConstants;
import tools.jackson.databind.JsonNode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Executes REST operations: path/query/header/body templating,
 * auth, error mapping.
 *
 * <p>Q4 depth, all opt-in per operation so old definitions run
 * exactly as before: retry with backoff (idempotent methods, or
 * any method carrying a stable Idempotency-Key), per-operation
 * connect/request timeouts, a consecutive-failure circuit breaker
 * keyed by tenant+service+operation, {@code multipart/form-data}
 * bodies, Digest challenge-response (RFC 7616) and mTLS client
 * certificates from {@code secret://} references. Every attempt
 * re-runs the egress guard: a pinned target is single-use, and a
 * retry must never connect to an address checked under an older
 * policy or DNS answer.
 */
@Component
public class RestOperationExecutor implements OperationExecutor {

    static final int DEFAULT_MAX_ATTEMPTS = 3;
    static final int MAX_ATTEMPTS_CAP = 5;
    static final long DEFAULT_INITIAL_BACKOFF_MS = 200;
    static final double DEFAULT_BACKOFF_MULTIPLIER = 2.0;
    static final long DEFAULT_MAX_BACKOFF_MS = 5_000;
    static final Set<Integer> DEFAULT_RETRY_ON_STATUS =
            Set.of(429, 502, 503, 504);
    static final int DEFAULT_FAILURE_THRESHOLD = 5;
    static final long DEFAULT_OPEN_DURATION_MS = 30_000;
    static final Set<String> IDEMPOTENT_METHODS =
            Set.of(HttpMethods.GET, "HEAD", HttpMethods.PUT,
                    HttpMethods.DELETE, "OPTIONS");
    static final String IDEMPOTENCY_KEY_HEADER = "Idempotency-Key";
    static final String WWW_AUTHENTICATE = "www-authenticate";

    private final HttpTransport transport;
    private final AuthApplier authApplier;
    private final TemplateRenderer templateRenderer;
    private final PayloadParser payloadParser;
    private final SsrfGuard ssrfGuard;
    private final UrlCodec urlCodec;
    private final CircuitBreakerRegistry circuitBreakers;

    @Autowired
    public RestOperationExecutor(HttpTransport transport, AuthApplier authApplier,
                                 TemplateRenderer templateRenderer, PayloadParser payloadParser,
                                 SsrfGuard ssrfGuard, UrlCodec urlCodec,
                                 CircuitBreakerRegistry circuitBreakers) {
        this.transport = transport;
        this.authApplier = authApplier;
        this.templateRenderer = templateRenderer;
        this.payloadParser = payloadParser;
        this.ssrfGuard = ssrfGuard;
        this.urlCodec = urlCodec;
        this.circuitBreakers = circuitBreakers;
    }

    /** Pre-Q4 wiring (tests / direct construction): fresh breaker state. */
    public RestOperationExecutor(HttpTransport transport, AuthApplier authApplier,
                                 TemplateRenderer templateRenderer, PayloadParser payloadParser,
                                 SsrfGuard ssrfGuard, UrlCodec urlCodec) {
        this(transport, authApplier, templateRenderer, payloadParser,
                ssrfGuard, urlCodec, new CircuitBreakerRegistry());
    }

    @Override
    public String serviceType() {
        return ServiceTypes.REST;
    }

    @Override
    public JsonNode execute(ServiceDefinition definition, ServiceDefinition.OperationDefinition operation,
                            Map<String, Object> inputs, List<ErrorMapping> errorMappings) {
        String url = buildUrl(definition, operation, inputs);
        // Guard the final rendered URL (path/query input must not
        // be able to change the host) before auth headers resolve
        // any secret.
        EgressTarget firstTarget = ssrfGuard.check(url);
        Map<String, String> headers = buildHeaders(definition, operation, inputs, url);
        String body = buildBody(operation, inputs, headers);
        String method = operation.method() == null ? HttpMethods.GET : operation.method().toUpperCase();
        ServiceDefinition.ResiliencePolicy policy = operation.resilience();
        String idempotencyKey = applyIdempotencyKey(policy, headers, inputs);
        boolean mayRetry = policy != null
                && (IDEMPOTENT_METHODS.contains(method)
                        || idempotencyKey != null);
        int maxAttempts = policy == null ? 1
                : mayRetry ? clampAttempts(policy.maxAttempts()) : 1;
        SSLContext sslContext = authApplier.sslContext(definition, url);

        CircuitBreakerRegistry.Permit permit = CircuitBreakerRegistry.Permit.NORMAL;
        String breakerKey = null;
        ServiceDefinition.CircuitBreakerPolicy breakerPolicy =
                policy == null ? null : policy.circuitBreaker();
        if (breakerPolicy != null) {
            breakerKey = CircuitBreakerRegistry.key(
                    definition.effectiveTenant(), definition.key(),
                    operation.key());
            permit = circuitBreakers.acquire(breakerKey,
                    positiveOr(breakerPolicy.openDurationMs(),
                            DEFAULT_OPEN_DURATION_MS),
                    positiveOr(breakerPolicy.halfOpenPermittedCalls(), 1));
            if (permit == CircuitBreakerRegistry.Permit.REJECTED) {
                throw new ServiceRegistryException(
                        ErrorCodes.SERVICE_CIRCUIT_OPEN, 503,
                        "Service " + definition.key() + " operation "
                                + operation.key() + " is temporarily "
                                + "unavailable (circuit open)");
            }
        }

        try {
            HttpTransport.Response response = sendWithRetries(definition,
                    operation, policy, maxAttempts, firstTarget, url,
                    method, headers, body, sslContext);
            if (breakerKey != null) {
                if (isBreakerFailure(response.status())) {
                    circuitBreakers.onFailure(breakerKey, permit,
                            threshold(breakerPolicy));
                } else {
                    circuitBreakers.onSuccess(breakerKey, permit);
                }
            }
            return toResult(definition, response, errorMappings);
        } catch (ServiceRegistryException e) {
            if (breakerKey != null
                    && ErrorCodes.SERVICE_CALL_FAILED.equals(e.getErrorCode())) {
                circuitBreakers.onFailure(breakerKey, permit,
                        threshold(breakerPolicy));
            }
            throw e;
        }
    }

    /**
     * Attempt loop. Retryable outcomes: transport failure
     * (including request timeout) and configured statuses.
     * A Digest 401 challenge is answered once per attempt and does
     * not consume a retry.
     */
    private HttpTransport.Response sendWithRetries(
            ServiceDefinition definition,
            ServiceDefinition.OperationDefinition operation,
            ServiceDefinition.ResiliencePolicy policy, int maxAttempts,
            EgressTarget firstTarget, String url, String method,
            Map<String, String> headers, String body,
            SSLContext sslContext) {
        Set<Integer> retryOnStatus = policy == null
                || policy.retryOnStatus() == null
                || policy.retryOnStatus().isEmpty()
                ? DEFAULT_RETRY_ON_STATUS
                : Set.copyOf(policy.retryOnStatus());
        long backoffMs = policy == null ? 0
                : positiveOr(policy.initialBackoffMs(),
                        DEFAULT_INITIAL_BACKOFF_MS);
        double multiplier = policy == null
                || policy.backoffMultiplier() == null
                || policy.backoffMultiplier() < 1.0
                ? DEFAULT_BACKOFF_MULTIPLIER : policy.backoffMultiplier();
        long maxBackoffMs = policy == null ? 0
                : positiveOr(policy.maxBackoffMs(), DEFAULT_MAX_BACKOFF_MS);
        Duration connectTimeout = policy == null
                || policy.connectTimeoutMs() == null ? null
                : Duration.ofMillis(policy.connectTimeoutMs());
        Duration requestTimeout = policy == null
                || policy.requestTimeoutMs() == null ? null
                : Duration.ofMillis(policy.requestTimeoutMs());

        EgressTarget target = firstTarget;
        for (int attempt = 1; ; attempt++) {
            HttpTransport.Response response = null;
            Exception failure = null;
            try {
                response = sendOnce(definition, target, url, method,
                        headers, body, connectTimeout, requestTimeout,
                        sslContext);
            } catch (Exception e) {
                failure = e;
            }
            boolean retryable = failure != null
                    || retryOnStatus.contains(response.status());
            if (!retryable || attempt >= maxAttempts) {
                if (failure != null) {
                    throw new ServiceRegistryException(
                            ErrorCodes.SERVICE_CALL_FAILED, 0,
                            "Call to " + definition.key() + " failed: "
                                    + failure);
                }
                return response;
            }
            sleep(backoffMs, definition);
            backoffMs = Math.min(maxBackoffMs,
                    Math.max(1, (long) (backoffMs * multiplier)));
            // Fresh guard check + pinned target for the next attempt.
            target = ssrfGuard.check(url);
        }
    }

    /**
     * One network attempt, plus the single Digest
     * challenge-response resend when the auth profile is DIGEST.
     */
    private HttpTransport.Response sendOnce(
            ServiceDefinition definition, EgressTarget target, String url,
            String method, Map<String, String> headers, String body,
            Duration connectTimeout, Duration requestTimeout,
            SSLContext sslContext) throws Exception {
        HttpTransport.Response response = transport.send(target, method,
                headers, body, connectTimeout, requestTimeout, sslContext);
        if (response.status() != 401 || !isDigest(definition)) {
            return response;
        }
        String challengeHeader = headerValue(response, WWW_AUTHENTICATE);
        DigestAuth.Challenge challenge =
                DigestAuth.parseChallenge(challengeHeader);
        if (challenge == null) {
            return response;
        }
        Map<String, String> digestHeaders = new LinkedHashMap<>(headers);
        digestHeaders.put(HttpConstants.AUTHORIZATION,
                DigestAuth.authorizationHeader(challenge,
                        definition.auth().username(),
                        authApplier.digestPassword(definition, url),
                        method, requestTarget(url)));
        // The 401 consumed the pinned target; re-guard before resend.
        // A second 401 is returned as-is: no challenge loop.
        return transport.send(ssrfGuard.check(url), method, digestHeaders,
                body, connectTimeout, requestTimeout, sslContext);
    }

    private JsonNode toResult(ServiceDefinition definition,
                              HttpTransport.Response response,
                              List<ErrorMapping> errorMappings) {
        JsonNode payload = payloadParser.parse(response.body());
        if (response.status() >= 400) {
            String errorCode = errorMappings.stream()
                    .filter(m -> m.status() == response.status())
                    .map(ErrorMapping::errorCode)
                    .findFirst()
                    .orElse(ErrorCodes.SERVICE_HTTP_PREFIX + response.status());
            throw new ServiceRegistryException(errorCode, response.status(),
                    "Service " + definition.key() + " returned HTTP " + response.status(), payload);
        }
        return payload;
    }

    private String buildBody(ServiceDefinition.OperationDefinition operation,
                             Map<String, Object> inputs,
                             Map<String, String> headers) {
        if (operation.multipart() != null) {
            MultipartBodyBuilder.Built built = MultipartBodyBuilder.build(
                    operation.multipart(), templateRenderer, inputs);
            headers.put(HttpConstants.CONTENT_TYPE, built.contentType());
            return built.body();
        }
        String body = operation.bodyTemplate() == null ? null
                : templateRenderer.render(operation.bodyTemplate(), inputs);
        if (body != null && !headers.containsKey(HttpConstants.CONTENT_TYPE)) {
            headers.put(HttpConstants.CONTENT_TYPE, HttpConstants.APPLICATION_JSON);
        }
        return body;
    }

    /**
     * Render the idempotency key once per execution (stable across
     * retries) and set the header. {@code {{uuid}}} generates a
     * fresh key per execution. Returns the effective key, or null.
     */
    private String applyIdempotencyKey(
            ServiceDefinition.ResiliencePolicy policy,
            Map<String, String> headers, Map<String, Object> inputs) {
        String existing = headers.get(IDEMPOTENCY_KEY_HEADER);
        if (existing != null && !existing.isBlank()) {
            return existing;
        }
        if (policy == null || policy.idempotencyKeyTemplate() == null
                || policy.idempotencyKeyTemplate().isBlank()) {
            return null;
        }
        String template = policy.idempotencyKeyTemplate();
        String key = template.contains("{{uuid}}")
                ? template.replace("{{uuid}}", UUID.randomUUID().toString())
                : templateRenderer.render(template, inputs);
        if (key == null || key.isBlank()) {
            return null;
        }
        headers.put(IDEMPOTENCY_KEY_HEADER, key);
        return key;
    }

    private static boolean isDigest(ServiceDefinition definition) {
        return definition.auth() != null
                && AuthTypes.DIGEST.equalsIgnoreCase(definition.auth().type());
    }

    private static boolean isBreakerFailure(int status) {
        return status >= 500 || status == 429;
    }

    private static int threshold(
            ServiceDefinition.CircuitBreakerPolicy breakerPolicy) {
        return positiveOr(breakerPolicy.failureThreshold(),
                DEFAULT_FAILURE_THRESHOLD);
    }

    private static int clampAttempts(Integer maxAttempts) {
        int attempts = maxAttempts == null
                ? DEFAULT_MAX_ATTEMPTS : maxAttempts;
        return Math.max(1, Math.min(MAX_ATTEMPTS_CAP, attempts));
    }

    private static int positiveOr(Integer value, int fallback) {
        return value == null || value <= 0 ? fallback : value;
    }

    private static long positiveOr(Long value, long fallback) {
        return value == null || value <= 0 ? fallback : value;
    }

    private static String headerValue(HttpTransport.Response response,
                                      String lowerCaseName) {
        if (response.headers() == null) {
            return null;
        }
        for (Map.Entry<String, String> header : response.headers().entrySet()) {
            if (header.getKey() != null
                    && header.getKey().equalsIgnoreCase(lowerCaseName)) {
                return header.getValue();
            }
        }
        return null;
    }

    private static String requestTarget(String url) {
        URI uri = URI.create(url);
        String path = uri.getRawPath() == null || uri.getRawPath().isEmpty()
                ? "/" : uri.getRawPath();
        return uri.getRawQuery() == null
                ? path : path + "?" + uri.getRawQuery();
    }

    private static void sleep(long backoffMs,
                              ServiceDefinition definition) {
        if (backoffMs <= 0) {
            return;
        }
        try {
            Thread.sleep(backoffMs);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ServiceRegistryException(
                    ErrorCodes.SERVICE_CALL_FAILED, 0,
                    "Call to " + definition.key()
                            + " interrupted during retry backoff");
        }
    }

    private String buildUrl(ServiceDefinition definition, ServiceDefinition.OperationDefinition operation,
                            Map<String, Object> inputs) {
        String path = operation.pathTemplate() == null ? "" : operation.pathTemplate();
        for (Map.Entry<String, Object> input : inputs.entrySet()) {
            String placeholder = "{" + input.getKey() + "}";
            if (path.contains(placeholder)) {
                path = path.replace(placeholder, urlCodec.encode(String.valueOf(input.getValue())));
            }
        }
        path = templateRenderer.render(path, inputs);
        StringBuilder query = new StringBuilder();
        String method = operation.method() == null ? HttpMethods.GET : operation.method().toUpperCase();
        // Inputs not consumed by the path go to the query string for GET/DELETE.
        if (HttpMethods.GET.equals(method) || HttpMethods.DELETE.equals(method)) {
            for (ServiceDefinition.ParameterDef param : operation.inputs()) {
                if (!path.contains(param.name()) && inputs.containsKey(param.name())
                        && !(operation.pathTemplate() != null
                                && operation.pathTemplate().contains("{" + param.name() + "}"))) {
                    if (!query.isEmpty()) {
                        query.append('&');
                    }
                    query.append(urlCodec.encode(param.name())).append('=')
                            .append(urlCodec.encode(String.valueOf(inputs.get(param.name()))));
                }
            }
        }
        return definition.baseUrl() + path + (query.isEmpty() ? "" : "?" + query);
    }

    private Map<String, String> buildHeaders(ServiceDefinition definition,
                                             ServiceDefinition.OperationDefinition operation,
                                             Map<String, Object> inputs,
                                             String destinationUrl) {
        Map<String, String> headers = new LinkedHashMap<>();
        if (operation.headers() != null) {
            operation.headers().forEach((k, v) -> headers.put(k, templateRenderer.render(v, inputs)));
        }
        authApplier.apply(definition, headers, destinationUrl);
        return headers;
    }
}
