package com.example.spike.engineshared.application;

import com.example.spike.engineshared.api.EngineDefaults;
import com.example.spike.engineshared.api.RecordActionExtension;
import com.example.spike.engineshared.api.RecordActionPort;
import com.example.spike.engineshared.api.RecordPortException;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.flowable.bpmn.model.ExtensionElement;
import org.flowable.cmmn.api.delegate.DelegatePlanItemInstance;
import org.flowable.cmmn.api.delegate.PlanItemJavaDelegate;
import org.flowable.engine.delegate.BpmnError;
import org.flowable.engine.delegate.DelegateExecution;
import org.flowable.engine.delegate.JavaDelegate;
import org.springframework.stereotype.Component;

/**
 * Delegate field-first lát B2 (ADR-0009) cho BPMN serviceTask và
 * CMMN service task mang {@code sr:recordAction}: đọc field
 * actionKey/targetVariable/inputVariables/resultVariable/
 * idempotency, gọi {@link RecordActionPort} với tenant của
 * execution/case. Movement/rollup nằm trong bước khai báo của
 * hành động; delegate không có đường ghi riêng.
 *
 * <p>Fail-closed: thiếu extension/actionKey, biến đích/đầu vào
 * thiếu hoặc không phải UUID, placeholder idempotency không
 * resolve được đều lỗi rõ; BPMN ném {@code BpmnError} cùng mã để
 * boundary error bắt được, CMMN ném {@link RecordPortException}.
 */
@Component("recordActionTask")
public class RecordActionTask implements JavaDelegate,
        PlanItemJavaDelegate {

    private static final Pattern PLACEHOLDER =
            Pattern.compile("\\{([^{}]+)}");

    private final RecordActionPort port;

    public RecordActionTask(RecordActionPort port) {
        this.port = port;
    }

    @Override
    public void execute(DelegateExecution execution) {
        try {
            run(config(execution.getCurrentFlowElement()
                            .getExtensionElements()),
                    tenant(execution.getTenantId()),
                    execution.getProcessInstanceId(),
                    null,
                    execution.getCurrentActivityId(),
                    execution.getId(), null,
                    execution::getVariable,
                    execution::setVariable);
        } catch (RecordPortException e) {
            throw new BpmnError(e.code(), e.getMessage());
        }
    }

    @Override
    public void execute(DelegatePlanItemInstance planItem) {
        Map<String, List<Map<String, String>>> extensions =
                new LinkedHashMap<>();
        planItem.getPlanItemDefinition().getExtensionElements()
                .forEach((name, elements) -> extensions.put(name,
                        elements.stream().map(element -> {
                            Map<String, String> attributes =
                                    new LinkedHashMap<>();
                            element.getAttributes().forEach(
                                    (attrName, attrs) -> {
                                        if (!attrs.isEmpty()) {
                                            attributes.put(attrName,
                                                    attrs.get(0)
                                                            .getValue());
                                        }
                                    });
                            return attributes;
                        }).toList()));
        run(configFromMaps(extensions),
                tenant(planItem.getTenantId()),
                null,
                planItem.getCaseInstanceId(),
                planItem.getPlanItemDefinitionId(),
                null, planItem.getId(),
                planItem::getVariable,
                planItem::setVariable);
    }

    private void run(RecordActionExtension.Config config,
                     String tenantId, String processInstanceId,
                     String caseInstanceId, String activityId,
                     String executionId, String planItemInstanceId,
                     Function<String, Object> reader,
                     BiConsumer<String, Object> writer) {
        if (config == null) {
            throw new RecordPortException(
                    RecordPortException.ACTION_INVALID,
                    "Service task has no record action field");
        }
        List<String> problems =
                RecordActionExtension.problems(config);
        if (!problems.isEmpty()) {
            throw new RecordPortException(
                    RecordPortException.ACTION_INVALID,
                    "Record action field is invalid: "
                            + String.join("; ", problems));
        }
        UUID targetId = null;
        if (config.targetVariable() != null) {
            Object value = reader.apply(config.targetVariable());
            if (value == null) {
                throw new RecordPortException(
                        RecordPortException.ACTION_INVALID,
                        "Target variable '"
                                + config.targetVariable()
                                + "' is missing");
            }
            try {
                targetId = value instanceof UUID uuid ? uuid
                        : UUID.fromString(
                                String.valueOf(value).trim());
            } catch (IllegalArgumentException e) {
                throw new RecordPortException(
                        RecordPortException.ACTION_INVALID,
                        "Target variable '"
                                + config.targetVariable()
                                + "' is not a record id", e);
            }
        }
        Map<String, Object> input = new LinkedHashMap<>();
        for (String name : config.inputVariables()) {
            Object value = reader.apply(name);
            if (value == null) {
                throw new RecordPortException(
                        RecordPortException.ACTION_INVALID,
                        "Input variable '" + name
                                + "' is missing");
            }
            input.put(name, value);
        }
        String template = config.idempotency() != null
                ? config.idempotency()
                : caseInstanceId != null
                        ? "{caseInstanceId}:{activityId}"
                        : "{processInstanceId}:{activityId}";
        String idempotencyKey = resolveTemplate(template,
                processInstanceId, caseInstanceId, activityId,
                executionId, planItemInstanceId, reader);
        String correlationId = processInstanceId != null
                ? processInstanceId : caseInstanceId;
        RecordActionPort.Result result = port.execute(
                new RecordActionPort.Command(tenantId,
                        config.actionKey(), targetId, input,
                        idempotencyKey, correlationId));
        Map<String, Object> outcome = new LinkedHashMap<>();
        outcome.put("executionId", result.executionId());
        outcome.put("actionKey", result.actionKey());
        outcome.put("actionVersion", result.actionVersion());
        outcome.put("replayed", result.replayed());
        outcome.put("targetTypeKey", result.targetTypeKey());
        outcome.put("targetRecordId", result.targetRecordId());
        outcome.put("createdIds", result.createdIds());
        outcome.put("updatedIds", result.updatedIds());
        outcome.put("deletedIds", result.deletedIds());
        writer.accept(config.effectiveResultVariable(), outcome);
    }

    private String resolveTemplate(String template,
                                   String processInstanceId,
                                   String caseInstanceId,
                                   String activityId,
                                   String executionId,
                                   String planItemInstanceId,
                                   Function<String, Object> reader) {
        Matcher matcher = PLACEHOLDER.matcher(template);
        StringBuilder resolved = new StringBuilder();
        while (matcher.find()) {
            String name = matcher.group(1).trim();
            String value = switch (name) {
                case "processInstanceId" -> processInstanceId;
                case "caseInstanceId" -> caseInstanceId;
                case "activityId" -> activityId;
                case "executionId" -> executionId;
                case "planItemInstanceId" -> planItemInstanceId;
                default -> name.startsWith("var:")
                        ? stringValue(reader.apply(
                                name.substring(4)))
                        : null;
            };
            if (value == null || value.isBlank()) {
                throw new RecordPortException(
                        RecordPortException.ACTION_INVALID,
                        "Idempotency placeholder '{" + name
                                + "}' cannot be resolved");
            }
            matcher.appendReplacement(resolved,
                    Matcher.quoteReplacement(value.trim()));
        }
        matcher.appendTail(resolved);
        String key = resolved.toString().trim();
        if (key.isEmpty() || key.length() > 512) {
            throw new RecordPortException(
                    RecordPortException.ACTION_INVALID,
                    "Idempotency key is empty or too long");
        }
        return key;
    }

    private String stringValue(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private String tenant(String tenantId) {
        return tenantId == null || tenantId.isBlank()
                ? EngineDefaults.DEFAULT_TENANT : tenantId;
    }

    private RecordActionExtension.Config config(
            Map<String, List<ExtensionElement>> extensions) {
        Map<String, List<Map<String, String>>> maps =
                new LinkedHashMap<>();
        extensions.forEach((name, elements) -> maps.put(name,
                elements.stream().map(element -> {
                    Map<String, String> attributes =
                            new LinkedHashMap<>();
                    element.getAttributes().forEach(
                            (attrName, attrs) -> {
                                if (!attrs.isEmpty()) {
                                    attributes.put(attrName,
                                            attrs.get(0).getValue());
                                }
                            });
                    return attributes;
                }).toList()));
        return configFromMaps(maps);
    }

    private RecordActionExtension.Config configFromMaps(
            Map<String, List<Map<String, String>>> extensions) {
        List<Map<String, String>> elements =
                extensions.get(RecordActionExtension.ELEMENT);
        if (elements == null || elements.isEmpty()) {
            return null;
        }
        if (elements.size() > 1) {
            throw new RecordPortException(
                    RecordPortException.ACTION_INVALID,
                    "Service task carries more than one record "
                            + "action field");
        }
        return RecordActionExtension.fromAttributes(
                elements.get(0));
    }
}
