package com.example.spike.web.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.ByteArrayOutputStream;
import java.lang.reflect.Field;

import org.apache.catalina.connector.Connector;
import org.apache.catalina.connector.Request;
import org.apache.catalina.connector.Response;
import org.apache.catalina.valves.ErrorReportValve;
import org.junit.jupiter.api.Test;
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;

/**
 * Wave-1 CMMN runtime-1: traversal-like paths answer the JSON error
 * contract promptly, not container HTML / a hung connection.
 * Live socket proof is in the dev report (curl against the running
 * jar: 400 application/json instantly); in-JVM loopback sockets are
 * reset by this sandbox's egress proxy, so the unit level pins the
 * two mechanisms: encoded-solidus pass-through on the connector and
 * the JSON error-report valve body.
 */
class WebServerErrorConfigTest {

    @Test
    void connectorPassesEncodedSolidusThrough() throws Exception {
        TomcatServletWebServerFactory factory =
                new TomcatServletWebServerFactory();
        WebServerFactoryCustomizer<TomcatServletWebServerFactory> customizer =
                new WebServerErrorConfig().tomcatErrorHygiene();
        customizer.customize(factory);
        Connector connector = new Connector();
        // Connector customizers live on a superclass field; find the
        // list by type instead of pinning a private field name.
        java.util.Collection<org.springframework.boot.tomcat
                .TomcatConnectorCustomizer> list = java.util.List.of();
        for (Class<?> type = factory.getClass(); type != null;
                type = type.getSuperclass()) {
            for (Field field : type.getDeclaredFields()) {
                field.setAccessible(true);
                Object value = field.get(factory);
                if (value instanceof java.util.Collection<?> items
                        && !items.isEmpty()
                        && items.iterator().next() instanceof org
                                .springframework.boot.tomcat
                                .TomcatConnectorCustomizer) {
                    @SuppressWarnings("unchecked")
                    var typed = (java.util.Collection<org
                            .springframework.boot.tomcat
                            .TomcatConnectorCustomizer>) items;
                    list = typed;
                }
            }
        }
        assertThat(list).isNotEmpty();
        list.forEach(c -> c.customize(connector));
        assertThat(connector.getEncodedSolidusHandling())
                .isEqualToIgnoringCase("passThrough");
        assertThat(connector.getEncodedReverseSolidusHandling())
                .isEqualToIgnoringCase("passThrough");
    }

    @Test
    void errorValveWritesJsonContract() throws Exception {
        WebServerErrorConfig.JsonErrorReportValve valve =
                new WebServerErrorConfig.JsonErrorReportValve();
        assertThat(valve).isInstanceOf(ErrorReportValve.class);
        Request request = mock(Request.class);
        Response response = mock(Response.class);
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        jakarta.servlet.ServletOutputStream out =
                new jakarta.servlet.ServletOutputStream() {
                    @Override public boolean isReady() { return true; }
                    @Override public void setWriteListener(
                            jakarta.servlet.WriteListener listener) { }
                    @Override public void write(int b) { body.write(b); }
                };
        when(response.getStatus()).thenReturn(400);
        when(response.isCommitted()).thenReturn(false);
        when(response.getOutputStream()).thenReturn(out);
        valve.report(request, response, null);
        assertThat(body.toString(java.nio.charset.StandardCharsets.UTF_8))
                .contains("\"errorCode\":\"INVALID_REQUEST\"")
                .doesNotContain("<!doctype html>");
    }

    @Test
    void contentCapFitsThousandPlanItems() throws Exception {
        // adv-3: 1000 human tasks serialize to ~155k chars.
        Class<?> service = Class.forName(
                "com.example.spike.engineshared.application"
                        + ".ModelingDefinitionService");
        Field content = service.getDeclaredField("MAX_CONTENT_LENGTH");
        Field xml = service.getDeclaredField("MAX_XML_LENGTH");
        content.setAccessible(true);
        xml.setAccessible(true);
        assertThat(content.getInt(null)).isGreaterThan(200_000);
        assertThat(xml.getInt(null)).isGreaterThan(200_000);
    }
}
