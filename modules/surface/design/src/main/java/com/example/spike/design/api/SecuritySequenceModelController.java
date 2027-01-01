package com.example.spike.design.api;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.design.application.SecurityPolicyService;
import com.example.spike.design.application.SequenceService;
import com.example.spike.engineshared.api.EngineAccess;
import com.example.spike.kernel.http.ApiHeaders;
import tools.jackson.databind.JsonNode;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * Security/sequence model authoring (Design permission,
 * document/template pattern), wrapping the existing registries —
 * the legacy {@code /api/design/security-policies} and
 * {@code /api/design/sequences} endpoints keep working unchanged.
 * Security views carry the observed model shape (name/type/
 * validate*PermissionInParent/permissionMappings) plus the legacy
 * groups/targets/rules; sequence views carry both the observed
 * (start/increment/max/cycle/format) and legacy field names.
 */
@RestController
public class SecuritySequenceModelController {

    public static final String SECURITY_MODELS =
            "/api/platform-api/security-models";
    public static final String SECURITY_MODEL =
            SECURITY_MODELS + "/{key}";
    public static final String SEQUENCE_MODELS =
            "/api/platform-api/sequence-models";
    public static final String SEQUENCE_MODEL =
            SEQUENCE_MODELS + "/{key}";
    public static final String SEQUENCE_MODEL_NEXT =
            SEQUENCE_MODEL + "/next";

    private final SecurityPolicyService securityPolicies;
    private final SequenceService sequences;
    private final EngineAccess accessControl;

    public SecuritySequenceModelController(
            SecurityPolicyService securityPolicies,
            SequenceService sequences,
            EngineAccess accessControl) {
        this.securityPolicies = securityPolicies;
        this.sequences = sequences;
        this.accessControl = accessControl;
    }

    // --- security models ---

    @GetMapping(SECURITY_MODELS)
    public Map<String, Object> listSecurityModels(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        String tenantId = read(user, tenant, groups).effectiveTenant();
        return Map.of("items", securityPolicies.list(tenantId).stream()
                .map(SecuritySequenceModelController::securityView)
                .toList());
    }

    @GetMapping(SECURITY_MODEL)
    public Map<String, Object> getSecurityModel(
            @PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return securityView(securityPolicies.getRequired(
                read(user, tenant, groups).effectiveTenant(), key));
    }

    @PutMapping(SECURITY_MODEL)
    public Map<String, Object> deploySecurityModel(
            @PathVariable String key,
            @RequestBody(required = false) JsonNode body,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = write(user, tenant, groups);
        return securityView(securityPolicies.deployModel(
                identity.effectiveTenant(), key, body,
                identity.effectiveUser()));
    }

    @DeleteMapping(SECURITY_MODEL)
    public ResponseEntity<Void> deleteSecurityModel(
            @PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        securityPolicies.deleteModel(
                write(user, tenant, groups).effectiveTenant(), key);
        return ResponseEntity.noContent().build();
    }

    // --- sequence models ---

    @GetMapping(SEQUENCE_MODELS)
    public Map<String, Object> listSequenceModels(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        String tenantId = read(user, tenant, groups).effectiveTenant();
        return Map.of("items", sequences.list(tenantId).stream()
                .map(SecuritySequenceModelController::sequenceView)
                .toList());
    }

    @GetMapping(SEQUENCE_MODEL)
    public Map<String, Object> getSequenceModel(
            @PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return sequenceView(sequences.getRequired(
                read(user, tenant, groups).effectiveTenant(), key));
    }

    @PutMapping(SEQUENCE_MODEL)
    public Map<String, Object> deploySequenceModel(
            @PathVariable String key,
            @RequestBody(required = false) JsonNode body,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return sequenceView(sequences.deployModel(
                write(user, tenant, groups).effectiveTenant(), key, body));
    }

    @DeleteMapping(SEQUENCE_MODEL)
    public ResponseEntity<Void> deleteSequenceModel(
            @PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        sequences.delete(write(user, tenant, groups).effectiveTenant(),
                key);
        return ResponseEntity.noContent().build();
    }

    /** Runtime allocation through the model API (read gate). */
    @PostMapping(SEQUENCE_MODEL_NEXT)
    public SequenceService.Allocation nextSequenceValue(
            @PathVariable String key,
            @RequestBody(required = false) JsonNode body,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        String tenantId = read(user, tenant, groups).effectiveTenant();
        int count = body != null && body.hasNonNull("count")
                ? body.get("count").asInt(1) : 1;
        String scope = body != null && body.hasNonNull("scope")
                ? body.get("scope").asText() : null;
        return count == 1 ? sequences.next(tenantId, key, scope)
                : sequences.nextBatch(tenantId, key, count, scope);
    }

    static Map<String, Object> securityView(
            SecurityPolicyService.Policy policy) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("key", policy.key());
        view.put("name", policy.name());
        view.put("type", "security");
        view.put("tenantId", policy.tenantId());
        view.put("version", policy.version());
        view.put("usageCount", policy.usageCount());
        view.put("updatedAt", policy.updatedAt());
        view.put("validateReadPermissionInParent",
                policy.validateReadPermissionInParent());
        view.put("validateWritePermissionInParent",
                policy.validateWritePermissionInParent());
        view.put("validateDeletePermissionInParent",
                policy.validateDeletePermissionInParent());
        view.put("permissionMappings", policy.permissionMappings());
        view.put("allowedGroups", policy.allowedGroups());
        view.put("assignmentTargets", policy.assignmentTargets());
        view.put("rules", policy.rules());
        Map<String, Object> content = new LinkedHashMap<>();
        content.put("key", policy.key());
        content.put("name", policy.name());
        content.put("type", "security");
        content.put("validateReadPermissionInParent",
                policy.validateReadPermissionInParent());
        content.put("validateWritePermissionInParent",
                policy.validateWritePermissionInParent());
        content.put("validateDeletePermissionInParent",
                policy.validateDeletePermissionInParent());
        content.put("permissionMappings", policy.permissionMappings());
        view.put("content", content);
        return view;
    }

    static Map<String, Object> sequenceView(
            SequenceService.Sequence sequence) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("key", sequence.key());
        view.put("name", sequence.name());
        view.put("tenantId", sequence.tenantId());
        view.put("version", sequence.version());
        view.put("usageCount", sequence.usageCount());
        view.put("updatedAt", sequence.updatedAt());
        view.put("start", sequence.start());
        view.put("increment", sequence.increment());
        view.put("max", sequence.max());
        view.put("cycle", sequence.cycle());
        view.put("format", sequence.format());
        view.put("startValue", sequence.startValue());
        view.put("incrementBy", sequence.incrementBy());
        view.put("maxValue", sequence.maxValue());
        view.put("formatPrefix", sequence.formatPrefix());
        view.put("formatDigits", sequence.formatDigits());
        view.put("currentValue", sequence.currentValue());
        view.put("min", sequence.minValue());
        view.put("resetPeriod", sequence.resetPeriod());
        view.put("resetTimezone", sequence.resetTimezone());
        view.put("scopeMode", sequence.scopeMode());
        Map<String, Object> content = new LinkedHashMap<>();
        content.put("key", sequence.key());
        content.put("name", sequence.name());
        content.put("start", sequence.start());
        content.put("increment", sequence.increment());
        content.put("max", sequence.max());
        content.put("cycle", sequence.cycle());
        content.put("format", sequence.format());
        if (sequence.minValue() != null) {
            content.put("min", sequence.minValue());
        }
        content.put("resetPeriod", sequence.resetPeriod());
        content.put("resetTimezone", sequence.resetTimezone());
        content.put("scopeMode", sequence.scopeMode());
        view.put("content", content);
        return view;
    }

    private EngineAccess.Identity read(String user, String tenant,
                                                String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireRead(identity);
        return identity;
    }

    private EngineAccess.Identity write(String user,
                                                 String tenant,
                                                 String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireWrite(identity);
        return identity;
    }

    // Referenced for the editor contract: model type keys.
    static final List<String> MODEL_TYPES = List.of("security",
            "sequence");
}
