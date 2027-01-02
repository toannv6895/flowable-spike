package com.example.spike.serviceregistry.application;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.example.spike.datasource.api.Capabilities;
import com.example.spike.datasource.api.DataSourceActor;
import com.example.spike.datasource.api.DataSourceDescriptor;
import com.example.spike.datasource.api.DataSourceException;
import com.example.spike.datasource.api.DataSourceKind;
import com.example.spike.datasource.api.DataSourceProvider;
import com.example.spike.datasource.api.ErrorCodes;
import com.example.spike.datasource.api.FieldDescriptor;
import com.example.spike.datasource.api.FieldType;
import com.example.spike.kernel.context.CurrentUserContext;
import com.example.spike.serviceregistry.api.ServiceDefinition;
import com.example.spike.serviceregistry.api.ServiceDefinitionService;
import com.example.spike.serviceregistry.api.ServiceExecutionService;
import com.example.spike.serviceregistry.api.ServiceTypes;
import com.example.spike.serviceregistry.execution.SqlGate;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Custom API sources (ADR-0013): read operations of registered
 * services only. The contract references service/operation keys;
 * URLs, SQL and credentials stay in the service definition and
 * never cross the query request. Write operations are not
 * registered as sources.
 */
@Component
public class ServiceDataSourceProvider implements DataSourceProvider {

    static final String PREFIX = "api:";
    private static final Set<String> READ_TYPES =
            Set.of("lookup", "search", "execute", "query", "list", "get");

    private final ServiceDefinitionService definitions;
    private final ServiceExecutionService execution;
    private final CurrentUserContext userContext;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public ServiceDataSourceProvider(ServiceDefinitionService definitions,
                                     ServiceExecutionService execution,
                                     CurrentUserContext userContext) {
        this.definitions = definitions;
        this.execution = execution;
        this.userContext = userContext;
    }

    @Override
    public List<DataSourceDescriptor> list(DataSourceActor actor) {
        List<DataSourceDescriptor> out = new ArrayList<>();
        for (ServiceDefinition def : definitions.list(actor.tenantId())) {
            if (!allowed(actor, def) || def.operations() == null) {
                continue;
            }
            def.operations().values().stream()
                    .filter(op -> READ_TYPES.contains(
                            op.type() == null ? ""
                                    : op.type().toLowerCase(Locale.ROOT)))
                    // Facade is read-only: a DATABASE write
                    // operation never becomes a Form/Page/
                    // DataObject source, whatever its type.
                    .filter(op -> !ServiceTypes.DATABASE.equals(
                            def.effectiveType())
                            || SqlGate.classify(op.sql())
                                    == SqlGate.Kind.READ)
                    .forEach(op -> out.add(descriptor(def, op)));
        }
        return out;
    }

    @Override
    public Optional<DataSourceDescriptor> describe(DataSourceActor actor,
                                                   String sourceId) {
        return list(actor).stream()
                .filter(d -> d.id().equals(sourceId)).findFirst();
    }

    @Override
    public List<Map<String, Object>> load(DataSourceActor actor,
            String sourceId, Map<String, Object> parameters, int scanCap) {
        String[] parts = parse(sourceId);
        if (parts == null) {
            throw DataSourceException.notFound(sourceId);
        }
        Map<String, Object> inputs = new LinkedHashMap<>();
        if (parameters != null) {
            parameters.forEach((key, value) -> {
                if (!key.startsWith("_")) {
                    inputs.put(key, value);
                }
            });
        }
        CurrentUserContext.Principal previous = userContext.get();
        userContext.set(new CurrentUserContext.Principal(
                actor.userId(), actor.tenantId(), actor.groups()));
        try {
            JsonNode result = execution.executeRaw(parts[0], parts[1],
                    inputs);
            List<Map<String, Object>> rows = rows(result);
            if (rows.size() > scanCap) {
                throw new DataSourceException(
                        ErrorCodes.SCAN_CAP_EXCEEDED, 400,
                        "API source exceeds the scan cap");
            }
            return rows;
        } finally {
            if (previous == null) {
                userContext.clear();
            } else {
                userContext.set(previous);
            }
        }
    }

    private boolean allowed(DataSourceActor actor, ServiceDefinition def) {
        List<String> groups = def.allowedGroups();
        return groups == null || groups.isEmpty() || actor.admin()
                || groups.stream().anyMatch(actor.groups()::contains);
    }

    private DataSourceDescriptor descriptor(ServiceDefinition def,
            ServiceDefinition.OperationDefinition op) {
        List<FieldDescriptor> fields = new ArrayList<>();
        for (ServiceDefinition.ParameterDef output : op.outputs()) {
            if (output.name() != null && !output.name().isBlank()) {
                fields.add(new FieldDescriptor(output.name(),
                        output.name(), fieldType(output.type()),
                        true, true, true,
                        fieldType(output.type()) == FieldType.NUMBER,
                        null, null));
            }
        }
        if (fields.isEmpty()) {
            fields.add(FieldDescriptor.text("id", "Mã"));
            fields.add(FieldDescriptor.text("label", "Nhãn"));
            fields.add(FieldDescriptor.text("value", "Giá trị"));
        }
        String label = (def.name() == null ? def.key() : def.name())
                + " · " + op.key();
        return new DataSourceDescriptor(
                PREFIX + def.key() + ":" + op.key(),
                DataSourceKind.API, label, "", fields,
                Capabilities.rows(), "datasource:source:view", 200,
                def.version());
    }

    private FieldType fieldType(String type) {
        String value = type == null ? "" : type.toLowerCase(Locale.ROOT);
        if (value.contains("number") || value.contains("decimal")
                || value.contains("integer") || value.contains("long")
                || value.contains("double")) {
            return FieldType.NUMBER;
        }
        if (value.contains("bool")) {
            return FieldType.BOOLEAN;
        }
        if (value.contains("datetime") || value.contains("timestamp")) {
            return FieldType.DATETIME;
        }
        if (value.contains("date")) {
            return FieldType.DATE;
        }
        return FieldType.STRING;
    }

    private List<Map<String, Object>> rows(JsonNode result) {
        JsonNode array = null;
        if (result != null && result.isArray()) {
            array = result;
        } else if (result != null && result.isObject()) {
            for (String key : List.of("rows", "items", "data", "results")) {
                JsonNode candidate = result.get(key);
                if (candidate != null && candidate.isArray()) {
                    array = candidate;
                    break;
                }
            }
        }
        List<Map<String, Object>> out = new ArrayList<>();
        if (array != null) {
            array.forEach(node -> out.add(row(node)));
            return out;
        }
        if (result != null && result.isObject()) {
            out.add(row(result));
        }
        return out;
    }

    private Map<String, Object> row(JsonNode node) {
        if (node != null && node.isObject()) {
            return objectMapper.convertValue(node,
                    new TypeReference<Map<String, Object>>() {
                    });
        }
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("value", node == null ? null
                : objectMapper.convertValue(node, Object.class));
        row.put("label", row.get("value"));
        return row;
    }

    private String[] parse(String sourceId) {
        if (sourceId == null || !sourceId.startsWith(PREFIX)) {
            return null;
        }
        String rest = sourceId.substring(PREFIX.length());
        int split = rest.lastIndexOf(':');
        if (split <= 0 || split == rest.length() - 1) {
            return null;
        }
        return new String[] {rest.substring(0, split),
                rest.substring(split + 1)};
    }
}
