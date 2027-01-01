package com.example.spike.design.application;

import java.util.List;
import java.util.Map;

import org.flowable.bpmn.model.ExtensionElement;
import org.flowable.cmmn.api.delegate.DelegatePlanItemInstance;
import org.flowable.cmmn.api.delegate.PlanItemJavaDelegate;
import org.flowable.engine.delegate.BpmnError;
import org.flowable.engine.delegate.DelegateExecution;
import org.flowable.engine.delegate.JavaDelegate;
import org.springframework.stereotype.Component;

/** Generate Sequence task delegate (BPMN + CMMN). */
@Component("sequenceTask")
public class SequenceTaskDelegate implements JavaDelegate,
        PlanItemJavaDelegate {

    private final SequenceService sequences;

    SequenceTaskDelegate(SequenceService sequences) {
        this.sequences = sequences;
    }

    @Override
    public void execute(DelegateExecution execution) {
        try {
            run(execution.getTenantId(),
                    execution.getCurrentFlowElement()
                            .getExtensionElements(),
                    execution::getVariable, execution::setVariable);
        } catch (RuntimeException e) {
            throw new BpmnError("SEQUENCE_ALLOCATION_FAILED",
                    e.getMessage());
        }
    }

    @Override
    public void execute(DelegatePlanItemInstance planItem) {
        // CMMN extension elements are a distinct model type; copy
        // name/attributes into the BPMN shape the runner reads.
        Map<String, List<ExtensionElement>> normalised =
                new java.util.HashMap<>();
        planItem.getPlanItemDefinition().getExtensionElements()
                .forEach((name, elements) -> normalised.put(name,
                        elements.stream().map(e -> {
                            ExtensionElement copy =
                                    new ExtensionElement();
                            copy.setName(e.getName());
                            copy.setElementText(e.getElementText());
                            e.getAttributes().forEach(
                                    (attrName, attrs) -> attrs
                                            .forEach(attr -> {
                                                var copyAttr =
                                                        new org.flowable.bpmn.model.ExtensionAttribute();
                                                copyAttr.setName(
                                                        attr.getName());
                                                copyAttr.setValue(
                                                        attr.getValue());
                                                copy.addAttribute(
                                                        copyAttr);
                                            }));
                            return copy;
                        }).toList()));
        run(planItem.getTenantId(), normalised,
                planItem::getVariable, planItem::setVariable);
    }

    private void run(String tenantId,
                     Map<String, List<ExtensionElement>> extensions,
                     java.util.function.Function<String, Object> reader,
                     java.util.function.BiConsumer<String, Object>
                             writer) {
        ExtensionElement element = null;
        if (extensions != null) {
            for (var entry : extensions.entrySet()) {
                if (entry.getKey().endsWith("sequence")
                        && !entry.getValue().isEmpty()) {
                    element = entry.getValue().get(0);
                    break;
                }
            }
        }
        if (element == null) {
            throw new IllegalStateException(
                    "Generate Sequence task is not configured");
        }
        String key = attribute(element, "key");
        String variable = attribute(element, "variable");
        if (key == null || variable == null
                || !variable.matches("[A-Za-z_]\\w*")) {
            throw new IllegalStateException(
                    "Generate Sequence task needs key and variable");
        }
        String scopeVariable = attribute(element, "scopeVariable");
        String scope = null;
        if (scopeVariable != null) {
            Object value = reader.apply(scopeVariable);
            scope = value == null ? null : String.valueOf(value);
        }
        boolean formatted = !"false".equalsIgnoreCase(
                attribute(element, "formatted"));
        var allocation = sequences.nextRequired(tenantId, key, scope);
        writer.accept(variable, formatted
                ? allocation.formattedValue() : allocation.value());
    }

    private String attribute(ExtensionElement element, String name) {
        var attrs = element.getAttributes().get(name);
        if (attrs == null || attrs.isEmpty()) {
            return null;
        }
        String value = attrs.get(0).getValue();
        return value == null || value.isBlank() ? null : value.trim();
    }
}
