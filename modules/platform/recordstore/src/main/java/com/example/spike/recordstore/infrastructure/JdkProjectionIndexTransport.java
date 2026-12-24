package com.example.spike.recordstore.infrastructure;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** Transport JDK tới chỉ mục chiếu ngoài; chỉ profile postgres. */
@Component
@Profile("postgres")
public class JdkProjectionIndexTransport
        implements ProjectionIndexTransport {

    private final ProjectionProperties properties;
    private final HttpClient client = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(3)).build();

    public JdkProjectionIndexTransport(ProjectionProperties properties) {
        this.properties = properties;
    }

    @Override
    public Response send(String method, String path, String body,
                         String contentType, int timeoutMs)
            throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(URI.create(properties.normalizedBaseUrl() + path))
                .timeout(Duration.ofMillis(Math.max(100, timeoutMs)));
        if (contentType != null) {
            builder.header("Content-Type", contentType);
        }
        builder.method(method, body == null
                ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body));
        HttpResponse<String> response = client.send(builder.build(),
                HttpResponse.BodyHandlers.ofString());
        return new Response(response.statusCode(), response.body());
    }
}
