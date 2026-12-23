package com.example.spike.web.infrastructure;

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
import com.example.spike.web.api.HttpTransport;
import com.example.spike.web.api.HttpConstants;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * JDK HttpClient based transport used outside tests.
 *
 * <p>Redirects are never followed (DL-P0-07): a 3xx is returned to
 * the caller as a normal response, so a checked public URL cannot
 * bounce the call to a private/metadata address. The response body
 * is capped while streaming
 * ({@code spike.egress.max-response-bytes}, default 10 MiB —
 * generous for legitimate Service Registry payloads) instead of
 * being buffered unbounded.
 *
 * <p>This remains a raw seam: SSRF policy is the caller's job via
 * {@link EgressGuard} with the right trust class.
 */
@Component
public class JdkHttpTransport implements HttpTransport {

    static final int DEFAULT_MAX_RESPONSE_BYTES = 10 * 1024 * 1024;

    private final int maxResponseBytes;
    private final HttpClient httpClient = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    @Autowired
    public JdkHttpTransport(
            @Value("${" + EgressGuard.MAX_RESPONSE_BYTES + ":"
                    + DEFAULT_MAX_RESPONSE_BYTES + "}")
            int maxResponseBytes) {
        this.maxResponseBytes = Math.max(1024, maxResponseBytes);
    }

    public JdkHttpTransport() {
        this(DEFAULT_MAX_RESPONSE_BYTES);
    }

    @Override
    public Response send(String method, String url,
                         Map<String, String> headers, String body)
            throws IOException, InterruptedException {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(10))
                .header(HttpConstants.ACCEPT,
                        HttpConstants.APPLICATION_JSON);
        headers.forEach(builder::header);
        builder.method(method, body == null
                ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body));
        HttpResponse<InputStream> response = httpClient.send(
                builder.build(), HttpResponse.BodyHandlers.ofInputStream());
        try (InputStream in = response.body()) {
            byte[] bytes = in.readNBytes(maxResponseBytes + 1);
            if (bytes.length > maxResponseBytes) {
                throw new IOException("HTTP response exceeds the "
                        + maxResponseBytes + "-byte egress cap ("
                        + EgressGuard.MAX_RESPONSE_BYTES + ")");
            }
            return new Response(response.statusCode(),
                    new String(bytes, StandardCharsets.UTF_8));
        }
    }
}
