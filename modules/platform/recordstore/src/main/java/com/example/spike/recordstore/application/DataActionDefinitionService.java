package com.example.spike.recordstore.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.regex.Pattern;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import com.example.spike.expression.api.CostLimits;
import com.example.spike.expression.api.ExpressionParser;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.DataActionCommand;
import com.example.spike.recordstore.api.DataActionDefinition;
import com.example.spike.recordstore.api.DataActionExecutor;
import com.example.spike.recordstore.api.DataActionResult;
import com.example.spike.recordstore.api.ErrorCodes;
import com.example.spike.recordstore.api.RecordStore;
import com.example.spike.recordstore.api.RecordStoreException;
import com.example.spike.recordstore.domain.DefinitionSnapshot;

/**
 * Vòng đời định nghĩa hành động (GĐ2-A): draft → validate →
 * publish đóng băng → execute/dry-run từ bản published trong DB.
 * Soạn qua API JSON ở lát này; builder/đăng ký model type là GĐ6.
 *
 * <p>Quyền: sửa draft/validate/publish/retire chỉ admin tenant
 * (định nghĩa là capability, gd2-design §6); đọc bản published
 * theo quyền gọi; ngoài quyền = {@code ACTION_NOT_FOUND} thống
 * nhất. Thi hành vẫn qua executor lát B: quyền gọi giao sàn loại
 * GĐ1 fail-closed (ADR-0003), service này không cấp quyền dữ liệu
 * nào ngoài định nghĩa đã publish.
 */
@Service
public class DataActionDefinitionService {

    private static final Pattern INPUT_NAME =
            Pattern.compile("^[a-zA-Z][a-zA-Z0-9_]{0,63}$");
    private static final String VALIDATE_KEY = "validate-0000";

    private final DataActionDefinitionRepository repository;
    private final DataActionExecutor executor;
    private final RecordStore store;
    private final ObjectProvider<ExpressionParser> parser;

    public DataActionDefinitionService(
            DataActionDefinitionRepository repository,
            DataActionExecutor executor, RecordStore store,
            ObjectProvider<ExpressionParser> parser) {
        this.repository = repository;
        this.executor = executor;
        this.store = store;
        this.parser = parser;
    }

    /** Kết quả kiểm tĩnh: publishable khi không còn issue nào. */
    public record ValidationReport(boolean publishable,
                                   List<String> issues) {
    }

    /** Yêu cầu thi hành từ bề mặt: đích + đầu vào, không mang bước. */
    public record ExecuteRequest(UUID targetId, Long expectedRowVersion,
                                 Map<String, Object> input,
                                 Integer version) {
        public Map<String, Object> safeInput() {
            return input == null ? Map.of() : input;
        }
    }

    // ---- Draft / publish ----

    public DataActionDefinition saveDraft(ActorContext actor,
                                          DataActionDefinition draft) {
        requireAdmin(actor);
        if (draft == null || draft.actionKey() == null
                || draft.actionKey().isBlank()) {
            throw invalid("Định nghĩa draft phải có actionKey");
        }
        int version = repository.findDraft(actor.tenantId(),
                        draft.actionKey())
                .map(DataActionDefinition::version)
                .orElseGet(() -> repository.maxVersion(actor.tenantId(),
                        draft.actionKey()) + 1);
        DataActionDefinition normalized = new DataActionDefinition(
                actor.tenantId(), draft.actionKey(), version,
                DataActionDefinition.Status.DRAFT, draft.safeLabels(),
                draft.safeCallerGroups(), draft.targetTypeKey(),
                draft.safeInputs(), draft.safeSteps(), null,
                draft.sod());
        return repository.upsertDraft(normalized, actor.userId(),
                Instant.now());
    }

    public Optional<DataActionDefinition> draft(ActorContext actor,
                                                String actionKey) {
        requireAdmin(actor);
        return repository.findDraft(actor.tenantId(), actionKey);
    }

    /** Draft nếu có (admin), không thì bản published đọc theo quyền gọi. */
    public DataActionDefinition current(ActorContext actor,
                                        String actionKey) {
        if (isAdmin(actor)) {
            return repository.findDraft(actor.tenantId(), actionKey)
                    .or(() -> repository.findPublished(actor.tenantId(),
                            actionKey))
                    .orElseThrow(() -> notFound());
        }
        DataActionDefinition published = repository
                .findPublished(actor.tenantId(), actionKey)
                .orElseThrow(() -> notFound());
        requireCaller(actor, published);
        return published;
    }

    /** Mọi hành động actor thấy: admin thấy draft/published, còn lại published gọi được. */
    public List<DataActionDefinition> listCurrent(ActorContext actor) {
        List<DataActionDefinition> out = new ArrayList<>();
        for (String key : repository.findActionKeys(actor.tenantId())) {
            if (isAdmin(actor)) {
                repository.findDraft(actor.tenantId(), key)
                        .or(() -> repository.findPublished(
                                actor.tenantId(), key))
                        .ifPresent(out::add);
            } else {
                repository.findPublished(actor.tenantId(), key)
                        .filter(definition -> canCall(actor, definition))
                        .ifPresent(out::add);
            }
        }
        return out;
    }

    public List<DataActionDefinition> versions(ActorContext actor,
                                               String actionKey) {
        current(actor, actionKey);
        return repository.findVersions(actor.tenantId(), actionKey);
    }

    public ValidationReport validate(ActorContext actor, String actionKey) {
        requireAdmin(actor);
        DataActionDefinition draft = repository
                .findDraft(actor.tenantId(), actionKey)
                .orElseThrow(() -> notFound());
        List<String> issues = issues(actor, draft);
        return new ValidationReport(issues.isEmpty(), issues);
    }

    public DataActionDefinition publish(ActorContext actor,
                                        String actionKey) {
        requireAdmin(actor);
        DataActionDefinition draft = repository
                .findDraft(actor.tenantId(), actionKey)
                .orElseThrow(() -> notFound());
        List<String> issues = issues(actor, draft);
        if (!issues.isEmpty()) {
            throw new RecordStoreException(
                    ErrorCodes.ACTION_DEFINITION_INVALID,
                    "Định nghĩa hành động chưa publish được: "
                            + String.join("; ", issues));
        }
        DataActionDefinition published = new DataActionDefinition(
                draft.tenantId(), draft.actionKey(), draft.version(),
                DataActionDefinition.Status.PUBLISHED, draft.safeLabels(),
                draft.safeCallerGroups(), draft.targetTypeKey(),
                draft.safeInputs(), draft.safeSteps(),
                contentHash(draft), draft.sod());
        if (!repository.markPublished(published, actor.userId(),
                Instant.now())) {
            throw new RecordStoreException(
                    ErrorCodes.ACTION_DEFINITION_INVALID,
                    "Draft vừa bị publish bởi thao tác khác, nạp lại");
        }
        return published;
    }

    /** Công tắc tắt: gỡ bản published hiện hành, thi hành mới bị 404. */
    public void retire(ActorContext actor, String actionKey) {
        requireAdmin(actor);
        if (!repository.markRetired(actor.tenantId(), actionKey,
                actor.userId(), Instant.now())) {
            throw notFound();
        }
    }

    // ---- Thi hành từ định nghĩa đã publish ----

    public DataActionResult execute(ActorContext actor, String actionKey,
                                    ExecuteRequest request,
                                    String idempotencyKey) {
        DataActionDefinition definition = executable(actor, actionKey,
                request);
        return executor.execute(actor, command(actor, definition,
                request, idempotencyKey));
    }

    /** Chạy thử không ghi, không cần khoá idempotency. */
    public DataActionResult dryRun(ActorContext actor, String actionKey,
                                   ExecuteRequest request) {
        DataActionDefinition definition = executable(actor, actionKey,
                request);
        return executor.dryRun(actor, command(actor, definition,
                request, null));
    }

    /**
     * Hành động published actor gọi được cho loại đích này (nút hành
     * động frontend): đúng targetTypeKey khai báo; hành động không
     * đích không hiện trên bản ghi.
     */
    public List<DataActionDefinition> available(ActorContext actor,
                                                String targetTypeKey) {
        List<DataActionDefinition> out = new ArrayList<>();
        for (String key : repository.findActionKeys(actor.tenantId())) {
            repository.findPublished(actor.tenantId(), key)
                    .filter(definition -> targetTypeKey != null
                            && targetTypeKey.equals(
                                    definition.targetTypeKey()))
                    .filter(definition -> canCall(actor, definition))
                    .ifPresent(out::add);
        }
        return out;
    }

    private DataActionDefinition executable(ActorContext actor,
                                            String actionKey,
                                            ExecuteRequest request) {
        // Còn bản hiện hành mới thi hành được, kể cả ghim version cũ:
        // retire là công tắc tắt toàn bộ thi hành mới.
        repository.findPublished(actor.tenantId(), actionKey)
                .orElseThrow(() -> notFound());
        DataActionDefinition definition = request != null
                && request.version() != null
                ? repository.findVersion(actor.tenantId(), actionKey,
                        request.version()).orElseThrow(() -> notFound())
                : repository.findPublished(actor.tenantId(), actionKey)
                        .orElseThrow(() -> notFound());
        requireCaller(actor, definition);
        return definition;
    }

    private DataActionCommand command(ActorContext actor,
                                      DataActionDefinition definition,
                                      ExecuteRequest request,
                                      String idempotencyKey) {
        ExecuteRequest safe = request == null
                ? new ExecuteRequest(null, null, Map.of(), null)
                : request;
        checkInput(definition, safe.safeInput());
        return new DataActionCommand(definition.actionKey(),
                definition.version(), definition.safeCallerGroups(),
                definition.targetTypeKey(), safe.targetId(),
                safe.expectedRowVersion(), safe.safeInput(),
                definition.safeSteps(), idempotencyKey, null);
    }

    private void checkInput(DataActionDefinition definition,
                            Map<String, Object> input) {
        Set<String> declared = new LinkedHashSet<>();
        for (DataActionDefinition.InputDef inputDef
                : definition.safeInputs()) {
            declared.add(inputDef.name());
            if (inputDef.required() && !input.containsKey(inputDef.name())) {
                throw new RecordStoreException(
                        ErrorCodes.ACTION_INPUT_INVALID,
                        "Thiếu đầu vào bắt buộc " + inputDef.name());
            }
        }
        for (String name : input.keySet()) {
            if (!declared.contains(name)) {
                throw new RecordStoreException(
                        ErrorCodes.ACTION_INPUT_INVALID,
                        "Đầu vào không khai trong định nghĩa: " + name);
            }
        }
    }

    // ---- Kiểm tĩnh publish ----

    private List<String> issues(ActorContext actor,
                                DataActionDefinition draft) {
        List<String> issues = new ArrayList<>();
        Set<String> inputNames = new LinkedHashSet<>();
        for (DataActionDefinition.InputDef input : draft.safeInputs()) {
            if (input == null || input.name() == null
                    || !INPUT_NAME.matcher(input.name()).matches()) {
                issues.add("Tên đầu vào không hợp lệ: "
                        + (input == null ? null : input.name()));
            } else if (!inputNames.add(input.name())) {
                issues.add("Trùng đầu vào " + input.name());
            }
        }
        try {
            DataActionPayloads.validate(new DataActionCommand(
                    draft.actionKey(), Math.max(1, draft.version()),
                    draft.safeCallerGroups(), draft.targetTypeKey(),
                    draft.targetTypeKey() == null ? null
                            : new UUID(0L, 0L),
                    null, Map.of(), draft.safeSteps(), VALIDATE_KEY, null));
        } catch (RecordStoreException e) {
            issues.add(e.getMessage());
        }
        for (DataActionCommand.Step step : draft.safeSteps()) {
            checkStep(actor, step, inputNames, issues);
        }
        if (draft.targetTypeKey() != null
                && store.definition(actor, draft.targetTypeKey()).isEmpty()) {
            issues.add("Loại đích chưa publish: " + draft.targetTypeKey());
        }
        return issues;
    }

    private void checkStep(ActorContext actor,
                           DataActionCommand.Step step,
                           Set<String> inputNames, List<String> issues) {
        checkExpression(step.when(), step.stepId(), issues);
        switch (step) {
            case DataActionCommand.Step.AssertStep s ->
                    checkExpression(s.expression(), s.stepId(), issues);
            case DataActionCommand.Step.CreateStep s -> {
                checkType(actor, s.typeKey(), s.stepId(), issues);
                checkFieldValues(s.stepId(), s.fieldValues(), inputNames,
                        issues);
            }
            case DataActionCommand.Step.UpdateStep s -> {
                if (s.typeKey() != null) {
                    checkType(actor, s.typeKey(), s.stepId(), issues);
                }
                checkFieldValues(s.stepId(), s.fieldValues(), inputNames,
                        issues);
            }
            case DataActionCommand.Step.DeleteStep s -> {
                if (s.typeKey() != null) {
                    checkType(actor, s.typeKey(), s.stepId(), issues);
                }
            }
            case DataActionCommand.Step.TransitionStep s -> {
                if (s.typeKey() != null) {
                    checkType(actor, s.typeKey(), s.stepId(), issues);
                }
            }
            case DataActionCommand.Step.AppendMovementStep s -> {
                if (s.typeKey() != null) {
                    checkType(actor, s.typeKey(), s.stepId(), issues);
                }
                checkFieldValues(s.stepId(), s.deltas(), inputNames,
                        issues);
                checkFieldValues(s.stepId(), s.createFields(), inputNames,
                        issues);
                if (s.businessKey() != null) {
                    checkFieldValues(s.stepId(),
                            Map.of("businessKey", s.businessKey()),
                            inputNames, issues);
                }
                if (s.reason() != null) {
                    checkFieldValues(s.stepId(),
                            Map.of("reason", s.reason()), inputNames,
                            issues);
                }
            }
            case DataActionCommand.Step.ReverseMovementsStep s -> {
                if (s.reason() != null) {
                    checkFieldValues(s.stepId(),
                            Map.of("reason", s.reason()), inputNames,
                            issues);
                }
            }
            case DataActionCommand.Step.ForEachStep s -> {
                // Nối cụm A/B: nguồn mảng phải là đầu vào đã khai,
                // bước trong kiểm như bước thường (loại đã publish,
                // đầu vào/biểu thức) — cấu trúc forEach (không lồng,
                // không assert, đích theo phần tử) do
                // DataActionPayloads.validate ở trên chặn.
                if (s.source() instanceof DataActionCommand
                        .ForEachSource.InputArray array
                        && !inputNames.contains(array.inputName())) {
                    issues.add("Bước " + s.stepId()
                            + " dùng đầu vào chưa khai: "
                            + array.inputName());
                }
                if (s.inner() != null) {
                    checkStep(actor, s.inner(), inputNames, issues);
                }
            }
        }
    }

    private void checkType(ActorContext actor, String typeKey,
                           String stepId, List<String> issues) {
        if (typeKey != null
                && store.definition(actor, typeKey).isEmpty()) {
            issues.add("Bước " + stepId + " chạm loại chưa publish: "
                    + typeKey);
        }
    }

    private void checkFieldValues(
            String stepId,
            Map<String, DataActionCommand.FieldValue> fieldValues,
            Set<String> inputNames, List<String> issues) {
        if (fieldValues == null) {
            return;
        }
        for (Map.Entry<String, DataActionCommand.FieldValue> entry
                : fieldValues.entrySet()) {
            switch (entry.getValue()) {
                case DataActionCommand.FieldValue.InputRef ref -> {
                    if (!inputNames.contains(ref.inputName())) {
                        issues.add("Bước " + stepId + " dùng đầu vào chưa"
                                + " khai: " + ref.inputName());
                    }
                }
                case DataActionCommand.FieldValue.Expression ref ->
                        checkExpression(ref.expression(), stepId, issues);
                default -> {
                }
            }
        }
    }

    /** Biểu thức phải parse sạch mới publish; engine vắng = chặn. */
    private void checkExpression(String expression, String stepId,
                                 List<String> issues) {
        if (expression == null || expression.isBlank()) {
            return;
        }
        ExpressionParser engine = parser.getIfAvailable();
        if (engine == null) {
            issues.add("Bước " + stepId + " có biểu thức nhưng bộ máy"
                    + " biểu thức chưa sẵn sàng");
            return;
        }
        try {
            engine.parse(expression, CostLimits.DEFAULT);
        } catch (RuntimeException e) {
            issues.add("Bước " + stepId + " biểu thức không parse được: "
                    + e.getMessage());
        }
    }

    /** SHA-256 JSON chuẩn hoá nội dung thi hành (không gồm hash/status). */
    static String contentHash(DataActionDefinition definition) {
        Map<String, Object> root = new TreeMap<>();
        root.put("actionKey", definition.actionKey());
        root.put("labels", new LinkedHashMap<>(definition.safeLabels()));
        root.put("callerGroups", definition.safeCallerGroups());
        root.put("targetTypeKey", definition.targetTypeKey());
        // SoD là nội dung thi hành: đổi khai báo phải đổi hash.
        root.put("sod", definition.sod() == null ? null
                : Map.of("notCreator", definition.sod().notCreator(),
                        "notLastModifier",
                        definition.sod().notLastModifier()));
        root.put("inputs", definition.safeInputs().stream()
                .map(input -> Map.of("name", input.name(),
                        "required", input.required()))
                .toList());
        // Bước chuẩn hoá qua payload hash của executor: cùng hình
        // dạng canonical, sửa bước là đổi hash.
        root.put("stepsHash", DataActionPayloads.payloadHash(
                new ActorContext(definition.tenantId(), "publish",
                        Set.of(), ActorContext.Source.API),
                new DataActionCommand(definition.actionKey(), 1,
                        definition.safeCallerGroups(),
                        definition.targetTypeKey(), null, null, Map.of(),
                        definition.safeSteps(), VALIDATE_KEY, null)));
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(
                    DataActionPayloads.canonical(root)
                            .getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 không khả dụng", e);
        }
    }

    // ---- Quyền ----

    private boolean isAdmin(ActorContext actor) {
        return actor.groups().contains(DefinitionSnapshot.ADMIN_GROUP);
    }

    private boolean canCall(ActorContext actor,
                            DataActionDefinition definition) {
        return isAdmin(actor) || definition.safeCallerGroups().stream()
                .anyMatch(actor.groups()::contains);
    }

    private void requireCaller(ActorContext actor,
                               DataActionDefinition definition) {
        if (!canCall(actor, definition)) {
            throw notFound();
        }
    }

    private void requireAdmin(ActorContext actor) {
        if (!isAdmin(actor)) {
            throw new RecordStoreException("RECORD_FORBIDDEN",
                    "Chỉ admin tenant soạn/publish định nghĩa hành động");
        }
    }

    private RecordStoreException notFound() {
        return new RecordStoreException(ErrorCodes.ACTION_NOT_FOUND,
                "Không tìm thấy hành động");
    }

    private RecordStoreException invalid(String message) {
        return new RecordStoreException(
                ErrorCodes.ACTION_DEFINITION_INVALID, message);
    }
}
