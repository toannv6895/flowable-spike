package com.example.spike.dataobject.engine;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Function;

import com.example.spike.dataobject.application.DataObjectInstanceService;
import com.example.spike.dataobject.domain.Actions;
import com.example.spike.dataobject.domain.DataObjectException;
import com.example.spike.dataobject.domain.DataObjectInstance;
import com.example.spike.dataobject.domain.ErrorCodes;
import com.example.spike.serviceregistry.application.OutputMapper;
import com.example.spike.serviceregistry.domain.ParameterMapping;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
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
 * Custom Data Object task, usable from both BPMN and CMMN.
 *
 * Modelled with delegateExpression="${dataObjectTask}" and extension elements:
 * <pre>
 * &lt;do:dataObject key="customer" action="lookup"/&gt;
 * &lt;do:inputMapping&gt;[{"name":"externalId","variable":"customerId"}]&lt;/do:inputMapping&gt;
 * &lt;do:outputMapping&gt;[{"path":"name","variable":"customerName","missing":"ignore","nullValue":"setToNull"}]&lt;/do:outputMapping&gt;
 * </pre>
 * Actions: lookup, search, create, update, delete. For create/update the input
 * mapping fields become the instance data; output mapping reads from the
 * instance data (search: from {"items":[...],"total":n}).
 */
@Component("dataObjectTask")
public class DataObjectTask implements JavaDelegate, PlanItemJavaDelegate {

    private final DataObjectInstanceService instanceService;
    private final OutputMapper outputMapper;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public DataObjectTask(DataObjectInstanceService instanceService, OutputMapper outputMapper) {
        this.instanceService = instanceService;
        this.outputMapper = outputMapper;
    }

    @Override
    public void execute(DelegateExecution execution) {
        try {
            run(execution.getCurrentFlowElement().getExtensionElements(),
                    execution::getVariable, execution::setVariable);
        } catch (DataObjectException e) {
            throw new BpmnError(e.getErrorCode(), e.getMessage());
        }
    }

    @Override
    public void execute(DelegatePlanItemInstance planItemInstance) {
        Map<String, List<ExtensionElement>> normalised = new HashMap<>();
        planItemInstance.getPlanItemDefinition().getExtensionElements().forEach((name, elements) ->
                normalised.put(name, elements.stream().map(e -> {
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
                     Function<String, Object> reader, BiConsumer<String, Object> writer) {
        ExtensionElement element = first(extensions, ExtensionElements.DATA_OBJECT);
        if (element == null) {
            throw new DataObjectException(ErrorCodes.TASK_NOT_CONFIGURED, 0,
                    "Missing do:dataObject extension element");
        }
        String key = attribute(element, ExtensionElements.ATTR_KEY);
        String action = attribute(element, ExtensionElements.ATTR_ACTION);
        Map<String, Object> inputs = collectInputs(
                parseMappings(first(extensions, ExtensionElements.INPUT_MAPPING)), reader);
        List<ParameterMapping> outputs = parseMappings(first(extensions, ExtensionElements.OUTPUT_MAPPING));

        JsonNode result = switch (action == null ? "" : action.toLowerCase()) {
            case Actions.LOOKUP -> instanceService.lookup(key, stringInput(inputs, "externalId")).data();
            case Actions.SEARCH -> searchResult(key, inputs);
            case Actions.CREATE -> instanceService.create(key, objectMapper.valueToTree(inputs)).data();
            case Actions.UPDATE -> instanceService.update(key, longInput(inputs, "id"),
                    objectMapper.valueToTree(inputs)).data();
            case Actions.DELETE -> {
                instanceService.delete(key, longInput(inputs, "id"));
                yield objectMapper.createObjectNode().put("deleted", true);
            }
            default -> throw new DataObjectException(ErrorCodes.TASK_NOT_CONFIGURED, 0,
                    "Unsupported data object action " + action);
        };
        outputMapper.apply(outputs, result, true, writer);
    }

    private JsonNode searchResult(String key, Map<String, Object> inputs) {
        String query = stringInput(inputs, "q");
        Map<String, String> filters = new HashMap<>();
        inputs.forEach((name, value) -> {
            if (!"q".equals(name) && value != null) filters.put(name, String.valueOf(value));
        });
        DataObjectInstance.Page page = instanceService.search(key, query, filters, 0, 100);
        var root = objectMapper.createObjectNode();
        var items = root.putArray("items");
        page.items().forEach(item -> items.add(item.data()));
        root.put("total", page.total());
        return root;
    }

    private Map<String, Object> collectInputs(List<ParameterMapping> mappings, Function<String, Object> reader) {
        Map<String, Object> inputs = new java.util.LinkedHashMap<>();
        for (ParameterMapping mapping : mappings) {
            Object value = mapping.variable() != null ? reader.apply(mapping.variable()) : mapping.value();
            if (value != null) {
                inputs.put(mapping.name(), value);
            }
        }
        return inputs;
    }

    private String stringInput(Map<String, Object> inputs, String name) {
        Object value = inputs.get(name);
        if (value == null) {
            throw new DataObjectException(ErrorCodes.TASK_NOT_CONFIGURED, 0,
                    "Data object task input " + name + " is required");
        }
        return String.valueOf(value);
    }

    private Long longInput(Map<String, Object> inputs, String name) {
        Object value = inputs.get(name);
        if (value instanceof Number number) return number.longValue();
        return Long.parseLong(stringInput(inputs, name));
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
            throw new DataObjectException(ErrorCodes.TASK_NOT_CONFIGURED, 0,
                    "Invalid parameter mapping JSON: " + e.getMessage());
        }
    }
}
