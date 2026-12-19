package com.example.spike.platform.audit.quickwit;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

import org.springframework.stereotype.Component;

/** java.net.http transport; Quickwit is private-network only, no auth. */
@Component
public class JdkQuickwitTransport implements QuickwitTransport {

    private final QuickwitProperties properties;
    private final HttpClient client = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(2))
            .version(HttpClient.Version.HTTP_1_1).build();

    public JdkQuickwitTransport(QuickwitProperties properties) {
        this.properties = properties;
    }

    @Override
    public Response send(String method, String path, String body,
                         String contentType, int timeoutMs) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(
                        URI.create(properties.normalizedBaseUrl() + path))
                .timeout(Duration.ofMillis(Math.max(1, timeoutMs)));
        if (contentType != null) {
            request.header("Content-Type", contentType);
        }
        switch (method) {
            case "POST" -> request.POST(HttpRequest.BodyPublishers
                    .ofString(body == null ? "" : body));
            case "PUT" -> request.PUT(HttpRequest.BodyPublishers
                    .ofString(body == null ? "" : body));
            default -> request.GET();
        }
        HttpResponse<String> response = client.send(request.build(),
                HttpResponse.BodyHandlers.ofString());
        return new Response(response.statusCode(), response.body());
    }
}
