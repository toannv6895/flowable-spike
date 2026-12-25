package com.example.spike.design.api;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Typed contract cho model BPMN/CMMN/DMN (P1, own-decision).
 * Tham khảo Camunda call activity: binding latest/deployment/
 * version + in/out mapping khai báo là hợp đồng. Adopt ba chế độ
 * binding đó (deployment = version đi cùng lần deploy của model
 * gọi, ở đây rút gọn thành pin theo contract version đã ghi khi
 * đăng ký consumer); tự tạo registry contract version hoá +
 * kiểm tra payload + phân tích breaking/impact trên store model
 * hiện có. Kiểu dữ liệu khớp CaseDataContractEnforcer của CMMN.
 */
public final class TypedContractModels {

    private TypedContractModels() {
    }

    public static final List<String> MODEL_TYPES =
            List.of("bpmn", "cmmn", "dmn");
    public static final List<String> FIELD_TYPES = List.of(
            "string", "long", "double", "boolean", "date",
            "datetime", "object", "array", "any");
    public static final String BINDING_LATEST = "latest";
    public static final String BINDING_VERSION = "version";
    public static final String BINDING_DEPLOYMENT = "deployment";
    public static final List<String> BINDING_MODES = List.of(
            BINDING_LATEST, BINDING_VERSION, BINDING_DEPLOYMENT);

    /** Một trường input/output của hợp đồng. */
    public record ContractField(String name, String type,
                                boolean required,
                                String description) {
    }

    /** Nội dung hợp đồng ghi vào (expectedVersion chống ghi đè). */
    public record ContractDefinition(List<ContractField> inputs,
                                     List<ContractField> outputs,
                                     Integer expectedVersion) {
    }

    /** Một version hợp đồng đọc ra, kèm version model lúc ghi. */
    public record ContractView(String tenantId, String modelType,
                               String modelKey, int contractVersion,
                               int modelVersion, String contentHash,
                               List<ContractField> inputs,
                               List<ContractField> outputs,
                               String updatedBy, Instant updatedAt) {
    }

    /** Kết quả ghi: hợp đồng mới + thay đổi so bản trước. */
    public record ContractSaveResult(ContractView contract,
                                     boolean breaking,
                                     List<String> changes) {
    }

    /** Vi phạm khi kiểm tra payload theo hợp đồng. */
    public record ContractViolation(String field, String code,
                                    String message) {
    }

    public record ContractValidation(String direction, boolean valid,
                                     List<ContractViolation>
                                             violations,
                                     List<String> undeclared) {
    }

    /**
     * Consumer ghim vào provider: mode latest luôn theo bản mới,
     * version ghim contract version cố định, deployment ghim
     * contract version tại thời điểm đăng ký.
     */
    public record ContractPin(String tenantId, String consumerType,
                              String consumerKey, String providerType,
                              String providerKey, String bindingMode,
                              Integer pinnedContractVersion,
                              String createdBy, Instant updatedAt) {
    }

    /** Phân giải binding thành version hiệu lực. */
    public record ContractResolve(String providerType,
                                  String providerKey,
                                  String bindingMode,
                                  int contractVersion,
                                  int modelVersion,
                                  boolean stale) {
    }

    /**
     * Ảnh hưởng của bản hợp đồng mới nhất: breaking so bản trước
     * và consumer nào bị chạm (latest luôn chạm khi breaking,
     * pin cũ chạm khi provider đã đi xa hơn bản ghim).
     */
    public record ContractImpact(String modelType, String modelKey,
                                 int contractVersion,
                                 boolean breaking,
                                 List<String> changes,
                                 List<ContractPin> consumers,
                                 List<String> affectedConsumers) {
    }

    /** Yêu cầu kiểm tra payload. */
    public record ValidateRequest(String direction,
                                  Map<String, Object> values) {
    }

    /** Yêu cầu đăng ký pin từ consumer. */
    public record PinRequest(String consumerType, String consumerKey,
                             String bindingMode,
                             Integer pinnedContractVersion) {
    }
}
