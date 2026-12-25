package com.example.spike.design.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.spike.design.api.DesignException;
import com.example.spike.design.api.TypedContractModels;
import com.example.spike.design.api.TypedContractModels.ContractDefinition;
import com.example.spike.design.api.TypedContractModels.ContractField;
import com.example.spike.design.api.TypedContractModels.ContractImpact;
import com.example.spike.design.api.TypedContractModels.ContractPin;
import com.example.spike.design.api.TypedContractModels.ContractResolve;
import com.example.spike.design.api.TypedContractModels.ContractSaveResult;
import com.example.spike.design.api.TypedContractModels.ContractValidation;
import com.example.spike.design.api.TypedContractModels.ContractView;
import com.example.spike.design.api.TypedContractModels.ContractViolation;
import com.example.spike.design.api.TypedContractModels.PinRequest;
import com.example.spike.design.infrastructure.persistence.TypedContractEntity;
import com.example.spike.design.infrastructure.persistence.TypedContractPinEntity;
import com.example.spike.design.infrastructure.persistence.TypedContractPinRepository;
import com.example.spike.design.infrastructure.persistence.TypedContractRepository;
import com.example.spike.engineshared.api.EngineDefinition;
import com.example.spike.engineshared.api.EngineDefinitionReader;

import tools.jackson.databind.ObjectMapper;

/**
 * Typed contract BPMN/CMMN/DMN (P1): registry version hoá theo
 * (tenant, type, key), kiểm tra payload input/output, binding
 * latest/version/deployment cho consumer, phân tích breaking +
 * impact. Model phải tồn tại trong tenant (chéo tenant 404 như
 * không tồn tại). Breaking = xoá trường, đổi kiểu, thêm trường
 * bắt buộc mới, hoặc trường tuỳ chọn thành bắt buộc.
 */
@Service
public class TypedContractService {

    private static final Pattern FIELD_NAME =
            Pattern.compile("[A-Za-z_][A-Za-z0-9_]{0,63}");
    private static final int MAX_FIELDS = 128;

    private final TypedContractRepository contracts;
    private final TypedContractPinRepository pins;
    private final EngineDefinitionReader definitions;
    private final ObjectMapper mapper = new ObjectMapper();

    public TypedContractService(TypedContractRepository contracts,
                                TypedContractPinRepository pins,
                                EngineDefinitionReader definitions) {
        this.contracts = contracts;
        this.pins = pins;
        this.definitions = definitions;
    }

    @Transactional(readOnly = true)
    public ContractView get(String tenantId, String type, String key) {
        requireModel(tenantId, type, key);
        return contracts
                .findFirstByTenantIdAndModelTypeAndModelKeyOrderByContractVersionDesc(
                        tenantId, type, key)
                .map(this::view)
                .orElseThrow(() -> new DesignException(
                        "CONTRACT_NOT_FOUND", 404,
                        "Model chưa có hợp đồng"));
    }

    @Transactional(readOnly = true)
    public List<ContractView> versions(String tenantId, String type,
                                       String key) {
        requireModel(tenantId, type, key);
        return contracts
                .findByTenantIdAndModelTypeAndModelKeyOrderByContractVersionAsc(
                        tenantId, type, key)
                .stream().map(this::view).toList();
    }

    @Transactional
    public ContractSaveResult save(String tenantId, String actor,
                                   String type, String key,
                                   ContractDefinition definition) {
        EngineDefinition model = requireModel(tenantId, type, key);
        ContractDefinition normalized = normalize(definition);
        ContractView previous = contracts
                .findFirstByTenantIdAndModelTypeAndModelKeyOrderByContractVersionDesc(
                        tenantId, type, key)
                .map(this::view).orElse(null);
        int current = previous == null ? 0
                : previous.contractVersion();
        if (normalized.expectedVersion() != null
                && normalized.expectedVersion() != current) {
            throw new DesignException("CONTRACT_CONFLICT", 409,
                    "Hợp đồng đã đổi ở version " + current);
        }
        String json;
        try {
            json = mapper.writeValueAsString(new ContractDefinition(
                    normalized.inputs(), normalized.outputs(), null));
        } catch (Exception e) {
            throw new IllegalStateException(
                    "không ghi được hợp đồng", e);
        }
        TypedContractEntity entity = new TypedContractEntity(
                tenantId, type, key, current + 1, model.version(),
                hash(json), json, actor, Instant.now());
        contracts.save(entity);
        ContractView saved = view(entity);
        List<String> changes = previous == null
                ? List.of("created") : changes(previous, saved);
        return new ContractSaveResult(saved,
                previous != null && breaking(changes), changes);
    }

    /** Kiểm tra payload theo hướng input/output của bản mới nhất. */
    @Transactional(readOnly = true)
    public ContractValidation validate(String tenantId, String type,
                                       String key, String direction,
                                       Map<String, Object> values) {
        ContractView contract = get(tenantId, type, key);
        List<ContractField> fields;
        if ("input".equals(direction)) {
            fields = contract.inputs();
        } else if ("output".equals(direction)) {
            fields = contract.outputs();
        } else {
            throw invalid("direction phải là input hoặc output");
        }
        Map<String, Object> payload =
                values == null ? Map.of() : values;
        List<ContractViolation> violations = new ArrayList<>();
        for (ContractField field : fields) {
            Object value = payload.get(field.name());
            if (value == null) {
                if (field.required()) {
                    violations.add(new ContractViolation(
                            field.name(), "required",
                            "Thiếu trường bắt buộc " + field.name()));
                }
                continue;
            }
            if (!typeMatches(field.type(), value)) {
                violations.add(new ContractViolation(field.name(),
                        "type", "Trường " + field.name()
                                + " phải là " + field.type()));
            }
        }
        List<String> declared = fields.stream()
                .map(ContractField::name).toList();
        List<String> undeclared = payload.keySet().stream()
                .filter(name -> !declared.contains(name))
                .sorted().toList();
        return new ContractValidation(direction,
                violations.isEmpty(), List.copyOf(violations),
                undeclared);
    }

    /** Đăng ký/cập nhật pin của consumer vào provider này. */
    @Transactional
    public ContractPin pin(String tenantId, String actor, String type,
                           String key, PinRequest request) {
        ContractView provider = get(tenantId, type, key);
        if (request == null
                || !TypedContractModels.MODEL_TYPES.contains(
                        request.consumerType())
                || request.consumerKey() == null
                || request.consumerKey().isBlank()) {
            throw invalid("consumerType/consumerKey không hợp lệ");
        }
        requireModel(tenantId, request.consumerType(),
                request.consumerKey());
        String mode = request.bindingMode() == null
                ? TypedContractModels.BINDING_LATEST
                : request.bindingMode();
        if (!TypedContractModels.BINDING_MODES.contains(mode)) {
            throw invalid("bindingMode không hợp lệ");
        }
        Integer pinned = switch (mode) {
            case TypedContractModels.BINDING_VERSION -> {
                Integer version = request.pinnedContractVersion();
                if (version == null || version < 1
                        || version > provider.contractVersion()) {
                    throw invalid(
                            "pinnedContractVersion không hợp lệ");
                }
                yield version;
            }
            case TypedContractModels.BINDING_DEPLOYMENT ->
                    provider.contractVersion();
            default -> null;
        };
        TypedContractPinEntity entity = pins
                .findByTenantIdAndConsumerTypeAndConsumerKeyAndProviderTypeAndProviderKey(
                        tenantId, request.consumerType(),
                        request.consumerKey(), type, key)
                .orElse(null);
        if (entity == null) {
            entity = new TypedContractPinEntity(tenantId,
                    request.consumerType(), request.consumerKey(),
                    type, key, mode, pinned, actor, Instant.now());
        } else {
            entity.update(mode, pinned, actor, Instant.now());
        }
        return pinView(pins.save(entity));
    }

    @Transactional(readOnly = true)
    public List<ContractPin> pins(String tenantId, String type,
                                  String key) {
        requireModel(tenantId, type, key);
        return pins
                .findByTenantIdAndProviderTypeAndProviderKeyOrderByConsumerTypeAscConsumerKeyAsc(
                        tenantId, type, key)
                .stream().map(this::pinView).toList();
    }

    /** Phân giải một binding thành contract/model version hiệu lực. */
    @Transactional(readOnly = true)
    public ContractResolve resolve(String tenantId, String type,
                                   String key, String mode,
                                   Integer pinnedVersion) {
        ContractView latest = get(tenantId, type, key);
        String binding = mode == null
                ? TypedContractModels.BINDING_LATEST : mode;
        if (!TypedContractModels.BINDING_MODES.contains(binding)) {
            throw invalid("bindingMode không hợp lệ");
        }
        if (TypedContractModels.BINDING_LATEST.equals(binding)) {
            return new ContractResolve(type, key, binding,
                    latest.contractVersion(), latest.modelVersion(),
                    false);
        }
        if (pinnedVersion == null || pinnedVersion < 1) {
            throw invalid("pinnedContractVersion bắt buộc");
        }
        ContractView pinned = contracts
                .findByTenantIdAndModelTypeAndModelKeyAndContractVersion(
                        tenantId, type, key, pinnedVersion)
                .map(this::view)
                .orElseThrow(() -> new DesignException(
                        "CONTRACT_NOT_FOUND", 404,
                        "Không có contract version " + pinnedVersion));
        return new ContractResolve(type, key, binding,
                pinned.contractVersion(), pinned.modelVersion(),
                pinned.contractVersion() < latest.contractVersion());
    }

    @Transactional(readOnly = true)
    public ContractImpact impact(String tenantId, String type,
                                 String key) {
        List<ContractView> history = versions(tenantId, type, key);
        if (history.isEmpty()) {
            throw new DesignException("CONTRACT_NOT_FOUND", 404,
                    "Model chưa có hợp đồng");
        }
        ContractView latest = history.get(history.size() - 1);
        List<String> changes = history.size() < 2
                ? List.of("created")
                : changes(history.get(history.size() - 2), latest);
        boolean breaking = history.size() >= 2 && breaking(changes);
        List<ContractPin> consumers = pins(tenantId, type, key);
        List<String> affected = new ArrayList<>();
        for (ContractPin consumer : consumers) {
            boolean hit = switch (consumer.bindingMode()) {
                case TypedContractModels.BINDING_LATEST -> breaking;
                default -> consumer.pinnedContractVersion() != null
                        && consumer.pinnedContractVersion()
                                < latest.contractVersion();
            };
            if (hit) {
                affected.add(consumer.consumerType() + "/"
                        + consumer.consumerKey());
            }
        }
        return new ContractImpact(type, key,
                latest.contractVersion(), breaking, changes,
                consumers, List.copyOf(affected));
    }

    // ---- nội bộ -------------------------------------------------

    private EngineDefinition requireModel(String tenantId, String type,
                                          String key) {
        if (!TypedContractModels.MODEL_TYPES.contains(type)
                || key == null || key.isBlank()) {
            throw invalid("type phải là bpmn, cmmn hoặc dmn");
        }
        return definitions.findLatest(tenantId, type, key)
                .orElseThrow(() -> new DesignException(
                        "MODEL_NOT_FOUND", 404,
                        "Không tìm thấy model"));
    }

    private ContractDefinition normalize(
            ContractDefinition definition) {
        if (definition == null) {
            throw invalid("Hợp đồng bắt buộc");
        }
        return new ContractDefinition(
                normalizeFields(definition.inputs(), "inputs"),
                normalizeFields(definition.outputs(), "outputs"),
                definition.expectedVersion());
    }

    private List<ContractField> normalizeFields(
            List<ContractField> fields, String direction) {
        if (fields == null) {
            return List.of();
        }
        if (fields.size() > MAX_FIELDS) {
            throw invalid(direction + " tối đa " + MAX_FIELDS
                    + " trường");
        }
        Map<String, ContractField> byName = new LinkedHashMap<>();
        for (ContractField field : fields) {
            if (field == null || field.name() == null
                    || !FIELD_NAME.matcher(field.name().trim())
                            .matches()) {
                throw invalid("Tên trường " + direction
                        + " không hợp lệ");
            }
            String name = field.name().trim();
            String type = field.type() == null ? "any"
                    : field.type().trim().toLowerCase();
            if (!TypedContractModels.FIELD_TYPES.contains(type)) {
                throw invalid("Kiểu trường không hỗ trợ: " + type);
            }
            if (byName.put(name, new ContractField(name, type,
                    field.required(),
                    field.description() == null ? ""
                            : field.description().trim())) != null) {
                throw invalid("Trường trùng tên: " + name);
            }
        }
        return List.copyOf(byName.values());
    }

    /** Danh sách thay đổi; tiền tố breaking: là thay đổi phá vỡ. */
    static List<String> changes(ContractView before,
                                ContractView after) {
        List<String> changes = new ArrayList<>();
        diffFields("input", before.inputs(), after.inputs(), changes);
        diffFields("output", before.outputs(), after.outputs(),
                changes);
        return List.copyOf(changes);
    }

    private static void diffFields(String direction,
                                   List<ContractField> before,
                                   List<ContractField> after,
                                   List<String> changes) {
        Map<String, ContractField> oldByName = new LinkedHashMap<>();
        before.forEach(field -> oldByName.put(field.name(), field));
        Map<String, ContractField> newByName = new LinkedHashMap<>();
        after.forEach(field -> newByName.put(field.name(), field));
        for (ContractField field : before) {
            ContractField next = newByName.get(field.name());
            if (next == null) {
                changes.add("breaking:removed-" + direction + ":"
                        + field.name());
            } else if (!field.type().equals(next.type())) {
                changes.add("breaking:type-" + direction + ":"
                        + field.name() + ":" + field.type() + "->"
                        + next.type());
            } else if (!field.required() && next.required()) {
                changes.add("breaking:required-" + direction + ":"
                        + field.name());
            }
        }
        for (ContractField field : after) {
            if (!oldByName.containsKey(field.name())) {
                changes.add((field.required()
                        ? "breaking:added-required-" : "added-")
                        + direction + ":" + field.name());
            }
        }
    }

    static boolean breaking(List<String> changes) {
        return changes.stream()
                .anyMatch(change -> change.startsWith("breaking:"));
    }

    static boolean typeMatches(String type, Object value) {
        return switch (type) {
            case "string" -> value instanceof String;
            case "long" -> value instanceof Number number
                    && number.doubleValue()
                            == Math.rint(number.doubleValue());
            case "double" -> value instanceof Number;
            case "boolean" -> value instanceof Boolean;
            case "date", "datetime" -> value instanceof String;
            case "object" -> value instanceof Map;
            case "array" -> value instanceof Iterable
                    || value.getClass().isArray();
            default -> true;
        };
    }

    private ContractView view(TypedContractEntity entity) {
        ContractDefinition definition;
        try {
            definition = mapper.readValue(entity.getDefinitionJson(),
                    ContractDefinition.class);
        } catch (Exception e) {
            throw new IllegalStateException("hợp đồng hỏng", e);
        }
        return new ContractView(entity.getTenantId(),
                entity.getModelType(), entity.getModelKey(),
                entity.getContractVersion(), entity.getModelVersion(),
                entity.getContentHash(),
                definition.inputs() == null ? List.of()
                        : definition.inputs(),
                definition.outputs() == null ? List.of()
                        : definition.outputs(),
                entity.getUpdatedBy(), entity.getUpdatedAt());
    }

    private ContractPin pinView(TypedContractPinEntity entity) {
        return new ContractPin(entity.getTenantId(),
                entity.getConsumerType(), entity.getConsumerKey(),
                entity.getProviderType(), entity.getProviderKey(),
                entity.getBindingMode(),
                entity.getPinnedContractVersion(),
                entity.getCreatedBy(), entity.getUpdatedAt());
    }

    private static DesignException invalid(String message) {
        return new DesignException("CONTRACT_INVALID", 400, message);
    }

    private static String hash(String json) {
        try {
            return HexFormat.of().formatHex(MessageDigest
                    .getInstance("SHA-256").digest(
                            json.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
