package com.example.spike.content.application;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;

import com.example.spike.content.api.ContentQuery;
import com.example.spike.datasource.api.Capabilities;
import com.example.spike.datasource.api.DataSourceActor;
import com.example.spike.datasource.api.DataSourceDescriptor;
import com.example.spike.datasource.api.DataSourceException;
import com.example.spike.datasource.api.DataSourceKind;
import com.example.spike.datasource.api.DataSourceProvider;
import com.example.spike.datasource.api.ErrorCodes;
import com.example.spike.datasource.api.FieldDescriptor;
import com.example.spike.datasource.api.FieldType;

/**
 * System Document and File sources (ADR-0013). Metadata only:
 * no download URL and no raw metadata JSON cross the contract.
 */
@Component
public class ContentDataSourceProvider implements DataSourceProvider {

    static final String DOCUMENT_ID = "system:document";
    static final String FILE_ID = "file:content";

    private final ContentQuery contentQuery;

    public ContentDataSourceProvider(ContentQuery contentQuery) {
        this.contentQuery = contentQuery;
    }

    @Override
    public List<DataSourceDescriptor> list(DataSourceActor actor) {
        return List.of(
                descriptor(DOCUMENT_ID, DataSourceKind.SYSTEM_DOCUMENT,
                        "Tài liệu"),
                descriptor(FILE_ID, DataSourceKind.FILE, "Tệp"));
    }

    @Override
    public List<Map<String, Object>> load(DataSourceActor actor,
            String sourceId, Map<String, Object> parameters, int scanCap) {
        if (!DOCUMENT_ID.equals(sourceId) && !FILE_ID.equals(sourceId)) {
            throw DataSourceException.notFound(sourceId);
        }
        List<ContentQuery.Item> items =
                contentQuery.byTenant(actor.tenantId());
        List<Map<String, Object>> rows = items.stream()
                .filter(item -> FILE_ID.equals(sourceId) || !item.folder())
                .map(this::row).toList();
        if (rows.size() > scanCap) {
            throw new DataSourceException(ErrorCodes.SCAN_CAP_EXCEEDED,
                    400, "Document source exceeds the scan cap; "
                            + "pushdown filtering is required");
        }
        return rows;
    }

    private Map<String, Object> row(ContentQuery.Item item) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", item.id());
        row.put("name", item.name());
        row.put("mimeType", item.mimeType());
        row.put("size", item.size());
        row.put("parentFolderId", item.parentFolderId());
        row.put("folder", item.folder());
        row.put("scopeType", item.scopeType());
        row.put("scopeId", item.scopeId());
        row.put("taskId", item.taskId());
        row.put("processInstanceId", item.processInstanceId());
        row.put("definitionId", item.definitionId());
        row.put("version", item.version());
        row.put("origin", item.origin());
        row.put("description", item.description());
        row.put("createdBy", item.createdBy());
        row.put("createdAt", item.createdAt());
        row.put("lastModifiedBy", item.lastModifiedBy());
        row.put("lastModifiedAt", item.lastModifiedAt());
        return row;
    }

    private DataSourceDescriptor descriptor(String id,
            DataSourceKind kind, String label) {
        return new DataSourceDescriptor(id, kind, label, "",
                List.of(
                        FieldDescriptor.text("id", "Mã"),
                        FieldDescriptor.text("name", "Tên"),
                        FieldDescriptor.text("mimeType", "Loại tệp"),
                        FieldDescriptor.number("size", "Dung lượng"),
                        FieldDescriptor.text("parentFolderId", "Thư mục"),
                        new FieldDescriptor("folder", "Thư mục",
                                FieldType.BOOLEAN, true, true, true,
                                false, null, null),
                        FieldDescriptor.text("scopeType", "Phạm vi"),
                        FieldDescriptor.text("scopeId", "Mã phạm vi"),
                        FieldDescriptor.text("taskId", "Mã việc"),
                        FieldDescriptor.text("processInstanceId",
                                "Mã quy trình"),
                        FieldDescriptor.number("version", "Phiên bản"),
                        FieldDescriptor.text("origin", "Nguồn"),
                        FieldDescriptor.text("createdBy", "Người tạo"),
                        FieldDescriptor.dateTime("createdAt", "Ngày tạo"),
                        FieldDescriptor.dateTime("lastModifiedAt",
                                "Cập nhật cuối")),
                Capabilities.rows(), "work:document:view", 200, 1);
    }
}
