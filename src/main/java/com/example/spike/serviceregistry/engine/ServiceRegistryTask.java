package com.example.spike.serviceregistry.engine;

import java.util.List;
import java.util.Map;

import com.example.spike.serviceregistry.application.ServiceExecutionService;
import com.example.spike.serviceregistry.domain.ErrorCodes;
import com.example.spike.serviceregistry.domain.ErrorMapping;
import com.example.spike.serviceregistry.domain.ParameterMapping;
import com.example.spike.serviceregistry.domain.ServiceRegistryException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import org.flowable.bpmn.model.ExtensionAttribute;
import org.flowable.bpmn.model.ExtensionElement;
import org.flowable.cmmn.api.delegate.DelegatePlanItemInstance;
import org.flowable.cmmn.api.delegate.PlanItemJavaDelegate;
import org.flowable.engine.delegate.BpmnError;
import org.flowable.engine.delegate.DelegateExecution;
import org.flowable.engine.delegate.JavaDelegate;
import org.springframework.stereotype.Component;

/**
 * Custom Service Registry task, usable from both BPMN and CMMN.
 *
 * Modelled in BPMN/CMMN as a service task with
 * delegateExpression="${serviceRegistryTask}" and extension elements:
 * <pre>
 * &lt;sr:service key="customerService" operation="lookupCustomer"/&gt;
 * &lt;sr:inputMapping&gt;[{"name":"customerId","variable":"customerId"}]&lt;/sr:inputMapping&gt;
 * &lt;sr:outputMapping&gt;[{"path":"risk.tier","variable":"riskTier","missing":"ignore","nullValue":"setToNull"}]&lt;/sr:outputMapping&gt;
 * &lt;sr:errorMapping status="404" errorCode="CUSTOMER_NOT_FOUND"/&gt;
 * </pre>
 */
@Component("serviceRegistryTask")
public class ServiceRegistryTask implements JavaDelegate, PlanItemJavaDelegate {

    private final ServiceExecutionService executor;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public ServiceRegistryTask(ServiceExecutionService executor) {
        this.executor = executor;
    }

    @Override
    public void execute(DelegateExecution execution) {
        Map<String, List<ExtensionElement>> extensions = execution.getCurrentFlowElement().getExtensionElements();
        try {
            run(extensions, execution::getVariable, execution::setVariable);
        } catch (ServiceRegistryException e) {
            // Surface as a BPMN error so boundary error events can catch it.
            throw new BpmnError(e.getErrorCode(), e.getMessage());
        }
    }

    @Override
    public void execute(DelegatePlanItemInstance planItemInstance) {
        Map<String, List<org.flowable.cmmn.model.ExtensionElement>> extensions =
                planItemInstance.getPlanItemDefinition().getExtensionElements();
        // Normalise CMMN extension elements to the BPMN shape used by run().
        Map<String, List<ExtensionElement>> normalised = new java.util.HashMap<>();
        extensions.forEach((name, elements) -> normalised.put(name, elements.stream().map(e -> {
            ExtensionElement copy = new ExtensionElement();
            copy.setName(e.getName());
            copy.setElementText(e.getElementText());
            e.getAttributes().forEach((attrName, attrs) -> attrs.forEach(attr -> {
                ExtensionAttribute copyAttr = new ExtensionAttribute();
                copyAttr.setName(attr.getName());
                copyAttr.setValue(attr.getValue());
                copy.addAttribute(copyAttr);
            }));
            return copy;
        }).toList()));
        run(normalised, planItemInstance::getVariable, planItemInstance::setVariable);
    }

    private void run(Map<String, List<ExtensionElement>> extensions,
                     java.util.function.Function<String, Object> reader,
                     java.util.function.BiConsumer<String, Object> writer) {
        ExtensionElement service = first(extensions, ExtensionElements.SERVICE);
        if (service == null) {
            throw new ServiceRegistryException(ErrorCodes.SERVICE_NOT_CONFIGURED, 0, "Missing sr:service extension element");
        }
        String serviceKey = attribute(service, ExtensionElements.ATTR_KEY);
        String operationKey = attribute(service, ExtensionElements.ATTR_OPERATION);
        List<ParameterMapping> inputs = parseMappings(first(extensions, ExtensionElements.INPUT_MAPPING));
        List<ParameterMapping> outputs = parseMappings(first(extensions, ExtensionElements.OUTPUT_MAPPING));
        List<ErrorMapping> errors = extensions.getOrDefault(ExtensionElements.ERROR_MAPPING, List.of()).stream()
                .map(e -> new ErrorMapping(
                        Integer.parseInt(attribute(e, ExtensionElements.ATTR_STATUS)),
                        attribute(e, ExtensionElements.ATTR_ERROR_CODE)))
                .toList();
        String versionAttr = attribute(service, ExtensionElements.ATTR_VERSION);
        Integer version = versionAttr == null || versionAttr.isBlank() ? null : Integer.parseInt(versionAttr);
        executor.execute(serviceKey, operationKey, version, inputs, outputs, errors, reader, writer);
    }

    private ExtensionElement first(Map<String, List<ExtensionElement>> extensions, String name) {
        List<ExtensionElement> list = extensions.get(name);
        return list == null || list.isEmpty() ? null : list.get(0);
    }

    private String attribute(ExtensionElement element, String name) {
        List<ExtensionAttribute> attrs = element.getAttributes().get(name);
        return attrs == null || attrs.isEmpty() ? null : attrs.get(0).getValue();
    }

    private List<ParameterMapping> parseMappings(ExtensionElement element) {
        if (element == null || element.getElementText() == null || element.getElementText().isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(element.getElementText(), new TypeReference<>() {
            });
        } catch (Exception e) {
            throw new ServiceRegistryException(ErrorCodes.MAPPING_INVALID, 0, "Invalid parameter mapping JSON: " + e.getMessage());
        }
    }
}
