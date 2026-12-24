package com.example.spike.recordstore.application;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.regex.Pattern;

import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.DataActionCommand;
import com.example.spike.recordstore.api.ErrorCodes;
import com.example.spike.recordstore.api.RecordStoreException;
import tools.jackson.databind.ObjectMapper;

/**
 * Kiểm tĩnh lệnh hành động + payload hash chuẩn hoá cho
 * idempotency (ADR-0003). Logic thuần, không DB: cùng payload
 * logic (thứ tự khoá input khác nhau, số 1 vs 1.0) cho cùng hash;
 * khác actor/version/đích/input/bước cho hash khác.
 */
public final class DataActionPayloads {

    public static final int MAX_STEPS = 50;
    public static final int MAX_INPUT_BYTES = 256 * 1024;
    /** Trần governor GĐ2-B (thiết kế 02 mục 5): chỉ hạ thấp được. */
    public static final int MAX_FOREACH_ELEMENTS = 200;
    public static final int MAX_EXPANDED_STEPS = 500;
    public static final int MAX_RECORDS_WRITTEN = 500;
    public static final int MAX_LOCKED_RECORDS = 1_000;

    private static final Pattern ACTION_KEY =
            Pattern.compile("^[A-Za-z][A-Za-z0-9_.-]{0,99}$");
    private static final Pattern STEP_ID =
            Pattern.compile("^[a-z][a-z0-9_]{0,63}$");
    private static final Pattern IDEMPOTENCY_KEY =
            Pattern.compile("^[A-Za-z0-9._:-]{8,128}$");
    // normalize() đưa mọi map về TreeMap nên thứ tự khoá xác định.
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private DataActionPayloads() {
    }

    /** Lỗi ở pha này không tiêu khoá idempotency, không ghi gì. */
    public static void validate(DataActionCommand command) {
        if (command == null || command.actionKey() == null
                || !ACTION_KEY.matcher(command.actionKey()).matches()) {
            throw invalid("actionKey không hợp lệ");
        }
        if (command.actionVersion() < 1) {
            throw invalid("actionVersion phải >= 1");
        }
        if (command.idempotencyKey() == null
                || command.idempotencyKey().isBlank()) {
            throw new RecordStoreException(
                    ErrorCodes.ACTION_IDEMPOTENCY_KEY_REQUIRED,
                    "Thiếu khoá idempotency: bề mặt phải cấp khoá cho "
                            + "mỗi ý định thi hành");
        }
        if (!IDEMPOTENCY_KEY.matcher(command.idempotencyKey()).matches()) {
            throw invalid("Khoá idempotency phải 8-128 ký tự "
                    + "[A-Za-z0-9._:-]");
        }
        for (String group : command.safeCallerGroups()) {
            if (group == null || group.isBlank()) {
                throw invalid("callerGroups chứa nhóm trống");
            }
        }
        List<DataActionCommand.Step> steps = command.safeSteps();
        if (steps.isEmpty()) {
            throw invalid("Hành động phải có ít nhất 1 bước");
        }
        if (steps.size() > MAX_STEPS) {
            throw new RecordStoreException(
                    ErrorCodes.ACTION_GOVERNOR_LIMIT,
                    "Số bước " + steps.size() + " vượt trần " + MAX_STEPS);
        }
        Set<String> seen = new LinkedHashSet<>();
        Set<String> createdSteps = new LinkedHashSet<>();
        for (DataActionCommand.Step step : steps) {
            if (step == null || step.stepId() == null
                    || !STEP_ID.matcher(step.stepId()).matches()) {
                throw invalid("stepId không hợp lệ: "
                        + (step == null ? null : step.stepId()));
            }
            if (!seen.add(step.stepId())) {
                throw invalid("Trùng stepId " + step.stepId());
            }
            validateStep(command, step, createdSteps, false);
            if (step instanceof DataActionCommand.Step.CreateStep) {
                createdSteps.add(step.stepId());
            }
        }
        if (canonical(command.safeInput()).getBytes(StandardCharsets.UTF_8)
                .length > MAX_INPUT_BYTES) {
            throw new RecordStoreException(
                    ErrorCodes.ACTION_GOVERNOR_LIMIT,
                    "Đầu vào vượt trần " + MAX_INPUT_BYTES + " byte");
        }
    }

    private static void validateStep(DataActionCommand command,
                                     DataActionCommand.Step step,
                                     Set<String> createdSteps,
                                     boolean inForEach) {
        switch (step) {
            case DataActionCommand.Step.ForEachStep forEach -> {
                if (inForEach) {
                    throw invalid("forEach không lồng nhau (một cấp): "
                            + step.stepId());
                }
                validateForEach(command, forEach, createdSteps);
            }
            case DataActionCommand.Step.AssertStep assertStep -> {
                if (inForEach) {
                    throw invalid("Bước assert không nằm trong forEach: "
                            + step.stepId());
                }
                if (blank(assertStep.expression())) {
                    throw invalid("Bước assert " + step.stepId()
                            + " thiếu biểu thức");
                }
                if (assertStep.errorCode() != null
                        && !assertStep.errorCode().startsWith("GUARD_")) {
                    throw invalid("errorCode của assert phải có tiền tố "
                            + "GUARD_ để không trùng mã hệ thống");
                }
            }
            case DataActionCommand.Step.CreateStep create -> {
                if (blank(create.typeKey())) {
                    throw invalid("Bước create " + step.stepId()
                            + " thiếu typeKey");
                }
                if (create.parentStepId() != null
                        && !createdSteps.contains(create.parentStepId())) {
                    throw invalid("Bước create " + step.stepId()
                            + " trỏ parentStepId chưa tạo: "
                            + create.parentStepId());
                }
                if (inForEach && (!blank(create.businessKey())
                        || !blank(create.externalId()))) {
                    throw invalid("Bước create trong forEach "
                            + step.stepId() + " không khai "
                            + "businessKey/externalId hằng (trùng mọi "
                            + "phần tử); khoá theo phần tử là mở rộng sau");
                }
                validateFieldValues(step, create.fieldValues(),
                        createdSteps, inForEach);
            }
            case DataActionCommand.Step.UpdateStep update -> {
                requireTarget(command, step, update.typeKey(),
                        update.targetId(), inForEach);
                validateFieldValues(step, update.fieldValues(),
                        createdSteps, inForEach);
            }
            case DataActionCommand.Step.DeleteStep delete ->
                    requireTarget(command, step, delete.typeKey(),
                            delete.targetId(), inForEach);
            case DataActionCommand.Step.TransitionStep transition -> {
                requireTarget(command, step, transition.typeKey(),
                        transition.targetId(), inForEach);
                if (blank(transition.transitionName())) {
                    throw invalid("Bước transition " + step.stepId()
                            + " thiếu transitionName");
                }
            }
            case DataActionCommand.Step.AppendMovementStep append ->
                    validateAppend(command, append, createdSteps,
                            inForEach);
            case DataActionCommand.Step.ReverseMovementsStep reverse -> {
                if (inForEach) {
                    throw invalid("Bước reverseMovementsOf "
                            + step.stepId()
                            + " không nằm trong forEach");
                }
                if (command.targetId() == null) {
                    throw invalid("Bước reverseMovementsOf "
                            + step.stepId()
                            + " cần đích chính là chứng từ nguồn");
                }
                validateFieldValue(step, reverse.reason(), createdSteps,
                        false);
            }
        }
    }

    private static void validateAppend(
            DataActionCommand command,
            DataActionCommand.Step.AppendMovementStep append,
            Set<String> createdSteps, boolean inForEach) {
        String kind = append.targetKind() == null ? "self"
                : append.targetKind();
        switch (kind) {
            case "self" -> {
                if (inForEach) {
                    throw invalid("Bước appendMovement " + append.stepId()
                            + " trong forEach dùng targetKind item/"
                            + "itemReference/key, không dùng self");
                }
                if (command.targetId() == null) {
                    throw invalid("Bước appendMovement " + append.stepId()
                            + " targetKind self cần đích chính của lệnh");
                }
            }
            case "explicit" -> {
                if (blank(append.typeKey()) || append.targetId() == null) {
                    throw invalid("Bước appendMovement " + append.stepId()
                            + " targetKind explicit cần typeKey+targetId");
                }
                if (inForEach) {
                    throw invalid("Bước appendMovement " + append.stepId()
                            + " trong forEach không khai đích explicit "
                            + "hằng (lặp cùng đích mọi phần tử)");
                }
            }
            case "reference" -> {
                if (inForEach) {
                    throw invalid("Bước appendMovement " + append.stepId()
                            + " trong forEach dùng itemReference thay "
                            + "reference");
                }
                if (blank(append.typeKey())
                        || blank(append.referenceField())
                        || command.targetId() == null) {
                    throw invalid("Bước appendMovement " + append.stepId()
                            + " targetKind reference cần typeKey, "
                            + "referenceField và đích chính");
                }
            }
            case "key" -> {
                if (blank(append.typeKey())
                        || append.businessKey() == null) {
                    throw invalid("Bước appendMovement " + append.stepId()
                            + " targetKind key cần typeKey+businessKey");
                }
                if (append.onMissing() != null
                        && !"create".equals(append.onMissing())
                        && !"fail".equals(append.onMissing())) {
                    throw invalid("Bước appendMovement " + append.stepId()
                            + " onMissing chỉ nhận create/fail");
                }
                validateFieldValue(append, append.businessKey(),
                        createdSteps, inForEach);
                validateFieldValues(append, append.createFields(),
                        createdSteps, inForEach);
            }
            case "item", "itemReference" -> {
                if (!inForEach) {
                    throw invalid("Bước appendMovement " + append.stepId()
                            + " targetKind " + kind
                            + " chỉ hợp lệ trong forEach");
                }
                if (blank(append.typeKey())) {
                    throw invalid("Bước appendMovement " + append.stepId()
                            + " thiếu typeKey của đích");
                }
                if ("itemReference".equals(kind)
                        && blank(append.referenceField())) {
                    throw invalid("Bước appendMovement " + append.stepId()
                            + " targetKind itemReference cần "
                            + "referenceField");
                }
            }
            default -> throw invalid("Bước appendMovement "
                    + append.stepId() + " có targetKind không hỗ trợ: "
                    + kind);
        }
        if (append.deltas() == null || append.deltas().isEmpty()) {
            throw invalid("Bước appendMovement " + append.stepId()
                    + " phải khai ít nhất một delta");
        }
        if (append.deltas().size() > 8) {
            throw invalid("Bước appendMovement " + append.stepId()
                    + " có " + append.deltas().size()
                    + " trường delta, trần là 8");
        }
        validateFieldValues(append, append.deltas(), createdSteps,
                inForEach);
        validateFieldValue(append, append.reason(), createdSteps,
                inForEach);
        if (append.movementKind() != null
                && !Set.of("NORMAL", "OPENING", "ADJUSTMENT")
                        .contains(append.movementKind())) {
            throw invalid("Bước appendMovement " + append.stepId()
                    + " kind chỉ nhận NORMAL/OPENING/ADJUSTMENT");
        }
        if ("ADJUSTMENT".equals(append.movementKind()) && append.reason() == null) {
            throw invalid("Bước appendMovement " + append.stepId()
                    + " kind ADJUSTMENT bắt buộc khai reason");
        }
    }

    private static void validateFieldValue(
            DataActionCommand.Step step,
            DataActionCommand.FieldValue value,
            Set<String> createdSteps, boolean inForEach) {
        if (value == null) {
            return;
        }
        validateFieldValues(step, Map.of("value", value), createdSteps,
                inForEach);
    }

    private static void validateForEach(DataActionCommand command,
                                        DataActionCommand.Step.ForEachStep
                                                forEach,
                                        Set<String> createdSteps) {
        if (forEach.source() == null || forEach.inner() == null) {
            throw invalid("Bước forEach " + forEach.stepId()
                    + " thiếu source/inner");
        }
        if (!forEach.stepId().equals(forEach.inner().stepId())) {
            throw invalid("Bước trong của forEach " + forEach.stepId()
                    + " phải mang cùng stepId");
        }
        switch (forEach.source()) {
            case DataActionCommand.ForEachSource.InputArray array -> {
                if (blank(array.inputName())) {
                    throw invalid("forEach " + forEach.stepId()
                            + " thiếu inputName");
                }
                Object value = command.safeInput().get(array.inputName());
                if (value != null && !(value instanceof List<?>)) {
                    throw invalid("Đầu vào " + array.inputName()
                            + " của forEach " + forEach.stepId()
                            + " phải là mảng");
                }
                if (value instanceof List<?> list
                        && list.size() > MAX_FOREACH_ELEMENTS) {
                    throw new RecordStoreException(
                            ErrorCodes.ACTION_GOVERNOR_LIMIT,
                            "forEach " + forEach.stepId() + " có "
                                    + list.size() + " phần tử, vượt trần "
                                    + MAX_FOREACH_ELEMENTS);
                }
            }
            case DataActionCommand.ForEachSource.ChildCollection child -> {
                if (blank(child.childField())) {
                    throw invalid("forEach " + forEach.stepId()
                            + " thiếu childField");
                }
                if (child.parentId() != null
                        && child.parentStepId() != null) {
                    throw invalid("forEach " + forEach.stepId()
                            + " chỉ khai một trong parentId/parentStepId");
                }
                if (child.parentStepId() != null
                        && !createdSteps.contains(child.parentStepId())) {
                    throw invalid("forEach " + forEach.stepId()
                            + " trỏ parentStepId chưa tạo: "
                            + child.parentStepId());
                }
                if (child.parentId() == null
                        && child.parentStepId() == null
                        && command.targetId() == null) {
                    throw invalid("forEach " + forEach.stepId()
                            + " thiếu cha (parentId/parentStepId/đích "
                            + "chính)");
                }
                if (forEach.inner() instanceof
                        DataActionCommand.Step.CreateStep create
                        && (create.parentId() != null
                        || create.parentStepId() != null)) {
                    throw invalid("Bước create trong forEach tập con "
                            + forEach.stepId() + " không khai cha riêng "
                            + "(cha là từng dòng con)");
                }
            }
        }
        validateStep(command, forEach.inner(), createdSteps, true);
    }

    private static void requireTarget(DataActionCommand command,
                                      DataActionCommand.Step step,
                                      String typeKey, UUID targetId,
                                      boolean inForEach) {
        if (inForEach) {
            // Đích lấy từ phần tử: typeKey bắt buộc để kiểm loại,
            // targetId hằng bị cấm (lặp cùng đích mọi phần tử).
            if (blank(typeKey)) {
                throw invalid("Bước " + step.stepId()
                        + " trong forEach thiếu typeKey của đích");
            }
            if (targetId != null) {
                throw invalid("Bước " + step.stepId()
                        + " trong forEach không khai targetId hằng "
                        + "(đích lấy từ phần tử)");
            }
            return;
        }
        boolean hasOwn = !blank(typeKey) && targetId != null;
        boolean hasCommandTarget = !blank(command.targetTypeKey())
                && command.targetId() != null;
        if (!hasOwn && !hasCommandTarget) {
            throw invalid("Bước " + step.stepId()
                    + " thiếu đích (typeKey + targetId của bước hoặc "
                    + "đích chính của lệnh)");
        }
    }

    private static void validateFieldValues(
            DataActionCommand.Step step,
            Map<String, DataActionCommand.FieldValue> fieldValues,
            Set<String> createdSteps, boolean inForEach) {
        if (fieldValues == null) {
            return;
        }
        for (Map.Entry<String, DataActionCommand.FieldValue> entry
                : fieldValues.entrySet()) {
            if (blank(entry.getKey()) || entry.getValue() == null) {
                throw invalid("Bước " + step.stepId()
                        + " có fieldValues không hợp lệ");
            }
            if (entry.getValue()
                    instanceof DataActionCommand.FieldValue.StepRef ref
                    && !createdSteps.contains(ref.stepId())) {
                throw invalid("Bước " + step.stepId()
                        + " trỏ StepRef chưa tạo: " + ref.stepId());
            }
            if (entry.getValue()
                    instanceof DataActionCommand.FieldValue.InputRef ref
                    && blank(ref.inputName())) {
                throw invalid("Bước " + step.stepId()
                        + " có InputRef thiếu tên");
            }
            if (entry.getValue()
                    instanceof DataActionCommand.FieldValue.Expression ref
                    && blank(ref.expression())) {
                throw invalid("Bước " + step.stepId()
                        + " có Expression trống");
            }
            if (entry.getValue()
                    instanceof DataActionCommand.FieldValue.ItemRef
                    && !inForEach) {
                throw invalid("Bước " + step.stepId()
                        + " dùng ItemRef ngoài forEach");
            }
        }
    }

    /**
     * SHA-256 JSON chuẩn hoá của payload ý định: gồm actor (cùng
     * khoá người khác dùng lại = xung đột, không replay kết quả của
     * người khác), không gồm correlationId/thời gian.
     */
    public static String payloadHash(ActorContext actor,
                                     DataActionCommand command) {
        Map<String, Object> root = new TreeMap<>();
        root.put("actionKey", command.actionKey());
        root.put("actionVersion", command.actionVersion());
        root.put("actorId", actor.userId());
        root.put("targetTypeKey", command.targetTypeKey());
        root.put("targetId", command.targetId() == null ? null
                : command.targetId().toString());
        root.put("expectedRowVersion", command.expectedRowVersion());
        root.put("input", command.safeInput());
        List<Object> steps = new ArrayList<>();
        for (DataActionCommand.Step step : command.safeSteps()) {
            steps.add(stepNode(step));
        }
        root.put("steps", steps);
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(
                    canonical(root).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 không khả dụng", e);
        }
    }

    /**
     * Id bản ghi tạo xác định theo phạm vi idempotency + bước:
     * retry sau rollback mơ hồ không sinh bản ghi thứ hai.
     */
    public static UUID deterministicCreateId(ActorContext actor,
                                             DataActionCommand command,
                                             String stepId) {
        String scope = actor.tenantId() + "|" + command.actionKey()
                + "|" + command.idempotencyKey() + "|" + stepId;
        return UUID.nameUUIDFromBytes(
                scope.getBytes(StandardCharsets.UTF_8));
    }

    /** Id xác định cho phần tử thứ {@code index} của bước forEach. */
    public static UUID deterministicCreateId(ActorContext actor,
                                             DataActionCommand command,
                                             String stepId, int index) {
        String scope = actor.tenantId() + "|" + command.actionKey()
                + "|" + command.idempotencyKey() + "|" + stepId
                + "|" + index;
        return UUID.nameUUIDFromBytes(
                scope.getBytes(StandardCharsets.UTF_8));
    }

    private static Map<String, Object> stepNode(
            DataActionCommand.Step step) {
        Map<String, Object> node = new TreeMap<>();
        node.put("stepId", step.stepId());
        node.put("when", step.when());
        switch (step) {
            case DataActionCommand.Step.AssertStep s -> {
                node.put("kind", "assert");
                node.put("expression", s.expression());
                node.put("errorCode", s.errorCode());
                node.put("message", s.message());
            }
            case DataActionCommand.Step.CreateStep s -> {
                node.put("kind", "create");
                node.put("typeKey", s.typeKey());
                node.put("parentId", uuid(s.parentId()));
                node.put("parentStepId", s.parentStepId());
                node.put("businessKey", s.businessKey());
                node.put("externalId", s.externalId());
                node.put("fieldValues", fieldValueNodes(s.fieldValues()));
            }
            case DataActionCommand.Step.UpdateStep s -> {
                node.put("kind", "update");
                node.put("typeKey", s.typeKey());
                node.put("targetId", uuid(s.targetId()));
                node.put("fieldValues", fieldValueNodes(s.fieldValues()));
            }
            case DataActionCommand.Step.DeleteStep s -> {
                node.put("kind", "delete");
                node.put("typeKey", s.typeKey());
                node.put("targetId", uuid(s.targetId()));
            }
            case DataActionCommand.Step.TransitionStep s -> {
                node.put("kind", "transition");
                node.put("typeKey", s.typeKey());
                node.put("targetId", uuid(s.targetId()));
                node.put("transitionName", s.transitionName());
            }
            case DataActionCommand.Step.AppendMovementStep s -> {
                node.put("kind", "appendMovement");
                node.put("targetKind", s.targetKind());
                node.put("typeKey", s.typeKey());
                node.put("targetId", uuid(s.targetId()));
                node.put("referenceField", s.referenceField());
                node.put("businessKey", s.businessKey() == null ? null
                        : fieldValueNodes(
                                Map.of("businessKey", s.businessKey())));
                node.put("onMissing", s.onMissing());
                node.put("createFields",
                        fieldValueNodes(s.createFields()));
                node.put("deltas", fieldValueNodes(s.deltas()));
                node.put("reason", s.reason() == null ? null
                        : fieldValueNodes(Map.of("reason", s.reason())));
                node.put("guardOverride", s.guardOverride());
                node.put("movementKind", s.movementKind());
            }
            case DataActionCommand.Step.ReverseMovementsStep s -> {
                node.put("kind", "reverseMovementsOf");
                node.put("allowEmpty", s.allowEmpty());
                node.put("reason", s.reason() == null ? null
                        : fieldValueNodes(Map.of("reason", s.reason())));
                node.put("guardOverride", s.guardOverride());
            }
            case DataActionCommand.Step.ForEachStep s -> {
                node.put("kind", "forEach");
                Map<String, Object> source = new TreeMap<>();
                switch (s.source()) {
                    case DataActionCommand.ForEachSource.InputArray a -> {
                        source.put("kind", "inputArray");
                        source.put("inputName", a.inputName());
                    }
                    case DataActionCommand.ForEachSource.ChildCollection c -> {
                        source.put("kind", "childCollection");
                        source.put("parentId", uuid(c.parentId()));
                        source.put("parentStepId", c.parentStepId());
                        source.put("childField", c.childField());
                    }
                    case null -> source.put("kind", null);
                }
                node.put("source", source);
                node.put("inner", s.inner() == null ? null
                        : stepNode(s.inner()));
            }
        }
        return node;
    }

    private static Map<String, Object> fieldValueNodes(
            Map<String, DataActionCommand.FieldValue> fieldValues) {
        Map<String, Object> out = new TreeMap<>();
        if (fieldValues == null) {
            return out;
        }
        for (Map.Entry<String, DataActionCommand.FieldValue> entry
                : fieldValues.entrySet()) {
            Map<String, Object> node = new TreeMap<>();
            switch (entry.getValue()) {
                case DataActionCommand.FieldValue.Literal v -> {
                    node.put("kind", "literal");
                    node.put("value", v.value());
                }
                case DataActionCommand.FieldValue.InputRef v -> {
                    node.put("kind", "input");
                    node.put("inputName", v.inputName());
                }
                case DataActionCommand.FieldValue.Expression v -> {
                    node.put("kind", "expression");
                    node.put("expression", v.expression());
                }
                case DataActionCommand.FieldValue.StepRef v -> {
                    node.put("kind", "step");
                    node.put("stepId", v.stepId());
                }
                case DataActionCommand.FieldValue.ItemRef v -> {
                    node.put("kind", "item");
                    node.put("fieldName", v.fieldName());
                }
            }
            out.put(entry.getKey(), node);
        }
        return out;
    }

    /** JSON chuẩn hoá: khoá map sắp xếp, số chuẩn hoá thập phân. */
    static String canonical(Object value) {
        try {
            return MAPPER.writeValueAsString(normalize(value));
        } catch (Exception e) {
            throw invalid("Payload không chuẩn hoá được: "
                    + e.getMessage());
        }
    }

    private static Object normalize(Object value) {
        switch (value) {
            case null -> {
                return null;
            }
            case Map<?, ?> map -> {
                Map<String, Object> out = new TreeMap<>();
                for (Map.Entry<?, ?> entry : map.entrySet()) {
                    out.put(String.valueOf(entry.getKey()),
                            normalize(entry.getValue()));
                }
                return out;
            }
            case List<?> list -> {
                List<Object> out = new ArrayList<>();
                for (Object item : list) {
                    out.add(normalize(item));
                }
                return out;
            }
            case Number number -> {
                // Bọc số để "1" (chuỗi) khác 1 (số) trong hash.
                Map<String, Object> out = new LinkedHashMap<>();
                out.put("$number", new BigDecimal(number.toString())
                        .stripTrailingZeros().toPlainString());
                return out;
            }
            case Boolean bool -> {
                return bool;
            }
            case UUID uuid -> {
                return uuid.toString();
            }
            default -> {
                return String.valueOf(value);
            }
        }
    }

    private static String uuid(UUID id) {
        return id == null ? null : id.toString();
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    private static RecordStoreException invalid(String message) {
        return new RecordStoreException(ErrorCodes.ACTION_INPUT_INVALID,
                message);
    }
}
