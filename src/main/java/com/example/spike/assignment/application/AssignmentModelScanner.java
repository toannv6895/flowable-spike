package com.example.spike.assignment.application;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.example.spike.assignment.api.AssignmentModels.AssignmentTarget;
import com.example.spike.assignment.domain.AssignmentDefaults;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

/**
 * Extracts assignment/authority configuration the editor writes into a
 * modeling definition: {@code assignmentTarget} objects and
 * {@code assignmentTargets} arrays anywhere in the content JSON (node
 * props), plus {@code sr:reference assignmentTarget="{...json...}"}
 * attributes in the XML. Identical targets written to both places are
 * de-duplicated. Authority config problems (enforce without an amount
 * variable) are reported as warnings — the default amount variables may
 * still apply.
 */
@Component
public class AssignmentModelScanner {

    private static final Pattern XML_TARGET_ATTRIBUTE = Pattern.compile(
            "assignmentTarget\\s*=\\s*\"([^\"]*)\"");
    private static final Pattern XML_AUTHORITY_ENFORCE = Pattern.compile(
            "authorityEnforce\\s*=\\s*\"true\"");

    public record ScanResult(List<AssignmentTarget> targets, List<String> warnings) {
        public boolean isEmpty() {
            return targets.isEmpty() && warnings.isEmpty();
        }
    }

    private final AssignmentTargetService targetService;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public AssignmentModelScanner(AssignmentTargetService targetService) {
        this.targetService = targetService;
    }

    public ScanResult scan(JsonNode content, String xml) {
        Map<String, AssignmentTarget> targets = new LinkedHashMap<>();
        List<String> warnings = new ArrayList<>();
        scanContent(content, targets, warnings);
        scanXml(xml, targets, warnings);
        return new ScanResult(new ArrayList<>(targets.values()), warnings);
    }

    private void scanContent(JsonNode node, Map<String, AssignmentTarget> targets,
                             List<String> warnings) {
        if (node == null || node.isNull()) {
            return;
        }
        if (node.isObject()) {
            JsonNode single = node.get(AssignmentDefaults.ATTR_ASSIGNMENT_TARGET);
            if (single != null && single.isObject()) {
                addTarget(single, targets);
            } else if (single != null && single.isString()) {
                addTargetJson(single.asString(), targets, warnings);
            }
            JsonNode many = node.get("assignmentTargets");
            if (many != null && many.isArray()) {
                many.forEach(item -> {
                    if (item.isObject()) {
                        addTarget(item, targets);
                    }
                });
            }
            if (truthy(node.get(AssignmentDefaults.ATTR_AUTHORITY_ENFORCE))
                    && !hasText(node, AssignmentDefaults.ATTR_AUTHORITY_AMOUNT_VARIABLE)
                    && !hasText(node, AssignmentDefaults.VAR_AUTHORITY_AMOUNT_VARIABLE)) {
                warnings.add("authorityEnforce is on without authorityAmountVariable; "
                        + "the amount/loanAmount variable will be used");
            }
            node.properties().forEach(entry -> scanContent(entry.getValue(), targets,
                    warnings));
        } else if (node.isArray()) {
            node.forEach(item -> scanContent(item, targets, warnings));
        }
    }

    private void scanXml(String xml, Map<String, AssignmentTarget> targets,
                         List<String> warnings) {
        if (xml == null || xml.isBlank()) {
            return;
        }
        Matcher matcher = XML_TARGET_ATTRIBUTE.matcher(xml);
        while (matcher.find()) {
            addTargetJson(unescapeXml(matcher.group(1)), targets, warnings);
        }
        if (XML_AUTHORITY_ENFORCE.matcher(xml).find()
                && !xml.contains(AssignmentDefaults.ATTR_AUTHORITY_AMOUNT_VARIABLE)) {
            warnings.add("sr:reference authorityEnforce is on without "
                    + "authorityAmountVariable; the amount/loanAmount variable "
                    + "will be used");
        }
    }

    private void addTarget(JsonNode node, Map<String, AssignmentTarget> targets) {
        AssignmentTarget target = targetService.parseTarget(node);
        if (target != null) {
            targets.putIfAbsent(targetService.targetJson(target), target);
        }
    }

    private void addTargetJson(String json, Map<String, AssignmentTarget> targets,
                               List<String> warnings) {
        if (json == null || json.isBlank()) {
            return;
        }
        try {
            addTarget(objectMapper.readTree(json), targets);
        } catch (Exception e) {
            warnings.add("assignmentTarget is not valid JSON: " + e.getMessage());
        }
    }

    private boolean truthy(JsonNode node) {
        return node != null && (node.isBoolean() && node.asBoolean()
                || node.isString() && "true".equalsIgnoreCase(node.asString().trim()));
    }

    private boolean hasText(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value != null && value.isString() && !value.asString().isBlank();
    }

    private String unescapeXml(String value) {
        return value.replace("&quot;", "\"")
                .replace("&apos;", "'")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&amp;", "&");
    }
}
