package com.example.spike.recordstore.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.example.spike.recordstore.api.RecordApprovalBinding;

/** Khai báo duyệt generic: mặc định + phân loại kết quả + lọc báo cáo. */
class RecordApprovalBindingTest {

    private RecordApprovalBinding binding() {
        return new RecordApprovalBinding("leave_approval",
                Map.of("vi", "Duyệt đơn phép"), "leave_request",
                List.of("PENDING"), List.of("manager"), null,
                "orgUnit", "approve_leave", null, "reject", "cancel",
                List.of("APPROVED", "PAID"), List.of("REJECTED"),
                List.of("CANCELLED"), 48, 4, "code",
                List.of("code"), true);
    }

    @Test
    void outcomeClassification() {
        RecordApprovalBinding binding = binding();
        assertNull(binding.outcomeOf("PENDING"));
        assertEquals("APPROVED", binding.outcomeOf("APPROVED"));
        assertEquals("APPROVED", binding.outcomeOf("PAID"));
        assertEquals("REJECTED", binding.outcomeOf("REJECTED"));
        assertEquals("CANCELLED", binding.outcomeOf("CANCELLED"));
        assertEquals("CLOSED", binding.outcomeOf("ARCHIVED"));
    }

    @Test
    void defaultsFillPendingAndDue() {
        RecordApprovalBinding binding = new RecordApprovalBinding(
                "doc", null, "document", null, List.of("manager"),
                null, null, "approve_document", null, null, null,
                null, null, null, null, null, null, null, null);
        assertEquals(List.of("PENDING"), binding.pendingStatuses());
        assertEquals(48, binding.dueHours());
        assertEquals(true, binding.enabled());
    }

    @Test
    void explicitStatusFilterStripsDefinitionDefault() {
        Map<String, Object> definition = Map.of("and", List.of(
                Map.of("field", "status", "op", "eq",
                        "value", "APPROVED"),
                Map.of("field", "orgUnit", "op", "eq",
                        "value", "PHONG-A")));
        Map<String, Object> stripped = RecordReportService
                .stripFieldClauses(definition, "status");
        assertEquals(Map.of("field", "orgUnit", "op", "eq",
                "value", "PHONG-A"), stripped);
        assertNull(RecordReportService.stripFieldClauses(
                Map.of("field", "status", "op", "eq",
                        "value", "APPROVED"), "status"));
    }
}
