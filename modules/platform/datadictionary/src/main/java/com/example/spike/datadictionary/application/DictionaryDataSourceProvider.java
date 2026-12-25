package com.example.spike.datadictionary.application;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.stereotype.Component;

import com.example.spike.datadictionary.api.DataDictionaryDefinition;
import com.example.spike.datadictionary.api.DataDictionaryService;
import com.example.spike.datadictionary.api.TypeKinds;
import com.example.spike.datasource.api.Capabilities;
import com.example.spike.datasource.api.DataSourceActor;
import com.example.spike.datasource.api.DataSourceDescriptor;
import com.example.spike.datasource.api.DataSourceException;
import com.example.spike.datasource.api.DataSourceKind;
import com.example.spike.datasource.api.DataSourceProvider;
import com.example.spike.datasource.api.FieldDescriptor;

/**
 * Custom Dictionary sources (ADR-0013): enum types as lookup
 * sources. Object types are type definitions, not row data,
 * so they are not registered as sources.
 */
@Component
public class DictionaryDataSourceProvider implements DataSourceProvider {

    static final String PREFIX = "dictionary:";

    private final DataDictionaryService dictionaries;

    public DictionaryDataSourceProvider(DataDictionaryService dictionaries) {
        this.dictionaries = dictionaries;
    }

    @Override
    public List<DataSourceDescriptor> list(DataSourceActor actor) {
        List<DataSourceDescriptor> out = new ArrayList<>();
        for (DataDictionaryDefinition def
                : dictionaries.list(actor.tenantId())) {
            for (DataDictionaryDefinition.TypeDef type : def.safeTypes()) {
                if (isEnum(type)) {
                    out.add(descriptor(def, type));
                }
            }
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
        for (DataDictionaryDefinition def
                : dictionaries.list(actor.tenantId())) {
            if (!def.key().equals(parts[0])) {
                continue;
            }
            DataDictionaryDefinition.TypeDef type = def.type(parts[1]);
            if (type == null || !isEnum(type)) {
                break;
            }
            List<Map<String, Object>> rows = new ArrayList<>();
            List<String> values = type.enumValues() == null
                    ? List.of() : type.enumValues();
            for (String value : values) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("value", value);
                row.put("label", type.labels() == null ? value
                        : type.labels().getOrDefault(value, value));
                rows.add(row);
            }
            return rows;
        }
        throw DataSourceException.notFound(sourceId);
    }

    private boolean isEnum(DataDictionaryDefinition.TypeDef type) {
        return TypeKinds.ENUM.equalsIgnoreCase(type.effectiveKind())
                || (type.enumValues() != null
                        && !type.enumValues().isEmpty());
    }

    private DataSourceDescriptor descriptor(
            DataDictionaryDefinition def,
            DataDictionaryDefinition.TypeDef type) {
        String label = type.labels() == null ? type.name()
                : type.labels().getOrDefault("_label", type.name());
        return new DataSourceDescriptor(
                PREFIX + def.key() + ":" + type.name(),
                DataSourceKind.DICTIONARY, label, "",
                List.of(FieldDescriptor.text("value", "Giá trị"),
                        FieldDescriptor.text("label", "Nhãn")),
                Capabilities.lookupOnly(), "datasource:source:view",
                200, def.version());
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
