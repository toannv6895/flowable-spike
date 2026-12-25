package com.example.spike.org.application;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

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
import com.example.spike.datasource.api.Masking;
import com.example.spike.org.api.OrgDirectory;

/**
 * System Org sources (ADR-0013): units and positions.
 * Authority limit is fully masked without the unmask permission.
 */
@Component
public class OrgDataSourceProvider implements DataSourceProvider {

    static final String UNIT_ID = "system:org-unit";
    static final String POSITION_ID = "system:org-position";

    private final OrgDirectory directory;

    public OrgDataSourceProvider(OrgDirectory directory) {
        this.directory = directory;
    }

    @Override
    public List<DataSourceDescriptor> list(DataSourceActor actor) {
        return List.of(
                new DataSourceDescriptor(UNIT_ID,
                        DataSourceKind.SYSTEM_ORG, "Đơn vị tổ chức", "",
                        List.of(
                                FieldDescriptor.number("id", "Mã"),
                                FieldDescriptor.text("code", "Mã đơn vị"),
                                FieldDescriptor.text("name", "Tên đơn vị"),
                                FieldDescriptor.number("parentId", "Đơn vị cha"),
                                FieldDescriptor.text("managerUserId",
                                        "Quản lý"),
                                FieldDescriptor.text("type", "Loại"),
                                boolField("active", "Đang hoạt động"),
                                FieldDescriptor.number("sortOrder",
                                        "Thứ tự")),
                        Capabilities.rows(), "identity:org:view", 200, 1),
                new DataSourceDescriptor(POSITION_ID,
                        DataSourceKind.SYSTEM_ORG, "Chức vụ", "",
                        List.of(
                                FieldDescriptor.number("id", "Mã"),
                                FieldDescriptor.text("code", "Mã chức vụ"),
                                FieldDescriptor.text("name", "Tên chức vụ"),
                                FieldDescriptor.number("orgUnitId",
                                        "Đơn vị"),
                                FieldDescriptor.number("level", "Cấp"),
                                FieldDescriptor.number("authorityLimit",
                                        "Hạn mức thẩm quyền")
                                        .masked(Masking.FULL),
                                FieldDescriptor.text("currency", "Tiền tệ"),
                                boolField("active", "Đang hoạt động")),
                        Capabilities.rows(), "identity:org:view", 200, 1));
    }

    @Override
    public List<Map<String, Object>> load(DataSourceActor actor,
            String sourceId, Map<String, Object> parameters, int scanCap) {
        List<Map<String, Object>> rows = switch (sourceId) {
            case UNIT_ID -> directory.unitsOrdered(actor.tenantId())
                    .stream().map(unit -> {
                        Map<String, Object> row = new LinkedHashMap<>();
                        row.put("id", unit.id());
                        row.put("code", unit.code());
                        row.put("name", unit.name());
                        row.put("parentId", unit.parentId());
                        row.put("managerUserId", unit.managerUserId());
                        row.put("type", unit.type());
                        row.put("active", unit.active());
                        row.put("sortOrder", unit.sortOrder());
                        return row;
                    }).toList();
            case POSITION_ID -> directory.positionsOrdered(actor.tenantId())
                    .stream().map(position -> {
                        Map<String, Object> row = new LinkedHashMap<>();
                        row.put("id", position.id());
                        row.put("code", position.code());
                        row.put("name", position.name());
                        row.put("orgUnitId", position.orgUnitId());
                        row.put("level", position.level());
                        row.put("authorityLimit",
                                position.authorityLimit());
                        row.put("currency", position.currency());
                        row.put("active", position.active());
                        return row;
                    }).toList();
            default -> throw DataSourceException.notFound(sourceId);
        };
        if (rows.size() > scanCap) {
            throw new DataSourceException(ErrorCodes.SCAN_CAP_EXCEEDED,
                    400, "Org source exceeds the scan cap");
        }
        return rows;
    }

    private FieldDescriptor boolField(String key, String label) {
        return new FieldDescriptor(key, label, FieldType.BOOLEAN,
                true, true, true, false, null, null);
    }
}
