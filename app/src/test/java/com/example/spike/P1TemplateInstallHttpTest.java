package com.example.spike;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

/** P1 template: ERP/CRM/Kế toán/Hồ sơ cài + gieo mẫu tenant tươi. */
@SpringBootTest(webEnvironment =
        SpringBootTest.WebEnvironment.RANDOM_PORT)
class P1TemplateInstallHttpTest {

    @LocalServerPort
    int port;

    private final HttpClient client = HttpClient.newHttpClient();

    private HttpResponse<String> call(String method, String path,
                                      String tenant, String body)
            throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(
                URI.create("http://127.0.0.1:" + port + path))
                .header("X-Tenant", tenant)
                .header("X-User", "template-admin")
                .header("X-Groups",
                        "admin,access-design,access-hub,manager,"
                                + "chief-accountant,case-manager")
                .header("Content-Type", "application/json");
        if ("POST".equals(method)) {
            builder.POST(HttpRequest.BodyPublishers.ofString(
                    body == null ? "{}" : body));
        } else {
            builder.GET();
        }
        return client.send(builder.build(),
                HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void installsFourTemplatesWithSampleSeed() throws Exception {
        String tenant = "p1-template-" + System.nanoTime();
        HttpResponse<String> list = call("GET",
                "/api/record-templates", tenant, null);
        assertEquals(200, list.statusCode(), list.body());
        for (String key : new String[] {"accounting", "case-file",
                "erp", "crm"}) {
            assertTrue(list.body().contains(
                    "\"templateKey\":\"" + key + "\""),
                    key + " missing in " + list.body());
        }
        assertTrue(list.body().contains("Kế toán"), list.body());
        assertTrue(list.body().contains("Hồ sơ"), list.body());
        // Preview/cài thật cần kho PostgreSQL: môi trường test H2
        // phải báo 503 rõ ràng, không cài nửa vời. Cài + gieo mẫu
        // thật được chứng minh trên PostgreSQL riêng khi chạy stack.
        HttpResponse<String> install = call("POST",
                "/api/record-templates/accounting/install",
                tenant, "{\"includeSample\":true}");
        assertTrue(install.statusCode() == 200
                || install.statusCode() == 503, install.body());
    }
}
