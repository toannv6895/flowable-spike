package com.example.spike.audit.application;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;

import com.example.spike.audit.api.AuditDefaults;
import com.example.spike.audit.api.AuditSearch;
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

/**
 * System Audit source (ADR-0013) over {@link AuditSearch}.
 * Detail text is masked; callers narrow with parameters
 * (category/action/outcome/actor/from/to) because the audit
 * search cap is {@link AuditDefaults#MAX_LIMIT} rows and
 * exceeding it is an explicit error, never a silent cut.
 */
@Component
public class AuditDataSourceProvider implements DataSourceProvider {

    static final String AUDIT_ID = "system:audit";

    private final AuditSearch auditSearch;

    public AuditDataSourceProvider(AuditSearch auditSearch) {
        this.auditSearch = auditSearch;
    }

    @Override
    public List<DataSourceDescriptor> list(DataSourceActor actor) {
        return List.of(new DataSourceDescriptor(AUDIT_ID,
                DataSourceKind.SYSTEM_AUDIT, "Nhật ký kiểm toán", "",
                List.of(
                        FieldDescriptor.text("eventId", "Mã sự kiện"),
                        FieldDescriptor.dateTime("occurredAt", "Thời điểm"),
                        FieldDescriptor.text("category", "Nhóm"),
                        FieldDescriptor.text("action", "Hành động"),
                        FieldDescriptor.text("actorType", "Loại chủ thể"),
                        FieldDescriptor.text("actorId", "Chủ thể"),
                        FieldDescriptor.text("resourceType", "Loại đối tượng"),
                        FieldDescriptor.text("resourceId", "Mã đối tượng"),
                        FieldDescriptor.text("outcome", "Kết quả"),
                        FieldDescriptor.text("detail", "Chi tiết")
                                .masked(Masking.FULL),
                        FieldDescriptor.text("scopeType", "Phạm vi"),
                        FieldDescriptor.text("module", "Module"),
                        new FieldDescriptor("sensitive", "Nhạy cảm",
                                FieldType.BOOLEAN, true, true, true,
                                false, null, null)),
                Capabilities.rows(), "audit:log:view", 200, 1));
    }

    @Override
    public List<Map<String, Object>> load(DataSourceActor actor,
            String sourceId, Map<String, Object> parameters, int scanCap) {
        if (!AUDIT_ID.equals(sourceId)) {
            throw DataSourceException.notFound(sourceId);
        }
        int limit = Math.min(scanCap, AuditDefaults.MAX_LIMIT);
        AuditSearch.Filters filters = new AuditSearch.Filters(
                text(parameters, "category"), text(parameters, "action"),
                text(parameters, "actor"), text(parameters, "resourceType"),
                text(parameters, "resourceId"), text(parameters, "outcome"),
                text(parameters, "q"), instant(parameters, "from"),
                instant(parameters, "to"), limit, 0);
        AuditSearch.SearchResult result =
                auditSearch.search(actor.tenantId(), filters);
        if (result.hasMore()) {
            throw new DataSourceException(ErrorCodes.SCAN_CAP_EXCEEDED,
                    400, "Audit source exceeds the scan cap; "
                            + "narrow category/action/time parameters");
        }
        return result.items();
    }

    private String text(Map<String, Object> parameters, String key) {
        Object value = parameters == null ? null : parameters.get(key);
        return value == null ? null : String.valueOf(value);
    }

    private Instant instant(Map<String, Object> parameters, String key) {
        String value = text(parameters, key);
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Instant.parse(value);
        } catch (RuntimeException ex) {
            throw DataSourceException.invalid(
                    "Parameter " + key + " must be an ISO instant");
        }
    }
}
