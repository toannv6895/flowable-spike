package com.example.spike.notification.application;

import java.util.Map;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

/**
 * Renders {@code ${variable}} / {@code ${a.b}} placeholders in email and
 * document templates from execution variables (dotted paths walk maps). A
 * missing variable renders as empty text: templates are author-facing
 * content, and a blank beats leaking the raw placeholder into a sent mail.
 * Callers that must not proceed on a blank result (the email recipient)
 * check the rendered value themselves.
 */
@Component
public class NotificationTemplateRenderer {

    private static final Pattern PLACEHOLDER =
            Pattern.compile("\\$\\{\\s*([A-Za-z_]\\w*(?:\\.[A-Za-z_]\\w*)*)\\s*}");

    public String render(String template, Map<String, Object> variables) {
        return render(template, name -> variables == null
                ? null : variables.get(name));
    }

    public String render(String template, Function<String, Object> lookup) {
        if (template == null) {
            return null;
        }
        Matcher matcher = PLACEHOLDER.matcher(template);
        StringBuilder out = new StringBuilder();
        while (matcher.find()) {
            Object value = resolve(matcher.group(1), lookup);
            matcher.appendReplacement(out, Matcher.quoteReplacement(
                    value == null ? "" : String.valueOf(value)));
        }
        matcher.appendTail(out);
        return out.toString();
    }

    /** Resolves one dotted path; null when any step is missing. */
    public Object resolve(String path, Function<String, Object> lookup) {
        if (path == null || path.isBlank()) {
            return null;
        }
        String[] parts = path.trim().split("\\.");
        Object current = lookup.apply(parts[0]);
        for (int i = 1; i < parts.length && current != null; i++) {
            current = current instanceof Map<?, ?> map
                    ? map.get(parts[i]) : null;
        }
        return current;
    }

    /** True when the whole string is one closed ${...} placeholder. */
    public boolean isPlaceholder(String value) {
        return value != null && PLACEHOLDER.matcher(value.trim()).matches();
    }

    /** Inner path of a whole-string placeholder, or null. */
    public String placeholderPath(String value) {
        if (value == null) {
            return null;
        }
        Matcher matcher = PLACEHOLDER.matcher(value.trim());
        return matcher.matches() ? matcher.group(1) : null;
    }
}
