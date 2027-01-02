package com.example.spike.dataobject.application;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.stereotype.Component;

import com.example.spike.dataobject.api.DataObjectDefinition;
import com.example.spike.dataobject.api.DataObjectDefinitionService;
import com.example.spike.dataobject.api.DataObjectInstance;
import com.example.spike.dataobject.api.DataObjectInstanceService;
import com.example.spike.dataobject.api.InstanceEgressScope;
import com.example.spike.datasource.api.Capabilities;
import com.example.spike.datasource.api.DataSourceActor;
import com.example.spike.datasource.api.DataSourceDescriptor;
import com.example.spike.datasource.api.DataSourceException;
import com.example.spike.datasource.api.DataSourceKind;
import com.example.spike.datasource.api.DataSourceProvider;
import com.example.spike.datasource.api.ErrorCodes;
import com.example.spike.datasource.api.FieldDescriptor;
import com.example.spike.kernel.context.CurrentUserContext;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * Custom Data Object sources (ADR-0013). Definition
 * allowedGroups still apply on top of the registry permission;
 * the caller context is set explicitly for the instance service
 * and restored afterwards.
 */
@Component
public class DataObjectDataSourceProvider implements DataSourceProvider {

    static final String PREFIX = "data-object:";

    private final DataObjectDefinitionService definitions;
    private final DataObjectInstanceService instances;
    private final CurrentUserContext userContext;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public DataObjectDataSourceProvider(
            DataObjectDefinitionService definitions,
            DataObjectInstanceService instances,
            CurrentUserContext userContext) {
        this.definitions = definitions;
        this.instances = instances;
        this.userContext = userContext;
    }

    @Override
    public List<DataSourceDescriptor> list(DataSourceActor actor) {
        return definitions.list(actor.tenantId()).stream()
                .filter(def -> allowed(actor, def))
                .map(def -> descriptor(actor, def)).toList();
    }

    @Override
    public Optional<DataSourceDescriptor> describe(DataSourceActor actor,
                                                   String sourceId) {
        String key = key(sourceId);
        if (key == null) {
            return Optional.empty();
        }
        return definitions.list(actor.tenantId()).stream()
                .filter(def -> def.key().equals(key))
                .filter(def -> allowed(actor, def))
                .findFirst().map(def -> descriptor(actor, def));
    }

    @Override
    public List<Map<String, Object>> load(DataSourceActor actor,
            String sourceId, Map<String, Object> parameters, int scanCap) {
        String key = key(sourceId);
        if (key == null) {
            throw DataSourceException.notFound(sourceId);
        }
        CurrentUserContext.Principal previous = userContext.get();
        userContext.set(new CurrentUserContext.Principal(
                actor.userId(), actor.tenantId(), actor.groups()));
        try {
            // QA Q2 vong 3: egress mask sensitive/taint cho actor
            // khong phai data-steward, ke ca khi actor co quyen
            // datasource:field:unmask o tang registry.
            List<DataObjectInstance> all = InstanceEgressScope.masked(
                    () -> instances.listAll(key));
            if (all.size() > scanCap) {
                throw new DataSourceException(
                        ErrorCodes.SCAN_CAP_EXCEEDED, 400,
                        "Data object source exceeds the scan cap");
            }
            return all.stream().map(this::row).toList();
        } finally {
            if (previous == null) {
                userContext.clear();
            } else {
                userContext.set(previous);
            }
        }
    }

    private boolean allowed(DataSourceActor actor,
                            DataObjectDefinition def) {
        List<String> groups = def.safeAllowedGroups();
        return groups.isEmpty() || actor.admin()
                || groups.stream().anyMatch(actor.groups()::contains);
    }

    private DataSourceDescriptor descriptor(DataSourceActor actor,
                                            DataObjectDefinition def) {
        List<FieldDescriptor> fields = new ArrayList<>(List.of(
                FieldDescriptor.number("id", "Mã"),
                FieldDescriptor.text("externalId", "Mã ngoài"),
                FieldDescriptor.text("businessKey", "Khoá nghiệp vụ"),
                FieldDescriptor.number("version", "Phiên bản"),
                FieldDescriptor.text("createdBy", "Người tạo"),
                FieldDescriptor.dateTime("createdAt", "Ngày tạo"),
                FieldDescriptor.dateTime("updatedAt", "Cập nhật cuối")));
        java.util.Set<String> tainted = taintedFields(actor, def);
        if (def.fieldMappings() != null) {
            for (DataObjectDefinition.FieldMapping mapping
                    : def.fieldMappings()) {
                if (mapping.name() != null
                        && fields.stream().noneMatch(
                                f -> f.key().equals(mapping.name()))) {
                    FieldDescriptor field = FieldDescriptor.text(
                            mapping.name(), mapping.name());
                    if (tainted == null
                            || tainted.contains(mapping.name())) {
                        // sensitive/taint: registry chan filter/sort/
                        // group/aggregate + mask output (load da mask
                        // san o provider, xem tren).
                        field = field.fullMask();
                    }
                    fields.add(field);
                }
            }
        }
        return new DataSourceDescriptor(PREFIX + def.key(),
                DataSourceKind.DATA_OBJECT,
                def.name() == null ? def.key() : def.name(), "",
                fields, Capabilities.rows(), "data:record:view", 200,
                def.version());
    }

    /** Truong taint cua definition; null = mask tat ca (dictionary
     *  khai nhung khong giai duoc, fail-closed). Steward: rong. */
    private java.util.Set<String> taintedFields(DataSourceActor actor,
                                                DataObjectDefinition def) {
        return instances.taintedFieldNames(actor.tenantId(), def,
                actor.groups());
    }

    private Map<String, Object> row(DataObjectInstance instance) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", instance.id());
        row.put("externalId", instance.externalId());
        row.put("businessKey", instance.businessKey());
        row.put("version", instance.version());
        row.put("createdBy", instance.createdBy());
        row.put("createdAt", instance.createdAt());
        row.put("updatedAt", instance.updatedAt());
        if (instance.data() != null && instance.data().isObject()) {
            Map<String, Object> data = objectMapper.convertValue(
                    instance.data(),
                    new TypeReference<Map<String, Object>>() {
                    });
            data.forEach(row::putIfAbsent);
        }
        return row;
    }

    private String key(String sourceId) {
        if (sourceId == null || !sourceId.startsWith(PREFIX)
                || sourceId.length() == PREFIX.length()) {
            return null;
        }
        return sourceId.substring(PREFIX.length());
    }
}
