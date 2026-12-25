package com.example.spike.masterdata.application;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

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
import com.example.spike.masterdata.api.MasterDataCollection;
import com.example.spike.masterdata.api.MasterDataService;

/** Custom Master Data sources (ADR-0013). */
@Component
public class MasterDataDataSourceProvider implements DataSourceProvider {

    static final String PREFIX = "master-data:";

    private final MasterDataService masterData;

    public MasterDataDataSourceProvider(MasterDataService masterData) {
        this.masterData = masterData;
    }

    @Override
    public List<DataSourceDescriptor> list(DataSourceActor actor) {
        return masterData.list(actor.tenantId()).stream()
                .map(this::descriptor).toList();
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
        String key = key(sourceId);
        if (key == null) {
            throw DataSourceException.notFound(sourceId);
        }
        List<MasterDataCollection.Item> items =
                masterData.items(actor.tenantId(), key);
        if (items.size() > scanCap) {
            throw new DataSourceException(ErrorCodes.SCAN_CAP_EXCEEDED,
                    400, "Master data source exceeds the scan cap");
        }
        return items.stream().map(item -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", item.id());
            row.put("label", item.label());
            row.put("value", item.value());
            row.put("sortOrder", item.sortOrder());
            row.put("favorite", item.favorite());
            row.put("attributes", item.attributes());
            return row;
        }).toList();
    }

    private DataSourceDescriptor descriptor(MasterDataCollection def) {
        return new DataSourceDescriptor(PREFIX + def.key(),
                DataSourceKind.MASTER_DATA,
                def.name() == null ? def.key() : def.name(), "",
                List.of(
                        FieldDescriptor.text("id", "Mã"),
                        FieldDescriptor.text("label", "Nhãn"),
                        FieldDescriptor.text("value", "Giá trị"),
                        FieldDescriptor.number("sortOrder", "Thứ tự"),
                        new FieldDescriptor("favorite", "Yêu thích",
                                FieldType.BOOLEAN, true, true, true,
                                false, null, null),
                        new FieldDescriptor("attributes", "Thuộc tính",
                                FieldType.JSON, false, false, false,
                                false, null, null)),
                Capabilities.rows(), "datasource:source:view", 200,
                def.version());
    }

    private String key(String sourceId) {
        if (sourceId == null || !sourceId.startsWith(PREFIX)
                || sourceId.length() == PREFIX.length()) {
            return null;
        }
        return sourceId.substring(PREFIX.length());
    }
}
