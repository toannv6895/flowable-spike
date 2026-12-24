package com.example.spike.recordstore.api;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;

/**
 * Một lần thi hành hành động khai báo (core generic GĐ2, ADR-0003).
 * Định nghĩa hành động đã publish (cụm A) ánh xạ sang hình dạng này;
 * executor không đọc định nghĩa từ DB ở lát này, bước là dữ liệu
 * khai báo thuần, không vòng lặp tự do.
 *
 * <p>{@code callerGroups} rỗng = chỉ admin tenant (fail-closed).
 * {@code idempotencyKey} bắt buộc do bề mặt cấp, phạm vi
 * {@code (tenant, actionKey)}: trùng khoá cùng payload = replay,
 * khác payload = {@code ACTION_IDEMPOTENCY_CONFLICT}.
 * {@code targetTypeKey/targetId} là đích chính (tuỳ chọn);
 * {@code expectedRowVersion} kiểm trên đích chính sau khi nạp.
 */
public record DataActionCommand(String actionKey, int actionVersion,
                                List<String> callerGroups,
                                String targetTypeKey, UUID targetId,
                                Long expectedRowVersion,
                                Map<String, Object> input,
                                List<Step> steps,
                                String idempotencyKey,
                                String correlationId) {

    public List<String> safeCallerGroups() {
        return callerGroups == null ? List.of() : callerGroups;
    }

    public Map<String, Object> safeInput() {
        return input == null ? Map.of() : input;
    }

    public List<Step> safeSteps() {
        return steps == null ? List.of() : steps;
    }

    /**
     * Bước khai báo GĐ2: create/update/delete/transition/assert
     * và forEach một cấp (GĐ2-B).
     * {@code when} là một biểu thức boolean tuỳ chọn trên
     * {@code $record} (đích chính) + {@code $input} +
     * {@code $currentUser} + {@code $now}; sai = bước SKIPPED.
     * startProcess/signal/bot qua outbox thuộc lát sau (GĐ4 relay),
     * không có trong sealed type này.
     */
    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "kind")
    @JsonSubTypes({
            @JsonSubTypes.Type(value = Step.AssertStep.class,
                    name = "assert"),
            @JsonSubTypes.Type(value = Step.CreateStep.class,
                    name = "create"),
            @JsonSubTypes.Type(value = Step.UpdateStep.class,
                    name = "update"),
            @JsonSubTypes.Type(value = Step.DeleteStep.class,
                    name = "delete"),
            @JsonSubTypes.Type(value = Step.TransitionStep.class,
                    name = "transition"),
            @JsonSubTypes.Type(value = Step.ForEachStep.class,
                    name = "forEach"),
            @JsonSubTypes.Type(value = Step.AppendMovementStep.class,
                    name = "appendMovement"),
            @JsonSubTypes.Type(value = Step.ReverseMovementsStep.class,
                    name = "reverseMovementsOf")})
    public sealed interface Step {
        String stepId();

        String when();

        /** Điều kiện chặn: sai = rollback toàn bộ, khoá không bị tiêu. */
        record AssertStep(String stepId, String when, String expression,
                          String errorCode, String message) implements Step {
        }

        /**
         * Tạo bản ghi; {@code parentStepId} trỏ bước create trước đó
         * (dòng con), hoặc {@code parentId} tường minh.
         */
        record CreateStep(String stepId, String when, String typeKey,
                          UUID parentId, String parentStepId,
                          String businessKey, String externalId,
                          Map<String, FieldValue> fieldValues)
                implements Step {
        }

        /** Vá trường trên đích (targetId null = đích chính). */
        record UpdateStep(String stepId, String when, String typeKey,
                          UUID targetId,
                          Map<String, FieldValue> fieldValues)
                implements Step {
        }

        record DeleteStep(String stepId, String when, String typeKey,
                          UUID targetId) implements Step {
        }

        /** Chiếm trạng thái theo cạnh đã khai (targetId null = đích chính). */
        record TransitionStep(String stepId, String when, String typeKey,
                              UUID targetId, String transitionName)
                implements Step {
        }

        /**
         * Mở rộng một cấp (GĐ2-B, D-G2-3): chạy bước trong
         * (create/update/delete/transition, không assert, không
         * lồng forEach) cho từng phần tử của nguồn, theo thứ tự xác
         * định (mảng đầu vào: thứ tự gửi; tập con: lineNo, id).
         * Không biến tích luỹ. {@code inner.stepId} phải bằng
         * {@code stepId} của bước forEach; đích của bước trong
         * update/delete/transition lấy từ phần tử (targetId của
         * bước trong phải null, typeKey bắt buộc). Trần phần tử
         * governor 200/bước, bước mở rộng toàn lệnh 500.
         */
        record ForEachStep(String stepId, String when,
                           ForEachSource source, Step inner)
                implements Step {
        }

        /**
         * Ghi biến động chỉ-ghi-thêm (GĐ3): đa trường trong
         * {@code deltas} nguyên tử một đích; nằm trong forEach thì
         * mọi phần tử là đa đích nguyên tử một lần gọi store
         * (tiền-khoá chuẩn hoá, một phần tử hỏng rollback toàn bộ).
         * {@code targetKind}: {@code self} (đích chính),
         * {@code explicit} (typeKey+targetId), {@code reference}
         * (referenceField trên đích chính), {@code key}
         * (typeKey+businessKey, onMissing create = create-or-get),
         * {@code item}/{@code itemReference} trong forEach.
         * Delta là FieldValue decimal (chuỗi/BigDecimal, không
         * float); biểu thức thấy {@code $record/$input/$item}.
         * Chứng từ nguồn của biến động là đích chính của lệnh.
         * {@code movementKind}: NORMAL (mặc định)/OPENING/ADJUSTMENT
         * (không đặt tên {@code kind}: trùng khoá phân loại bước
         * {@code @JsonTypeInfo} khiến Jackson ghi đè/đánh rơi).
         */
        record AppendMovementStep(String stepId, String when,
                                  String targetKind, String typeKey,
                                  UUID targetId, String referenceField,
                                  FieldValue businessKey, String onMissing,
                                  Map<String, FieldValue> createFields,
                                  Map<String, FieldValue> deltas,
                                  FieldValue reason, boolean guardOverride,
                                  String movementKind) implements Step {
        }

        /**
         * Đảo mọi biến động NORMAL chưa đảo của đích chính (chứng
         * từ nguồn), thứ tự ngược seq, nguyên tử. Không có gì để
         * đảo = NOTHING_TO_REVERSE/ALREADY_REVERSED trừ khi
         * {@code allowEmpty}.
         */
        record ReverseMovementsStep(String stepId, String when,
                                    boolean allowEmpty, FieldValue reason,
                                    boolean guardOverride) implements Step {
        }
    }

    /** Nguồn phần tử forEach: mảng đầu vào hoặc tập con của cha. */
    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "kind")
    @JsonSubTypes({
            @JsonSubTypes.Type(value = ForEachSource.InputArray.class,
                    name = "inputArray"),
            @JsonSubTypes.Type(
                    value = ForEachSource.ChildCollection.class,
                    name = "childCollection")})
    public sealed interface ForEachSource {

        /** Mảng trong {@code input[inputName]}; phần tử là map/scalar. */
        record InputArray(String inputName) implements ForEachSource {
        }

        /**
         * Tập dòng con {@code childField} của bản ghi cha:
         * {@code parentStepId} (bước create trước) hoặc
         * {@code parentId} tường minh, cả hai null = đích chính.
         * Phần tử là bản ghi con đã khoá; bước trong
         * update/delete/transition áp lên chính dòng con, create
         * tạo bản ghi con của từng dòng con.
         */
        record ChildCollection(UUID parentId, String parentStepId,
                               String childField)
                implements ForEachSource {
        }
    }

    /** Giá trị trường khai báo: hằng, đầu vào, biểu thức, hoặc id bước trước. */
    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "kind")
    @JsonSubTypes({
            @JsonSubTypes.Type(value = FieldValue.Literal.class,
                    name = "literal"),
            @JsonSubTypes.Type(value = FieldValue.InputRef.class,
                    name = "input"),
            @JsonSubTypes.Type(value = FieldValue.Expression.class,
                    name = "expression"),
            @JsonSubTypes.Type(value = FieldValue.StepRef.class,
                    name = "step"),
            @JsonSubTypes.Type(value = FieldValue.ItemRef.class,
                    name = "item")})
    public sealed interface FieldValue {
        record Literal(Object value) implements FieldValue {
        }

        record InputRef(String inputName) implements FieldValue {
        }

        record Expression(String expression) implements FieldValue {
        }

        /** Id bản ghi do bước create trước đó tạo (vd reference). */
        record StepRef(String stepId) implements FieldValue {
        }

        /**
         * Trường của phần tử forEach hiện tại (chỉ hợp lệ trong
         * bước trong của ForEachStep); {@code fieldName} null =
         * toàn bộ phần tử scalar. Thiếu trường = lỗi đầu vào,
         * rollback, không bỏ qua im lặng.
         */
        record ItemRef(String fieldName) implements FieldValue {
        }
    }
}
