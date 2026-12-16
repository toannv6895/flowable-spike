package com.example.spike.modeling.application;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import tools.jackson.databind.ObjectMapper;
import org.flowable.cmmn.api.delegate.DelegatePlanItemInstance;
import org.flowable.cmmn.api.delegate.PlanItemJavaDelegate;
import org.flowable.engine.delegate.BpmnError;
import org.flowable.engine.delegate.DelegateExecution;
import org.flowable.engine.delegate.JavaDelegate;
import org.springframework.stereotype.Component;

/**
 * Real HTTP task for BPMN and CMMN models. Deploy compiles a modeled
 * {@code flowable:type="http"} task to
 * {@code delegateExpression="${modelingHttpTask}"} (see
 * {@link HttpTaskCompiler}); the Flowable field extensions the editor
 * emits stay the configuration:
 * {@code requestMethod}, {@code requestUrl}, {@code requestHeaders}
 * (one {@code Name: value} per line), {@code requestBody}, plus
 * optional {@code responseVariableName} / {@code resultVariable} and
 * {@code statusVariable}. {@code ${variable}} placeholders in URL,
 * headers and body are substituted from the execution variables
 * (dotted paths into maps; a missing variable is an error, never a
 * silent blank). The call itself goes through
 * {@link ModelingHttpTransport} (SSRF allowlist, timeout, size cap).
 *
 * <p>On a 2xx/3xx response the body is stored JSON-parsed when it
 * parses, otherwise as text: into {@code responseVariableName} when
 * configured, else {@code httpResponseBody}; the status goes to
 * {@code statusVariable} or {@code httpStatus}. A 4xx/5xx response
 * fails the task — in BPMN as {@code BpmnError("HTTP_<status>")} so a
 * boundary error event can catch it, in CMMN as a runtime exception
 * that fails the plan item. The same {@link #executeHttp} entry point
 * backs simulation, so a simulated HTTP node makes the identical call.
 */
@Component("modelingHttpTask")
public class ModelingHttpTask implements JavaDelegate, PlanItemJavaDelegate {

    /** One HTTP call configuration, from model fields or simulation. */
    public record HttpConfig(String method, String url, String headers,
                             String body, String responseVariable,
                             String statusVariable) {
    }

    public record HttpResult(int status, Object body, String rawBody) {
    }

    private static final Pattern PLACEHOLDER =
            Pattern.compile("\\$\\{\\s*([A-Za-z_]\\w*(?:\\.[A-Za-z_]\\w*)*)\\s*}");

    private final ModelingHttpTransport transport;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public ModelingHttpTask(ModelingHttpTransport transport) {
        this.transport = transport;
    }

    @Override
    public void execute(DelegateExecution execution) {
        Map<String, String> fields = new LinkedHashMap<>();
        // flowable:field extensions are parsed into fieldExtensions,
        // not generic extension elements, on service tasks.
        if (execution.getCurrentFlowElement()
                instanceof org.flowable.bpmn.model.TaskWithFieldExtensions task) {
            task.getFieldExtensions().forEach(field -> fields.put(
                    field.getFieldName(), firstNonBlank(
                            field.getExpression(), field.getStringValue())));
        }
        execution.getCurrentFlowElement().getExtensionElements()
                .forEach((name, elements) -> elements.forEach(element -> {
                    if ("field".equals(name)
                            || "field".equals(element.getName())) {
                        fields.put(attribute(element.getAttributes(), "name"),
                                firstNonBlank(
                                        attribute(element.getAttributes(),
                                                "expression"),
                                        attribute(element.getAttributes(),
                                                "stringValue"),
                                        element.getElementText()));
                    }
                }));
        try {
            run(fields, execution::getVariable, execution::setVariable);
        } catch (HttpTaskException e) {
            throw new BpmnError(e.errorCode(), e.getMessage());
        }
    }

    @Override
    public void execute(DelegatePlanItemInstance planItemInstance) {
        Map<String, String> fields = new LinkedHashMap<>();
        if (planItemInstance.getPlanItemDefinition()
                instanceof org.flowable.cmmn.model.TaskWithFieldExtensions task) {
            task.getFieldExtensions().forEach(field -> fields.put(
                    field.getFieldName(), firstNonBlank(
                            field.getExpression(), field.getStringValue())));
        }
        planItemInstance.getPlanItemDefinition().getExtensionElements()
                .forEach((name, elements) -> elements.forEach(element -> {
                    if ("field".equals(name)
                            || "field".equals(element.getName())) {
                        fields.put(cmmnAttribute(element, "name"),
                                firstNonBlank(cmmnAttribute(element,
                                                "expression"),
                                        cmmnAttribute(element, "stringValue"),
                                        element.getElementText()));
                    }
                }));
        run(fields, planItemInstance::getVariable,
                planItemInstance::setVariable);
    }

    private void run(Map<String, String> fields,
                     Function<String, Object> reader,
                     BiConsumer<String, Object> writer) {
        HttpConfig config = new HttpConfig(
                fields.getOrDefault("requestMethod", "GET"),
                fields.get("requestUrl"),
                fields.get("requestHeaders"),
                fields.get("requestBody"),
                firstNonBlank(fields.get("responseVariableName"),
                        fields.get("resultVariable")),
                fields.get("statusVariable"));
        Map<String, Object> variables = new LinkedHashMap<>();
        // Placeholder lookup reads through the execution on demand.
        HttpResult result = executeHttp(config, name -> {
            Object value = variables.computeIfAbsent(name, reader);
            return value;
        });
        writer.accept(config.statusVariable() == null
                ? "httpStatus" : config.statusVariable(), result.status());
        writer.accept(config.responseVariable() == null
                ? "httpResponseBody" : config.responseVariable(),
                result.body());
    }

    /**
     * Executes one HTTP call with placeholder substitution against
     * {@code variableReader} (top-level variable names). Throws
     * {@link HttpTaskException} on a missing URL/variable, a transport
     * failure (incl. SSRF refusal) or a 4xx/5xx status.
     */
    public HttpResult executeHttp(HttpConfig config,
                                  Function<String, Object> variableReader) {
        if (config.url() == null || config.url().isBlank()) {
            throw new HttpTaskException("HTTP_URL_MISSING",
                    "HTTP task has no requestUrl");
        }
        String url = substitute(config.url(), variableReader);
        String body = config.body() == null ? null
                : substitute(config.body(), variableReader);
        Map<String, String> headers = parseHeaders(
                config.headers() == null ? null
                        : substitute(config.headers(), variableReader));
        ModelingHttpTransport.Response response;
        try {
            response = transport.send(
                    config.method() == null ? "GET" : config.method(),
                    url, headers, body);
        } catch (IOException e) {
            throw new HttpTaskException("HTTP_CALL_FAILED",
                    "HTTP task call to " + url + " failed: "
                            + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new HttpTaskException("HTTP_CALL_FAILED",
                    "HTTP task call to " + url + " was interrupted");
        }
        if (response.status() >= 400) {
            throw new HttpTaskException("HTTP_" + response.status(),
                    "HTTP task call to " + url + " returned "
                            + response.status() + ": "
                            + abbreviate(response.body()));
        }
        return new HttpResult(response.status(), parseBody(response.body()),
                response.body());
    }

    /** {@code Name: value} lines (also {@code Name=value}) to a map. */
    Map<String, String> parseHeaders(String text) {
        Map<String, String> headers = new LinkedHashMap<>();
        if (text == null || text.isBlank()) {
            return headers;
        }
        for (String line : text.split("\\R")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            int colon = trimmed.indexOf(':');
            int equals = trimmed.indexOf('=');
            int split = colon > 0 ? colon : equals;
            if (split <= 0) {
                throw new HttpTaskException("HTTP_HEADERS_INVALID",
                        "HTTP header line '" + trimmed
                                + "' is not 'Name: value'");
            }
            headers.put(trimmed.substring(0, split).trim(),
                    trimmed.substring(split + 1).trim());
        }
        return headers;
    }

    private String substitute(String text,
                              Function<String, Object> variableReader) {
        Matcher matcher = PLACEHOLDER.matcher(text);
        StringBuilder result = new StringBuilder();
        while (matcher.find()) {
            String path = matcher.group(1);
            String[] parts = path.split("\\.");
            Object value = variableReader.apply(parts[0]);
            for (int i = 1; i < parts.length && value != null; i++) {
                value = value instanceof Map<?, ?> map
                        ? map.get(parts[i]) : null;
            }
            if (value == null) {
                throw new HttpTaskException("HTTP_VARIABLE_MISSING",
                        "HTTP task placeholder ${" + path
                                + "} has no variable value");
            }
            matcher.appendReplacement(result,
                    Matcher.quoteReplacement(String.valueOf(value)));
        }
        matcher.appendTail(result);
        return result.toString();
    }

    private Object parseBody(String body) {
        if (body == null || body.isBlank()) {
            return body;
        }
        try {
            return objectMapper.readValue(body, Object.class);
        } catch (Exception e) {
            return body;
        }
    }

    private String abbreviate(String body) {
        if (body == null) {
            return "";
        }
        return body.length() <= 200 ? body : body.substring(0, 200) + "...";
    }

    private String attribute(
            Map<String, List<org.flowable.bpmn.model.ExtensionAttribute>>
                    attributes, String name) {
        if (attributes == null) {
            return null;
        }
        List<org.flowable.bpmn.model.ExtensionAttribute> values =
                attributes.get(name);
        return values == null || values.isEmpty() ? null
                : values.get(0).getValue();
    }

    private String cmmnAttribute(
            org.flowable.cmmn.model.ExtensionElement element, String name) {
        List<org.flowable.cmmn.model.ExtensionAttribute> values =
                element.getAttributes() == null ? null
                        : element.getAttributes().get(name);
        return values == null || values.isEmpty() ? null
                : values.get(0).getValue();
    }

    private String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return null;
    }

    /** HTTP task failure with a stable error code for boundary events. */
    public static final class HttpTaskException extends RuntimeException {
        private final String errorCode;

        public HttpTaskException(String errorCode, String message) {
            super(message);
            this.errorCode = errorCode;
        }

        public String errorCode() {
            return errorCode;
        }
    }
}
