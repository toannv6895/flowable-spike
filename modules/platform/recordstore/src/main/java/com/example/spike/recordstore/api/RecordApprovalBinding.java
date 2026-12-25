package com.example.spike.recordstore.api;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * Khai báo nối một loại bản ghi vào hàng đợi duyệt generic (Work):
 * bản ghi ở {@code pendingStatuses} sinh một việc duyệt cho
 * {@code approverGroups} (thu hẹp theo {@code scopeField} = mã đơn vị
 * tổ chức của bản ghi, hoặc người duyệt tường minh ở
 * {@code approverUserField}); duyệt chạy {@code approveActionKey}
 * (hành động khai báo, mang hiệu ứng số dư) hoặc chuyển trạng thái
 * {@code approveTransition} khi không có hành động; từ chối/huỷ chạy
 * chuyển trạng thái tương ứng. {@code dueHours}/{@code atRiskHours}
 * là hạn duyệt (SLA) tính từ lúc bản ghi được tạo. Mọi khái niệm
 * nghiệp vụ (đơn phép, ứng lương, chứng từ…) nằm ở khai báo này
 * trong template/định nghĩa — core không biết miền nào.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record RecordApprovalBinding(
        String bindingKey,
        Map<String, String> labels,
        String typeKey,
        List<String> pendingStatuses,
        List<String> approverGroups,
        String approverUserField,
        String scopeField,
        String approveActionKey,
        String approveTransition,
        String rejectTransition,
        String cancelTransition,
        List<String> approvedStatuses,
        List<String> rejectedStatuses,
        List<String> cancelledStatuses,
        Integer dueHours,
        Integer atRiskHours,
        String titleField,
        List<String> detailFields,
        Boolean enabled,
        RecordApprovalPolicy policy) {

    /** Constructor tương thích khai báo cũ (chưa có policy). */
    public RecordApprovalBinding(String bindingKey,
            Map<String, String> labels, String typeKey,
            List<String> pendingStatuses, List<String> approverGroups,
            String approverUserField, String scopeField,
            String approveActionKey, String approveTransition,
            String rejectTransition, String cancelTransition,
            List<String> approvedStatuses, List<String> rejectedStatuses,
            List<String> cancelledStatuses, Integer dueHours,
            Integer atRiskHours, String titleField,
            List<String> detailFields, Boolean enabled) {
        this(bindingKey, labels, typeKey, pendingStatuses,
                approverGroups, approverUserField, scopeField,
                approveActionKey, approveTransition, rejectTransition,
                cancelTransition, approvedStatuses, rejectedStatuses,
                cancelledStatuses, dueHours, atRiskHours, titleField,
                detailFields, enabled, null);
    }

    public RecordApprovalBinding {
        labels = labels == null ? Map.of() : Map.copyOf(labels);
        pendingStatuses = pendingStatuses == null
                || pendingStatuses.isEmpty()
                ? List.of("PENDING") : List.copyOf(pendingStatuses);
        approverGroups = approverGroups == null ? List.of()
                : List.copyOf(approverGroups);
        approvedStatuses = approvedStatuses == null
                || approvedStatuses.isEmpty()
                ? List.of("APPROVED") : List.copyOf(approvedStatuses);
        rejectedStatuses = rejectedStatuses == null
                || rejectedStatuses.isEmpty()
                ? List.of("REJECTED") : List.copyOf(rejectedStatuses);
        cancelledStatuses = cancelledStatuses == null
                || cancelledStatuses.isEmpty()
                ? List.of("CANCELLED") : List.copyOf(cancelledStatuses);
        detailFields = detailFields == null ? List.of()
                : List.copyOf(detailFields);
        dueHours = dueHours == null || dueHours <= 0 ? 48 : dueHours;
        atRiskHours = atRiskHours == null || atRiskHours < 0
                ? 4 : atRiskHours;
        enabled = enabled == null || enabled;
        policy = policy == null ? RecordApprovalPolicy.defaults()
                : policy;
    }

    /** Tập trường đóng băng vào snapshot duyệt. */
    public List<String> snapshotFields() {
        if (!policy.snapshotFields().isEmpty()) {
            return policy.snapshotFields();
        }
        return detailFields;
    }

    public String label(String locale) {
        String value = labels.get(locale);
        if (value == null || value.isBlank()) {
            value = labels.get("vi");
        }
        if (value == null || value.isBlank()) {
            value = labels.get("en");
        }
        return value == null || value.isBlank() ? bindingKey : value;
    }

    /** Trạng thái đích sau duyệt/từ chối/huỷ thuộc nhóm nào. */
    public String outcomeOf(String status) {
        if (status == null || pendingStatuses.contains(status)) {
            return null;
        }
        if (approvedStatuses.contains(status)) {
            return "APPROVED";
        }
        if (rejectedStatuses.contains(status)) {
            return "REJECTED";
        }
        if (cancelledStatuses.contains(status)) {
            return "CANCELLED";
        }
        if (policy.changesRequestedStatuses().contains(status)) {
            return "CHANGES_REQUESTED";
        }
        return "CLOSED";
    }
}
