package com.example.spike.cmmn.application;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.example.spike.engineshared.api.ErrorCodes;
import com.example.spike.engineshared.api.EngineDefinition;
import com.example.spike.engineshared.api.EngineException;
import com.example.spike.engineshared.api.JsonNodes;
import tools.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

/**
 * Enforces the case data contract at start time: the variables declared
 * in the editor content ({@code variables:[{name,type,required}]}) and
 * the {@code dataContract} string ({@code name:type*} entries, {@code *}
 * = required) in content/caseProps or as an XML attribute. A required
 * variable that is missing or null, and any declared variable whose
 * value does not match its declared type, blocks the start with 422
 * naming every offending variable, instead of failing later inside a
 * sentry expression. Undeclared variables are accepted (the contract
 * declares what the case needs, not an allow-list).
 */
@Component
public class CaseDataContractEnforcer {

    private static final Pattern XML_CONTRACT = Pattern.compile(
            "dataContract\\s*=\\s*\"([^\"]*)\"");

    /** One declared contract variable. */
    record ContractVariable(String name, String type, boolean required) {
    }

    /** Throws 422 listing every contract violation in the start variables. */
    public void enforce(EngineDefinition definition,
                        Map<String, Object> variables) {
        Map<String, ContractVariable> contract = contract(definition);
        if (contract.isEmpty()) {
            return;
        }
        Map<String, Object> values = variables == null ? Map.of() : variables;
        List<String> problems = new ArrayList<>();
        for (ContractVariable variable : contract.values()) {
            boolean present = values.containsKey(variable.name())
                    && values.get(variable.name()) != null;
            if (!present) {
                if (variable.required()) {
                    problems.add("'" + variable.name()
                            + "' is required (type " + typeLabel(variable)
                            + ") but was not provided");
                }
                continue;
            }
            if (!typeMatches(variable.type(), values.get(variable.name()))) {
                problems.add("'" + variable.name() + "' must be of type "
                        + typeLabel(variable) + " but was "
                        + valueKind(values.get(variable.name())));
            }
        }
        if (!problems.isEmpty()) {
            throw new EngineException(ErrorCodes.START_FAILED, 422,
                    "Case start blocked for '" + definition.key()
                            + "': data contract violated: "
                            + String.join("; ", problems));
        }
    }

    /** Declared contract variables by name, merging all declaration forms. */
    Map<String, ContractVariable> contract(EngineDefinition definition) {
        Map<String, ContractVariable> contract = new LinkedHashMap<>();
        JsonNode content = definition == null ? null : definition.content();
        JsonNode variables = JsonNodes.array(content, "variables");
        if (variables != null) {
            for (JsonNode variable : variables) {
                if (variable.isString()) {
                    addEntry(contract, variable.asString());
                } else {
                    String name = JsonNodes.text(variable, "name");
                    if (name != null && !name.isBlank()) {
                        boolean required = variable.hasNonNull("required")
                                && variable.get("required").asBoolean(false);
                        merge(contract, new ContractVariable(name.trim(),
                                JsonNodes.text(variable, "type"), required));
                    }
                }
            }
        }
        String text = JsonNodes.text(content, "dataContract");
        if (text == null && content != null && content.hasNonNull("caseProps")) {
            text = JsonNodes.text(content.get("caseProps"), "dataContract");
        }
        addEntries(contract, text);
        if (definition != null && definition.xml() != null) {
            Matcher matcher = XML_CONTRACT.matcher(definition.xml());
            if (matcher.find()) {
                addEntries(contract, matcher.group(1));
            }
        }
        return contract;
    }

    private void addEntries(Map<String, ContractVariable> contract,
                            String text) {
        if (text == null) {
            return;
        }
        for (String entry : text.split("[;\\n]")) {
            if (!entry.isBlank()) {
                addEntry(contract, entry.trim());
            }
        }
    }

    private void addEntry(Map<String, ContractVariable> contract,
                          String entry) {
        String trimmed = entry.trim();
        boolean required = trimmed.endsWith("*");
        String body = required
                ? trimmed.substring(0, trimmed.length() - 1) : trimmed;
        String[] parts = body.split(":", 2);
        String name = parts[0].trim();
        if (!name.isEmpty()) {
            merge(contract, new ContractVariable(name,
                    parts.length > 1 ? parts[1].trim() : null, required));
        }
    }

    /** Later declarations only strengthen: required wins, type fills in. */
    private void merge(Map<String, ContractVariable> contract,
                       ContractVariable next) {
        ContractVariable existing = contract.get(next.name());
        if (existing == null) {
            contract.put(next.name(), next);
            return;
        }
        contract.put(next.name(), new ContractVariable(next.name(),
                existing.type() != null && !existing.type().isBlank()
                        ? existing.type() : next.type(),
                existing.required() || next.required()));
    }

    private boolean typeMatches(String type, Object value) {
        if (type == null || type.isBlank()) {
            return true;
        }
        return switch (type.toLowerCase(Locale.ROOT)) {
            case "string" -> value instanceof String;
            case "number", "double" -> value instanceof Number;
            case "integer", "long" -> value instanceof Number number
                    && number.doubleValue() == Math.rint(number.doubleValue());
            case "boolean" -> value instanceof Boolean;
            case "date", "datetime" -> value instanceof String
                    || value instanceof java.util.Date
                    || value instanceof java.time.temporal.TemporalAccessor;
            case "object" -> value instanceof Map;
            case "array" -> value instanceof Iterable
                    || value.getClass().isArray();
            default -> true;
        };
    }

    private String typeLabel(ContractVariable variable) {
        return variable.type() == null || variable.type().isBlank()
                ? "any" : variable.type();
    }

    private String valueKind(Object value) {
        if (value instanceof String text) {
            return "a string ('" + text + "')";
        }
        if (value instanceof Number) {
            return "a number (" + value + ")";
        }
        if (value instanceof Boolean) {
            return "a boolean (" + value + ")";
        }
        if (value instanceof Map) {
            return "an object";
        }
        if (value instanceof Iterable) {
            return "an array";
        }
        return "an unsupported value";
    }
}
