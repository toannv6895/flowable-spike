package com.example.spike.eventregistry.application;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;

import com.example.spike.web.api.EgressGuard;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Real outbound webhook transport based on java.net.http.
 *
 * <p>Redirects are never followed (DL-P0-07) so a checked webhook
 * URL cannot bounce to a private/metadata address; the 3xx is
 * returned as a normal response. Response body is capped while
 * streaming ({@code spike.egress.max-response-bytes}, default
 * 1 MiB here). SSRF policy itself is applied by
 * {@link EventRuntimeService} through {@link EgressGuard}
 * (USER_DEFINED) before this transport is called.
 */
@Component
public class JdkWebhookTransport implements WebhookTransport {

    static final int DEFAULT_MAX_RESPONSE_BYTES = 1024 * 1024;

    private final int maxResponseBytes;
    private final HttpClient client = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(3))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    @Autowired
    public JdkWebhookTransport(
            @Value("${" + EgressGuard.MAX_RESPONSE_BYTES + ":"
                    + DEFAULT_MAX_RESPONSE_BYTES + "}")
            int maxResponseBytes) {
        this.maxResponseBytes = Math.max(1024, maxResponseBytes);
    }

    public JdkWebhookTransport() {
        this(DEFAULT_MAX_RESPONSE_BYTES);
    }

    @Override
    public Response send(String method, String url,
                         Map<String, String> headers, String body)
            throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(5))
                .method(method == null ? "POST" : method,
                        body == null ? HttpRequest.BodyPublishers.noBody()
                                : HttpRequest.BodyPublishers.ofString(body));
        headers.forEach(builder::header);
        HttpResponse<InputStream> response = client.send(builder.build(),
                HttpResponse.BodyHandlers.ofInputStream());
        try (InputStream in = response.body()) {
            byte[] bytes = in.readNBytes(maxResponseBytes + 1);
            if (bytes.length > maxResponseBytes) {
                throw new IOException("Webhook response exceeds the "
                        + maxResponseBytes + "-byte egress cap ("
                        + EgressGuard.MAX_RESPONSE_BYTES + ")");
            }
            return new Response(response.statusCode(),
                    new String(bytes, StandardCharsets.UTF_8));
        }
    }
}
