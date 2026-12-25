package com.example.spike.identity.application;

import java.util.ArrayList;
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
import com.example.spike.identity.api.IdentityDirectory;

/**
 * System User source (ADR-0013) over the identity directory.
 * Email is masked server-side; groups/roles are display-only
 * and never filterable.
 */
@Component
public class IdentityDataSourceProvider implements DataSourceProvider {

    static final String USER_ID = "system:user";

    private final IdentityDirectory directory;

    public IdentityDataSourceProvider(IdentityDirectory directory) {
        this.directory = directory;
    }

    @Override
    public List<DataSourceDescriptor> list(DataSourceActor actor) {
        return List.of(new DataSourceDescriptor(USER_ID,
                DataSourceKind.SYSTEM_USER, "Người dùng", "",
                List.of(
                        FieldDescriptor.text("id", "Mã người dùng"),
                        FieldDescriptor.text("label", "Tên hiển thị"),
                        FieldDescriptor.text("email", "Email")
                                .masked(Masking.PARTIAL),
                        FieldDescriptor.text("department", "Phòng ban"),
                        FieldDescriptor.text("jobTitle", "Chức danh"),
                        new FieldDescriptor("active", "Đang hoạt động",
                                FieldType.BOOLEAN, true, true, true,
                                false, null, null),
                        FieldDescriptor.text("source", "Nguồn"),
                        new FieldDescriptor("groups", "Nhóm",
                                FieldType.JSON, false, false, false,
                                false, null, null),
                        new FieldDescriptor("roles", "Vai trò",
                                FieldType.JSON, false, false, false,
                                false, null, null)),
                Capabilities.rows(), "identity:user:view", 200, 1));
    }

    @Override
    public List<Map<String, Object>> load(DataSourceActor actor,
            String sourceId, Map<String, Object> parameters, int scanCap) {
        if (!USER_ID.equals(sourceId)) {
            throw DataSourceException.notFound(sourceId);
        }
        Object items = directory.users(actor.tenantId()).get("items");
        List<Map<String, Object>> out = new ArrayList<>();
        if (items instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> map) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    map.forEach((k, v) -> row.put(String.valueOf(k), v));
                    out.add(row);
                }
            }
        }
        if (out.size() > scanCap) {
            throw new DataSourceException(ErrorCodes.SCAN_CAP_EXCEEDED,
                    400, "User source exceeds the scan cap");
        }
        return out;
    }
}
