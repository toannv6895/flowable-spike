package com.example.spike.recordstore.infrastructure;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import com.example.spike.expression.api.CostLimits;
import com.example.spike.expression.api.EvalContext;
import com.example.spike.expression.api.Evaluator;
import com.example.spike.expression.api.ExpressionParser;
import com.example.spike.expression.api.ExpressionSource;
import com.example.spike.recordmodel.api.FieldDef;
import com.example.spike.recordmodel.api.FieldKind;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.RecordStoreException;
import com.example.spike.recordstore.domain.DefinitionSnapshot;
import com.example.spike.recordstore.domain.FieldTypes;

/**
 * Cầu nối tới bộ máy biểu thức (lát A). Recordstore không tự chế
 * evaluator thứ hai: nếu bean parser/evaluator chưa có mặt mà định
 * nghĩa khai computed/default/requiredWhen thì ghi bị chặn rõ
 * (fail-closed), không lưu giá trị client gửi hay null im lặng.
 * Khi lát A merge, bean tự được nhặt qua {@link ObjectProvider}.
 */
@Component
@Profile("postgres")
class ComputedFields {

    static final String ENGINE_UNAVAILABLE =
            "RECORD_EXPRESSION_ENGINE_UNAVAILABLE";

    private final ObjectProvider<ExpressionParser> parser;
    private final ObjectProvider<Evaluator> evaluator;

    ComputedFields(ObjectProvider<ExpressionParser> parser,
                   ObjectProvider<Evaluator> evaluator) {
        this.parser = parser;
        this.evaluator = evaluator;
    }

    boolean hasExpressions(DefinitionSnapshot def) {
        return def.fields().stream().anyMatch(f ->
                f.computedExpression() != null
                        || f.defaultExpression() != null
                        || f.requiredWhen() != null
                        || (f.hasMovement()
                                && f.movement().guard() != null
                                && !f.movement().guard().isBlank())
                        || (f.hasRollup()
                                && f.rollup().filter() != null
                                && !f.rollup().filter().isBlank()))
                || def.definition().safeConstraints().stream()
                        .anyMatch(c -> c != null
                                && c.expression() != null
                                && !c.expression().isBlank());
    }

    void requireEngineIfNeeded(DefinitionSnapshot def) {
        if (hasExpressions(def)
                && (parser.getIfAvailable() == null
                || evaluator.getIfAvailable() == null)) {
            throw new RecordStoreException(ENGINE_UNAVAILABLE,
                    "Loại " + def.typeKey()
                            + " có biểu thức computed/default nhưng bộ máy "
                            + "biểu thức chưa sẵn sàng, chưa ghi được");
        }
    }

    /** Giá trị mặc định cho trường vắng mặt khi tạo mới. */
    Map<String, Object> defaults(DefinitionSnapshot def,
                                 Map<String, Object> input,
                                 ActorContext actor) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (FieldDef field : def.fields()) {
            if (field.defaultExpression() != null
                    && field.computedExpression() == null
                    && !field.hasMovement() && !field.hasRollup()
                    && (input == null || input.get(field.name()) == null)) {
                Object value = evaluate(field.defaultExpression(), def,
                        input == null ? Map.of() : input, Map.of(), actor);
                if (value != null) {
                    out.put(field.name(), value);
                }
            }
        }
        return out;
    }

    /**
     * Tính lại mọi trường computed trên dữ liệu hiện tại + dòng con.
     * Giá trị trả về chưa chuẩn hoá; {@code DataNormalizer} ép kiểu.
     */
    Map<String, Object> compute(DefinitionSnapshot def,
                                Map<String, Object> data,
                                Map<String, List<Map<String, Object>>> children,
                                ActorContext actor) {
        Map<String, Object> out = new LinkedHashMap<>();
        // QA Q2 vong 2: computed chuoi nhieu tang (pay4 = pay2 * 2,
        // pay2 = salary * 2) phai thay gia tri computed vua suy ra,
        // khong chi data goc — lap fixpoint co tran so truong,
        // dung khi khong doi (chu trinh thi tran chan, khong treo).
        Map<String, Object> working = new LinkedHashMap<>(
                data == null ? Map.of() : data);
        int rounds = Math.max(1, def.fields().size());
        for (int round = 0; round < rounds; round++) {
            boolean changed = false;
            for (FieldDef field : def.fields()) {
                if (field.computedExpression() != null) {
                    Object value = evaluate(field.computedExpression(),
                            def, working, children, actor);
                    if (value != null && !value.equals(
                            working.get(field.name()))) {
                        working.put(field.name(), value);
                        out.put(field.name(), value);
                        changed = true;
                    }
                }
            }
            if (!changed) {
                break;
            }
        }
        return out;
    }

    /** requiredWhen đúng mà trường vắng mặt = lỗi bắt buộc. */
    void checkRequiredWhen(DefinitionSnapshot def,
                           Map<String, Object> data,
                           ActorContext actor) {
        for (FieldDef field : def.fields()) {
            if (field.requiredWhen() != null
                    && data.get(field.name()) == null) {
                Object value = evaluate(field.requiredWhen(), def, data,
                        Map.of(), actor);
                if (Boolean.TRUE.equals(value)) {
                    throw new RecordStoreException(
                            com.example.spike.recordstore.api.ErrorCodes
                                    .VALIDATION_FAILED,
                            "Trường " + field.name()
                                    + " là bắt buộc trong điều kiện này");
                }
            }
        }
    }

    /**
     * Guard transition GĐ2: không đúng boolean true = chặn cạnh.
     * Ngữ cảnh đầy đủ (F-04): {@code record} gồm trường khai báo +
     * trường hệ thống + reference một cấp đã nạp thành map;
     * {@code children} là dòng con thật để {@code sum(...)} không
     * tính trên tập rỗng.
     */
    void checkGuard(DefinitionSnapshot def,
                    com.example.spike.recordmodel.api.StateTransition t,
                    Map<String, Object> record,
                    Map<String, List<Map<String, Object>>> children,
                    ActorContext actor) {
        if (t.guardExpression() == null || t.guardExpression().isBlank()) {
            return;
        }
        if (parser.getIfAvailable() == null
                || evaluator.getIfAvailable() == null) {
            throw new RecordStoreException(ENGINE_UNAVAILABLE,
                    "Transition " + t.name()
                            + " có guard nhưng bộ máy biểu thức chưa sẵn sàng");
        }
        Object value = evaluate(
                ExpressionSource.of(t.guardExpression(), 2),
                def, record, children, actor);
        if (!Boolean.TRUE.equals(value)) {
            throw new RecordStoreException(
                    com.example.spike.recordstore.api.ErrorCodes
                            .INVALID_TRANSITION,
                    "Transition " + t.name()
                            + " bị guard chặn trên dữ liệu hiện tại");
        }
    }

    /**
     * Ràng buộc expression khai báo trên loại: không đúng boolean
     * true (kể cả null) là chặn ghi với thông điệp của ràng buộc.
     * Ngữ cảnh là chính bản ghi + {@code status} đích.
     */
    void checkConstraintExpression(DefinitionSnapshot def,
            com.example.spike.recordmodel.api.RecordConstraint c,
            Map<String, Object> data, String status,
            ActorContext actor) {
        if (parser.getIfAvailable() == null
                || evaluator.getIfAvailable() == null) {
            throw new RecordStoreException(ENGINE_UNAVAILABLE,
                    "Loại " + def.typeKey()
                            + " có ràng buộc biểu thức nhưng bộ máy"
                            + " biểu thức chưa sẵn sàng, chưa ghi được");
        }
        Map<String, Object> record = new LinkedHashMap<>(data);
        record.put("status", status);
        Object value = evaluate(
                ExpressionSource.of(c.expression(), 2),
                def, record, Map.of(), actor);
        if (!Boolean.TRUE.equals(value)) {
            throw new RecordStoreException(
                    com.example.spike.recordstore.api.ErrorCodes
                            .VALIDATION_FAILED,
                    c.message() == null
                            ? "Bản ghi vi phạm ràng buộc " + c.name()
                            : c.message());
        }
    }

    /**
     * Guard số dư GĐ3: biểu thức boolean trên đích đã khoá, thấy
     * {@code $balanceBefore/$balanceAfter/$delta/$target} qua biến
     * ngữ cảnh và {@code $record} là chính đích. Máy biểu thức
     * vắng mặt mà có guard = chặn fail-closed, không bỏ qua guard.
     */
    boolean evaluateBalanceGuard(String guard, DefinitionSnapshot def,
                                 Map<String, Object> targetData,
                                 java.math.BigDecimal balanceBefore,
                                 java.math.BigDecimal delta,
                                 ActorContext actor) {
        if (parser.getIfAvailable() == null
                || evaluator.getIfAvailable() == null) {
            throw new RecordStoreException(ENGINE_UNAVAILABLE,
                    "Trường biến động có guard nhưng bộ máy biểu thức "
                            + "chưa sẵn sàng, chưa ghi được");
        }
        Map<String, Object> typed = typedValues(def, targetData);
        Map<String, Object> variables = new LinkedHashMap<>();
        variables.put("balanceBefore", balanceBefore);
        variables.put("balanceAfter", balanceBefore.add(delta));
        variables.put("delta", delta);
        variables.put("target", typed);
        EvalContext context = new EvalContext(typed, Map.of(),
                actor.userId(), Instant.now(),
                ZoneId.of("Asia/Ho_Chi_Minh"), Map.of(), variables);
        Object value = evaluator.getObject().evaluate(
                parser.getObject().parse(guard, CostLimits.DEFAULT),
                context, CostLimits.DEFAULT);
        return Boolean.TRUE.equals(value);
    }

    /**
     * Filter rollup GĐ3 trên một bản ghi nguồn: {@code $source.*}
     * và {@code $record} cùng là nguồn (kèm status hệ thống do
     * caller đưa vào data). Không filter = đóng góp.
     */
    boolean evaluateRollupFilter(String filter, DefinitionSnapshot sourceDef,
                                 Map<String, Object> sourceData,
                                 ActorContext actor) {
        if (filter == null || filter.isBlank()) {
            return true;
        }
        if (parser.getIfAvailable() == null
                || evaluator.getIfAvailable() == null) {
            throw new RecordStoreException(ENGINE_UNAVAILABLE,
                    "Rollup có filter nhưng bộ máy biểu thức chưa sẵn "
                            + "sàng, chưa ghi được");
        }
        Map<String, Object> typed = typedValues(sourceDef, sourceData);
        if (sourceData.containsKey("status")) {
            typed.put("status", sourceData.get("status"));
        }
        EvalContext context = new EvalContext(typed, Map.of(),
                actor.userId(), Instant.now(),
                ZoneId.of("Asia/Ho_Chi_Minh"), Map.of(),
                Map.of("source", typed));
        Object value = evaluator.getObject().evaluate(
                parser.getObject().parse(filter, CostLimits.DEFAULT),
                context, CostLimits.DEFAULT);
        return Boolean.TRUE.equals(value);
    }

    private Object evaluate(ExpressionSource source, DefinitionSnapshot def,
                            Map<String, Object> data,
                            Map<String, List<Map<String, Object>>> children,
                            ActorContext actor) {
        requireEngineIfNeeded(def);
        // Tập con đã khai nhưng chưa có dòng nào = danh sách rỗng
        // (sum = 0, avg = null), không phải lỗi "tập con không tồn
        // tại": tạo bản ghi cha trước khi thêm dòng con là đường
        // thường (cổng §8.1, http_probe bắt được trên PG thật).
        Map<String, List<Map<String, Object>>> childCollections =
                new LinkedHashMap<>(children == null ? Map.of() : children);
        for (FieldDef field : def.fields()) {
            if (field.effectiveKind() == FieldKind.CHILD_COLLECTION) {
                childCollections.putIfAbsent(field.name(), List.of());
            }
        }
        EvalContext context = new EvalContext(
                typedValues(def, data), typedValues(def, data),
                actor.userId(), Instant.now(),
                ZoneId.of("Asia/Ho_Chi_Minh"), childCollections);
        Object result = evaluator.getObject().evaluate(
                parser.getObject().parse(source.source(), CostLimits.DEFAULT),
                context, CostLimits.DEFAULT);
        return result;
    }

    /** Decimal chuỗi trong data → BigDecimal cho evaluator. */
    static Map<String, Object> typedValues(DefinitionSnapshot def,
                                           Map<String, Object> data) {
        Map<String, Object> out = new LinkedHashMap<>();
        // Trường khai báo vắng mặt = null tường minh (GĐ5: trường
        // ẩn/không gửi không làm computed suy diễn nổ lỗi; ngữ
        // nghĩa null fail-closed của biểu thức quyết định kết quả).
        for (FieldDef field : def.fields()) {
            // Trường movement vắng mặt = số dư 0 (khởi tạo movement),
            // không phải null: computed suy từ phát sinh (vd dư cuối
            // kỳ = dư đầu + phát sinh) phải tính được ngay khi tạo,
            // trước biến động đầu tiên.
            out.put(field.name(), field.hasMovement()
                    ? BigDecimal.ZERO : null);
        }
        if (data == null) {
            return out;
        }
        for (Map.Entry<String, Object> entry : data.entrySet()) {
            FieldDef field = def.field(entry.getKey());
            Object value = entry.getValue();
            if (field != null && value instanceof String text
                    && field.effectiveKind() == FieldKind.SCALAR) {
                value = switch (FieldTypes.storageKind(field)) {
                    case NUMERIC -> new BigDecimal(text);
                    case DATE -> LocalDate.parse(text);
                    case TIMESTAMP -> Instant.parse(
                            java.time.OffsetDateTime.parse(text)
                                    .toInstant().toString());
                    default -> text;
                };
            }
            out.put(entry.getKey(), value);
        }
        return out;
    }
}
