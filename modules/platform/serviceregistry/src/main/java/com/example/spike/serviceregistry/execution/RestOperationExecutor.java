package com.example.spike.serviceregistry.execution;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.serviceregistry.api.ErrorCodes;
import com.example.spike.serviceregistry.api.ErrorMapping;
import com.example.spike.serviceregistry.api.ServiceDefinition;
import com.example.spike.serviceregistry.api.ServiceRegistryException;
import com.example.spike.serviceregistry.api.ServiceTypes;
import com.example.spike.web.api.EgressTarget;
import com.example.spike.web.api.HttpTransport;
import com.example.spike.web.api.HttpConstants;
import tools.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

/** Executes REST operations: path/query/header/body templating, auth, error mapping. */
@Component
public class RestOperationExecutor implements OperationExecutor {

    private final HttpTransport transport;
    private final AuthApplier authApplier;
    private final TemplateRenderer templateRenderer;
    private final PayloadParser payloadParser;
    private final SsrfGuard ssrfGuard;
    private final UrlCodec urlCodec;

    public RestOperationExecutor(HttpTransport transport, AuthApplier authApplier,
                                 TemplateRenderer templateRenderer, PayloadParser payloadParser,
                                 SsrfGuard ssrfGuard, UrlCodec urlCodec) {
        this.transport = transport;
        this.authApplier = authApplier;
        this.templateRenderer = templateRenderer;
        this.payloadParser = payloadParser;
        this.ssrfGuard = ssrfGuard;
        this.urlCodec = urlCodec;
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
        EgressTarget target = ssrfGuard.check(url);
        Map<String, String> headers = buildHeaders(definition, operation, inputs, url);
        String body = operation.bodyTemplate() == null ? null : templateRenderer.render(operation.bodyTemplate(), inputs);
        if (body != null && !headers.containsKey(HttpConstants.CONTENT_TYPE)) {
            headers.put(HttpConstants.CONTENT_TYPE, HttpConstants.APPLICATION_JSON);
        }
        String method = operation.method() == null ? HttpMethods.GET : operation.method().toUpperCase();
        HttpTransport.Response response;
        try {
            response = transport.send(target, method, headers, body);
        } catch (Exception e) {
            throw new ServiceRegistryException(ErrorCodes.SERVICE_CALL_FAILED, 0,
                    "Call to " + definition.key() + " failed: " + e);
        }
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
