package com.example.spike.serviceregistry.execution;

import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

/** Renders {{variable}} and ${variable} placeholders from input values. */
@Component
public class TemplateRenderer {

    private static final Pattern TEMPLATE =
            Pattern.compile("\\{\\{\\s*([A-Za-z0-9_.]+)\\s*}}|\\$\\{\\s*([A-Za-z0-9_.]+)\\s*}");

    public String render(String template, Map<String, Object> inputs) {
        if (template == null) {
            return null;
        }
        Matcher matcher = TEMPLATE.matcher(template);
        StringBuilder out = new StringBuilder();
        while (matcher.find()) {
            String name = matcher.group(1) != null ? matcher.group(1) : matcher.group(2);
            Object value = inputs.get(name);
            matcher.appendReplacement(out, Matcher.quoteReplacement(value == null ? "" : String.valueOf(value)));
        }
        matcher.appendTail(out);
        return out.toString();
    }
}
