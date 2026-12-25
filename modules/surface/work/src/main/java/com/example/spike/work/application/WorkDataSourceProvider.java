package com.example.spike.work.application;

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

/**
 * System Case/Task/Process sources (ADR-0013). Rows come from
 * the same work services the inbox uses, so ABAC visibility is
 * identical; the registry adds filter/sort/page/aggregate and
 * masking on top. Exceeding the scan cap is an explicit error.
 */
@Component
public class WorkDataSourceProvider implements DataSourceProvider {

    static final String TASK_ID = "system:task";
    static final String CASE_ID = "system:case";
    static final String PROCESS_ID = "system:process";

    private final WorkTaskService taskService;
    private final WorkInstanceService instanceService;

    public WorkDataSourceProvider(WorkTaskService taskService,
                                  WorkInstanceService instanceService) {
        this.taskService = taskService;
        this.instanceService = instanceService;
    }

    @Override
    public List<DataSourceDescriptor> list(DataSourceActor actor) {
        return List.of(taskDescriptor(), caseDescriptor(),
                processDescriptor());
    }

    @Override
    public List<Map<String, Object>> load(DataSourceActor actor,
            String sourceId, Map<String, Object> parameters, int scanCap) {
        Map<String, Object> view = switch (sourceId) {
            case TASK_ID -> taskService.tasks(actor.tenantId(), null,
                    false, actor.userId(), actor.groups());
            case CASE_ID -> instanceService.caseInstances(actor.tenantId(),
                    actor.userId(), actor.groups(), 0, 0, null);
            case PROCESS_ID -> instanceService.processInstances(actor.tenantId(),
                    actor.userId(), actor.groups(), 0, 0, null);
            default -> throw DataSourceException.notFound(sourceId);
        };
        return rows(view, scanCap);
    }

    private List<Map<String, Object>> rows(Map<String, Object> view,
                                           int scanCap) {
        Object total = view.get("total");
        if (total instanceof Number number
                && number.longValue() > scanCap) {
            throw new DataSourceException(ErrorCodes.SCAN_CAP_EXCEEDED,
                    400, "Work source exceeds the scan cap; "
                            + "pushdown filtering is required");
        }
        Object items = view.get("items");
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
                    400, "Work source exceeds the scan cap");
        }
        return out;
    }

    private DataSourceDescriptor taskDescriptor() {
        return new DataSourceDescriptor(TASK_ID, DataSourceKind.SYSTEM_TASK,
                "Việc", "Việc trong hộp thư Work",
                List.of(
                        FieldDescriptor.text("id", "Mã việc"),
                        FieldDescriptor.text("name", "Tên việc"),
                        FieldDescriptor.text("status", "Trạng thái"),
                        FieldDescriptor.text("assignee", "Người xử lý"),
                        FieldDescriptor.text("owner", "Người sở hữu"),
                        FieldDescriptor.number("priority", "Ưu tiên"),
                        FieldDescriptor.dateTime("dueDate", "Hạn xử lý"),
                        FieldDescriptor.dateTime("createTime", "Ngày tạo"),
                        FieldDescriptor.text("definitionKey", "Loại việc"),
                        FieldDescriptor.text("businessKey", "Khoá nghiệp vụ"),
                        FieldDescriptor.text("scopeType", "Phạm vi")),
                Capabilities.rows(), "work:task:view", 200, 1);
    }

    private DataSourceDescriptor caseDescriptor() {
        return instanceDescriptor(CASE_ID, DataSourceKind.SYSTEM_CASE,
                "Hồ sơ", "work:case:view");
    }

    private DataSourceDescriptor processDescriptor() {
        return instanceDescriptor(PROCESS_ID,
                DataSourceKind.SYSTEM_PROCESS, "Quy trình",
                "work:task:view");
    }

    private DataSourceDescriptor instanceDescriptor(
            String id, DataSourceKind kind, String label,
            String permission) {
        return new DataSourceDescriptor(id, kind, label, "",
                List.of(
                        FieldDescriptor.text("id", "Mã"),
                        FieldDescriptor.text("name", "Tên"),
                        FieldDescriptor.text("status", "Trạng thái"),
                        FieldDescriptor.text("definitionKey", "Định nghĩa"),
                        FieldDescriptor.text("businessKey", "Khoá nghiệp vụ"),
                        FieldDescriptor.text("startedBy", "Người bắt đầu"),
                        FieldDescriptor.dateTime("startTime", "Bắt đầu"),
                        FieldDescriptor.dateTime("endTime", "Kết thúc"),
                        new FieldDescriptor("suspended", "Tạm dừng",
                                FieldType.BOOLEAN, true, true, true,
                                false, null, null),
                        FieldDescriptor.text("scopeType", "Phạm vi")),
                Capabilities.rows(), permission, 200, 1);
    }
}
