package com.example.spike.eventregistry.engine;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import com.example.spike.eventregistry.application.EventRuntimeService;
import com.example.spike.eventregistry.domain.EventDefaults;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import org.flowable.bpmn.model.ExtensionElement;
import org.flowable.cmmn.api.delegate.DelegatePlanItemInstance;
import org.flowable.cmmn.api.delegate.PlanItemJavaDelegate;
import org.flowable.engine.delegate.DelegateExecution;
import org.flowable.engine.delegate.JavaDelegate;
import org.springframework.stereotype.Component;

/**
 * Send-event task usable from BPMN and CMMN: publishes an event to an
 * outbound (internal or REST) channel with variable-to-payload mapping.
 * Modelled with delegateExpression="${internalEventTask}" and extension
 * elements in the evt namespace:
 * <pre>
 * &lt;evt:publish eventKey="loanApproved" channelKey="loanInternalOutbound"/&gt;
 * &lt;evt:mapping&gt;[{"payloadField":"amount","variable":"loanAmount"}]&lt;/evt:mapping&gt;
 * </pre>
 */
@Component("internalEventTask")
public class InternalEventTask implements JavaDelegate, PlanItemJavaDelegate {

    public static final String ELEMENT_PUBLISH = "publish";
    public static final String ELEMENT_MAPPING = "mapping";
    public static final String ATTR_EVENT_KEY = "eventKey";
    public static final String ATTR_CHANNEL_KEY = "channelKey";

    private final EventRuntimeService runtimeService;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public InternalEventTask(EventRuntimeService runtimeService) {
        this.runtimeService = runtimeService;
    }

    @Override
    public void execute(DelegateExecution execution) {
        run(execution.getCurrentFlowElement().getExtensionElements(),
                execution.getTenantId(), execution::getVariable);
    }

    @Override
    public void execute(DelegatePlanItemInstance planItemInstance) {
        Map<String, List<ExtensionElement>> normalised = new LinkedHashMap<>();
        planItemInstance.getPlanItemDefinition().getExtensionElements()
                .forEach((name, elements) -> normalised.put(name, elements.stream().map(e -> {
                    ExtensionElement copy = new ExtensionElement();
                    copy.setName(e.getName());
                    copy.setElementText(e.getElementText());
                    e.getAttributes().forEach((attrName, attrs) -> attrs.forEach(attr -> {
                        var copyAttr = new org.flowable.bpmn.model.ExtensionAttribute();
                        copyAttr.setName(attr.getName());
                        copyAttr.setValue(attr.getValue());
                        copy.addAttribute(copyAttr);
                    }));
                    return copy;
                }).toList()));
        run(normalised, planItemInstance.getTenantId(), planItemInstance::getVariable);
    }

    private void run(Map<String, List<ExtensionElement>> extensions, String tenantId,
                     Function<String, Object> variables) {
        ExtensionElement publish = first(extensions, ELEMENT_PUBLISH);
        if (publish == null) {
            throw new IllegalStateException(
                    "internalEventTask needs an <evt:publish> extension element");
        }
        String eventKey = attribute(publish, ATTR_EVENT_KEY);
        String channelKey = attribute(publish, ATTR_CHANNEL_KEY);
        Map<String, Object> payload = new LinkedHashMap<>();
        ExtensionElement mapping = first(extensions, ELEMENT_MAPPING);
        if (mapping != null && mapping.getElementText() != null
                && !mapping.getElementText().isBlank()) {
            List<Map<String, String>> entries = objectMapper.readValue(
                    mapping.getElementText(), new TypeReference<>() {
                    });
            entries.forEach(entry -> {
                Object value = variables.apply(entry.get("variable"));
                if (value != null) {
                    payload.put(entry.get("payloadField"), value);
                }
            });
        }
        String tenant = tenantId == null || tenantId.isBlank()
                ? EventDefaults.DEFAULT_TENANT : tenantId;
        var result = runtimeService.sendOutbound(tenant, channelKey, eventKey, payload, null,
                "process");
        if (!"SENT".equals(result.status())) {
            throw new IllegalStateException("Publishing " + eventKey + " to " + channelKey
                    + " failed: " + result.error());
        }
    }

    private ExtensionElement first(Map<String, List<ExtensionElement>> extensions, String name) {
        List<ExtensionElement> elements = extensions == null ? null : extensions.get(name);
        return elements == null || elements.isEmpty() ? null : elements.get(0);
    }

    private String attribute(ExtensionElement element, String name) {
        var attributes = element.getAttributes() == null ? null : element.getAttributes().get(name);
        return attributes == null || attributes.isEmpty() ? null : attributes.get(0).getValue();
    }
}
