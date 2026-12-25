package com.example.spike.datasource.api;

import java.util.List;
import java.util.Optional;

/**
 * Registered source: stable id ({@code system:task},
 * {@code record:<typeKey>}, {@code api:<service>:<operation>}),
 * declared fields and capabilities. Templates and element
 * definitions reference the id only.
 */
public record DataSourceDescriptor(
        String id,
        DataSourceKind kind,
        String label,
        String description,
        List<FieldDescriptor> fields,
        Capabilities capabilities,
        String requiredPermission,
        int maxPageSize,
        int version) {

    public static final int HARD_MAX_PAGE_SIZE = 500;
    public static final int DEFAULT_MAX_PAGE_SIZE = 200;

    public DataSourceDescriptor {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("data source id is required");
        }
        if (kind == null) {
            throw new IllegalArgumentException("data source kind is required");
        }
        label = label == null || label.isBlank() ? id : label;
        description = description == null ? "" : description;
        fields = fields == null ? List.of() : List.copyOf(fields);
        capabilities = capabilities == null ? Capabilities.rows() : capabilities;
        maxPageSize = maxPageSize <= 0 ? DEFAULT_MAX_PAGE_SIZE
                : Math.min(maxPageSize, HARD_MAX_PAGE_SIZE);
        version = version <= 0 ? 1 : version;
    }

    public Optional<FieldDescriptor> field(String key) {
        return fields.stream().filter(f -> f.key().equals(key)).findFirst();
    }
}
