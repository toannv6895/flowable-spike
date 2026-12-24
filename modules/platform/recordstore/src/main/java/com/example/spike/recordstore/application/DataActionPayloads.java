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
            validateStep(command, step, createdSteps);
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
                                     Set<String> createdSteps) {
        switch (step) {
            case DataActionCommand.Step.AssertStep assertStep -> {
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
                validateFieldValues(step, create.fieldValues(),
                        createdSteps);
            }
            case DataActionCommand.Step.UpdateStep update -> {
                requireTarget(command, step, update.typeKey(),
                        update.targetId());
                validateFieldValues(step, update.fieldValues(),
                        createdSteps);
            }
            case DataActionCommand.Step.DeleteStep delete ->
                    requireTarget(command, step, delete.typeKey(),
                            delete.targetId());
            case DataActionCommand.Step.TransitionStep transition -> {
                requireTarget(command, step, transition.typeKey(),
                        transition.targetId());
                if (blank(transition.transitionName())) {
                    throw invalid("Bước transition " + step.stepId()
                            + " thiếu transitionName");
                }
            }
        }
    }

    private static void requireTarget(DataActionCommand command,
                                      DataActionCommand.Step step,
                                      String typeKey, UUID targetId) {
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
            Set<String> createdSteps) {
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
