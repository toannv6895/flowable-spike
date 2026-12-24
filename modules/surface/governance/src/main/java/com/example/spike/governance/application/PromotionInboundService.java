package com.example.spike.governance.application;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.audit.api.AuditDefaults;
import com.example.spike.audit.api.AuditTrail;
import com.example.spike.design.api.AppPackages;
import com.example.spike.design.api.DesignException;
import com.example.spike.engineshared.api.EngineAccess;
import com.example.spike.governance.api.GovernanceConstants;
import com.example.spike.governance.infrastructure.persistence.GovAppEnvironmentEntity;
import com.example.spike.governance.infrastructure.persistence.GovAppEnvironmentRepository;
import com.example.spike.governance.infrastructure.persistence.GovPromotionInboundEntity;
import com.example.spike.governance.infrastructure.persistence.GovPromotionInboundRepository;
import com.example.spike.secrets.api.BoundSecretPort;
import com.example.spike.secrets.api.SecretContext;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Direct cross-instance promotion, target side (lát D,
 * own-decision). The machine endpoint trusts nothing in the
 * package: the claimed tenant/workspace/app/environment must
 * match an environment row here with inbound enabled, the
 * Bearer token and the HMAC signature (timestamp window five
 * minutes) must verify against that environment's inbound
 * secret (purpose GOVERNANCE_PROMOTION_INBOUND, constant-time
 * compare), and every hash must recompute — any failure is
 * one generic 401 with a DENY audit, revealing neither which
 * check failed nor whether the environment exists.
 * Idempotency is by (tenant, idempotency key): same key and
 * same package hash returns the stored outcome without
 * re-applying; same key with a different hash is a 409.
 * Approval-required/production environments never auto-apply:
 * the package waits PENDING_APPROVAL for a local operator.
 * Apply captures the pre-state of every affected model first
 * and deploys through the owning modules exactly like git
 * restore, reporting APPLIED/PARTIAL/FAILED honestly (no
 * cross-engine transaction is faked). Rollback redeploys the
 * pre-state; a model the package created where none existed
 * has no safe delete in the owning modules, so rollback then
 * reports ROLLBACK_PARTIAL naming those models instead of
 * claiming a clean rollback.
 */
@Service
public class PromotionInboundService {

    static final String RECEIVED = "RECEIVED";
    static final String PENDING_APPROVAL = "PENDING_APPROVAL";
    static final String APPLYING = "APPLYING";
    static final String APPLIED = "APPLIED";
    static final String PARTIAL = "PARTIAL";
    static final String FAILED = "FAILED";
    static final String REJECTED = "REJECTED";
    static final String ROLLED_BACK = "ROLLED_BACK";
    static final String ROLLBACK_PARTIAL = "ROLLBACK_PARTIAL";

    private static final Set<String> ROLLBACKABLE = Set.of(
            APPLIED, PARTIAL, FAILED, APPLYING);

    private final GovernanceService governance;
    private final GitTargetResolver targets;
    private final AppPackages packages;
    private final GovAppEnvironmentRepository environments;
    private final GovPromotionInboundRepository inbound;
    private final BoundSecretPort secrets;
    private final GitOperationClaim claim;
    private final AuditTrail audit;
    private final ObjectMapper mapper = new ObjectMapper();

    @Autowired
    public PromotionInboundService(
            GovernanceService governance,
            GitTargetResolver targets, AppPackages packages,
            GovAppEnvironmentRepository environments,
            GovPromotionInboundRepository inbound,
            BoundSecretPort secrets, GitOperationClaim claim,
            AuditTrail audit) {
        this.governance = governance;
        this.targets = targets;
        this.packages = packages;
        this.environments = environments;
        this.inbound = inbound;
        this.secrets = secrets;
        this.claim = claim;
        this.audit = audit;
    }

    /** Outcome of a machine receive: HTTP status + view. */
    public record ReceiveResult(int httpStatus,
                         Map<String, Object> view) {
    }

    /**
     * Receive one package. Headers are passed raw; every
     * authentication failure is the same generic 401.
     */
    public ReceiveResult receive(String authorization,
                                 String timestamp,
                                 String signature,
                                 String idempotencyKey,
                                 String rawBody) {
        if (rawBody == null || rawBody.getBytes(
                StandardCharsets.UTF_8).length
                > PromotionPackageCodec.MAX_PACKAGE_BYTES) {
            throw PromotionPackageCodec.tooLarge();
        }
        PromotionPackageCodec.Parsed parsed;
        try {
            parsed = PromotionPackageCodec.validate(
                    PromotionPackageCodec.readJson(rawBody),
                    governance);
        } catch (DesignException e) {
            auditDenied(null, null, idempotencyKey);
            throw e;
        }
        GovAppEnvironmentEntity env = environments
                .findFirstByTenantIdAndWorkspaceKeyAndAppKeyAndEnvKey(
                        parsed.tenantId(), parsed.workspaceKey(),
                        parsed.appKey(), parsed.envKey())
                .orElse(null);
        boolean envOk = env != null && env.isInboundEnabled()
                && env.getInboundSecretRef() != null;
        String secret = null;
        if (envOk) {
            try {
                secret = secrets.resolveBound(
                        SecretContext.tenant(parsed.tenantId(),
                                SecretContext.Purpose
                                        .GOVERNANCE_PROMOTION_INBOUND,
                                null),
                        env.getInboundSecretRef()).value();
            } catch (RuntimeException e) {
                secret = null;
            }
        }
        boolean timestampOk = timestampWithinWindow(timestamp);
        String bearer = authorization != null
                && authorization.startsWith("Bearer ")
                        ? authorization.substring(7) : null;
        // Compare against a dummy when no secret resolved, so
        // the failure shape does not reveal env existence.
        String expected = secret == null
                ? "00000000000000000000000000000000" : secret;
        boolean bearerOk = secret != null
                && PromotionPackageCodec.constantTimeEquals(
                        expected, bearer);
        String expectedSignature = PromotionPackageCodec
                .signature(expected,
                        timestamp == null ? "" : timestamp,
                        idempotencyKey == null ? ""
                                : idempotencyKey,
                        parsed.packageHash());
        boolean signatureOk = secret != null
                && PromotionPackageCodec.constantTimeEquals(
                        expectedSignature,
                        signature == null ? null
                                : signature.trim().toLowerCase());
        boolean idempotencyOk = idempotencyKey != null
                && idempotencyKey.length() <= 128
                && !idempotencyKey.isBlank();
        if (!envOk || !timestampOk || !bearerOk || !signatureOk
                || !idempotencyOk) {
            auditDenied(parsed.tenantId(), parsed.envKey(),
                    idempotencyKey);
            throw PromotionPackageCodec.rejected();
        }

        GovPromotionInboundEntity existing = inbound
                .findFirstByTenantIdAndIdempotencyKey(
                        parsed.tenantId(), idempotencyKey)
                .orElse(null);
        if (existing != null) {
            return replay(existing, parsed);
        }
        GovPromotionInboundEntity row =
                new GovPromotionInboundEntity();
        row.setTenantId(parsed.tenantId());
        row.setWorkspaceKey(parsed.workspaceKey());
        row.setAppKey(parsed.appKey());
        row.setEnvKey(parsed.envKey());
        row.setIdempotencyKey(idempotencyKey);
        row.setPackageId(parsed.packageId());
        row.setPackageHash(parsed.packageHash());
        row.setSnapshotHash(parsed.snapshotHash());
        row.setSourceInstanceId(parsed.sourceInstanceId());
        row.setSourceActor(parsed.actor());
        row.setReason(parsed.reason());
        row.setPackageJson(rawBody);
        row.setStatus(RECEIVED);
        row.setCreatedAt(Instant.now());
        row.setUpdatedAt(Instant.now());
        try {
            inbound.save(row);
        } catch (DataIntegrityViolationException race) {
            GovPromotionInboundEntity winner = inbound
                    .findFirstByTenantIdAndIdempotencyKey(
                            parsed.tenantId(), idempotencyKey)
                    .orElseThrow(() -> race);
            return replay(winner, parsed);
        }
        audit.record(parsed.tenantId(), AuditDefaults.GOVERNANCE,
                "environment.promote.inbound.received",
                parsed.actor(), "app", parsed.appKey(),
                AuditDefaults.SUCCESS,
                detail(row) + " models=" + parsed.models().size()
                        + " sourceInstance="
                        + parsed.sourceInstanceId());
        if (env.isApprovalRequired() || env.isProduction()) {
            row.setStatus(PENDING_APPROVAL);
            touch(row);
            inbound.save(row);
            return new ReceiveResult(202, view(row));
        }
        apply(row, parsed, parsed.actor());
        return new ReceiveResult(200, view(row));
    }

    private ReceiveResult replay(GovPromotionInboundEntity row,
                                 PromotionPackageCodec.Parsed parsed) {
        if (!row.getPackageHash().equals(parsed.packageHash())) {
            auditDenied(parsed.tenantId(), parsed.envKey(),
                    row.getIdempotencyKey());
            throw new DesignException(
                    GovernanceConstants.ERR_CONFLICT, 409,
                    "Idempotency-Key was already used for a"
                            + " different package");
        }
        return new ReceiveResult(
                PENDING_APPROVAL.equals(row.getStatus()) ? 202
                        : 200,
                view(row));
    }

    /** Inbound packages for one environment, newest first. */
    public List<Map<String, Object>> list(
            EngineAccess.Identity identity, String workspaceKey,
            String appKey, String envKey) {
        governance.requireAppPermission(identity, workspaceKey,
                appKey, GovernanceConstants.VIEW);
        String tenant = identity.effectiveTenant();
        String workspace = governance.workspaceOf(tenant,
                workspaceKey, appKey);
        targets.environment(tenant, workspace, appKey, envKey);
        return inbound
                .findByTenantIdAndWorkspaceKeyAndAppKeyAndEnvKeyOrderByIdDesc(
                        tenant, workspace, appKey, envKey)
                .stream().limit(100)
                .map(PromotionInboundService::view).toList();
    }

    /** Approve a pending package and apply it. */
    public Map<String, Object> approve(
            EngineAccess.Identity identity, String workspaceKey,
            String appKey, String envKey, Long id, JsonNode body) {
        GovPromotionInboundEntity row = requireRow(identity,
                workspaceKey, appKey, envKey, id,
                GovernanceConstants.APPROVE);
        if (!PENDING_APPROVAL.equals(row.getStatus())) {
            throw conflict("Package is not pending approval");
        }
        if (identity.effectiveUser().equals(row.getSourceActor())) {
            audit.record(row.getTenantId(),
                    AuditDefaults.GOVERNANCE,
                    "environment.promote.inbound.denied",
                    identity.effectiveUser(), "app", appKey,
                    AuditDefaults.DENY,
                    detail(row) + " reason=self-approval");
            throw new DesignException(
                    GovernanceConstants.ERR_SELF_APPROVAL, 403,
                    "The source actor cannot approve their own"
                            + " promotion package");
        }
        row.setDecidedBy(identity.effectiveUser());
        row.setDecisionReason(GovernanceService.textOrNull(body,
                "reason"));
        touch(row);
        inbound.save(row);
        audit.record(row.getTenantId(), AuditDefaults.GOVERNANCE,
                "environment.promote.inbound.approved",
                identity.effectiveUser(), "app", appKey,
                AuditDefaults.SUCCESS, detail(row));
        apply(row, parseStored(row), identity.effectiveUser());
        return view(row);
    }

    /** Reject a pending package; nothing is applied. */
    public Map<String, Object> reject(
            EngineAccess.Identity identity, String workspaceKey,
            String appKey, String envKey, Long id, JsonNode body) {
        GovPromotionInboundEntity row = requireRow(identity,
                workspaceKey, appKey, envKey, id,
                GovernanceConstants.APPROVE);
        if (!PENDING_APPROVAL.equals(row.getStatus())) {
            throw conflict("Package is not pending approval");
        }
        row.setStatus(REJECTED);
        row.setDecidedBy(identity.effectiveUser());
        row.setDecisionReason(GovernanceService.textOrNull(body,
                "reason"));
        touch(row);
        inbound.save(row);
        audit.record(row.getTenantId(), AuditDefaults.GOVERNANCE,
                "environment.promote.inbound.rejected",
                identity.effectiveUser(), "app", appKey,
                AuditDefaults.SUCCESS, detail(row));
        return view(row);
    }

    /**
     * Roll back an applied/partial/failed package to the
     * captured pre-state. Idempotent: a package already rolled
     * back returns its stored outcome. Models the package
     * created where none existed cannot be removed through
     * the owning modules, so they are named in a
     * ROLLBACK_PARTIAL result instead of a false clean claim.
     */
    public Map<String, Object> rollback(
            EngineAccess.Identity identity, String workspaceKey,
            String appKey, String envKey, Long id, JsonNode body) {
        GovPromotionInboundEntity row = requireRow(identity,
                workspaceKey, appKey, envKey, id,
                GovernanceConstants.DEPLOY);
        if (ROLLED_BACK.equals(row.getStatus())
                || ROLLBACK_PARTIAL.equals(row.getStatus())) {
            return view(row);
        }
        if (!ROLLBACKABLE.contains(row.getStatus())
                || row.getPreStateJson() == null) {
            throw conflict("Package cannot be rolled back from"
                    + " status " + row.getStatus());
        }
        String reason = GovernanceService.textOrNull(body,
                "reason");
        if (reason == null) {
            throw new DesignException(
                    GovernanceConstants.ERR_INVALID, 400,
                    "Rollback requires a reason");
        }
        PromotionPackageCodec.Parsed parsed = parseStored(row);
        Set<String> appliedKeys = appliedModelKeys(row);
        List<Map<String, Object>> restored = new ArrayList<>();
        List<Map<String, Object>> failed = new ArrayList<>();
        JsonNode preState = PromotionPackageCodec
                .readJson(row.getPreStateJson());
        try (var held = claim.acquirePrefixed(
                "promotion-inbound", row.getTenantId(),
                row.getWorkspaceKey(), row.getAppKey())) {
            for (PromotionPackageCodec.Model model
                    : parsed.models()) {
                String key = model.type() + "/" + model.refKey();
                JsonNode pre = preState.path(key);
                if (pre.path("absent").asBoolean(false)) {
                    if (appliedKeys == null
                            || appliedKeys.contains(key)) {
                        failed.add(resultRow(model,
                                "created by this package; no safe"
                                        + " delete in the owning"
                                        + " module"));
                    }
                    continue;
                }
                if (pre.hasNonNull("error")) {
                    failed.add(resultRow(model,
                            "pre-state could not be captured: "
                                    + pre.path("error").asText()));
                    continue;
                }
                try {
                    Integer version = packages.deployModelSnapshot(
                            row.getTenantId(), model.type(),
                            model.refKey(), pre.get("snapshot"),
                            identity.effectiveUser());
                    Map<String, Object> entry = resultRow(model,
                            null);
                    entry.put("deployedVersion", version);
                    restored.add(entry);
                } catch (RuntimeException e) {
                    failed.add(resultRow(model,
                            String.valueOf(e.getMessage())));
                }
            }
        }
        row.setStatus(failed.isEmpty() ? ROLLED_BACK
                : ROLLBACK_PARTIAL);
        row.setRollbackResultJson(resultJson(restored, failed));
        touch(row);
        inbound.save(row);
        audit.record(row.getTenantId(), AuditDefaults.GOVERNANCE,
                "environment.promote.inbound.rolled-back",
                identity.effectiveUser(), "app", appKey,
                failed.isEmpty() ? AuditDefaults.SUCCESS
                        : AuditDefaults.FAILURE,
                detail(row) + " status=" + row.getStatus()
                        + " restored=" + restored.size()
                        + " failed=" + failed.size()
                        + " reason=" + reason);
        return view(row);
    }

    /** Capture pre-state, then deploy every model; honest status. */
    private void apply(GovPromotionInboundEntity row,
                       PromotionPackageCodec.Parsed parsed,
                       String actor) {
        try (var held = claim.acquirePrefixed(
                "promotion-inbound", row.getTenantId(),
                row.getWorkspaceKey(), row.getAppKey())) {
            row.setPreStateJson(capturePreState(row, parsed));
            row.setStatus(APPLYING);
            touch(row);
            inbound.save(row);
            List<Map<String, Object>> restored = new ArrayList<>();
            List<Map<String, Object>> failed = new ArrayList<>();
            for (PromotionPackageCodec.Model model
                    : parsed.models()) {
                try {
                    Integer version = packages.deployModelSnapshot(
                            row.getTenantId(), model.type(),
                            model.refKey(), model.snapshot(),
                            actor);
                    Map<String, Object> entry = resultRow(model,
                            null);
                    entry.put("deployedVersion", version);
                    restored.add(entry);
                } catch (RuntimeException e) {
                    failed.add(resultRow(model,
                            String.valueOf(e.getMessage())));
                }
            }
            row.setStatus(failed.isEmpty() ? APPLIED
                    : restored.isEmpty() ? FAILED : PARTIAL);
            row.setResultJson(resultJson(restored, failed));
            touch(row);
            inbound.save(row);
            String action = switch (row.getStatus()) {
                case APPLIED ->
                        "environment.promote.inbound.applied";
                case PARTIAL ->
                        "environment.promote.inbound.partial";
                default -> "environment.promote.inbound.failed";
            };
            audit.record(row.getTenantId(),
                    AuditDefaults.GOVERNANCE, action, actor, "app",
                    row.getAppKey(),
                    failed.isEmpty() ? AuditDefaults.SUCCESS
                            : AuditDefaults.FAILURE,
                    detail(row) + " status=" + row.getStatus()
                            + " restored=" + restored.size()
                            + " failed=" + failed.size()
                            + " sourceActor="
                            + row.getSourceActor());
        }
    }

    private String capturePreState(GovPromotionInboundEntity row,
                                   PromotionPackageCodec.Parsed parsed) {
        ObjectNode preState = mapper.createObjectNode();
        for (PromotionPackageCodec.Model model : parsed.models()) {
            ObjectNode entry = preState.putObject(
                    model.type() + "/" + model.refKey());
            try {
                JsonNode current = packages.snapshotModel(
                        row.getTenantId(), model.type(),
                        model.refKey());
                entry.set("snapshot", current);
            } catch (DesignException e) {
                if (e.getStatus() == 404) {
                    entry.put("absent", true);
                } else {
                    entry.put("error",
                            String.valueOf(e.getMessage()));
                }
            } catch (RuntimeException e) {
                entry.put("error", String.valueOf(e.getMessage()));
            }
        }
        return PromotionPackageCodec.writeJson(preState);
    }

    /** Model keys the apply step restored; null when unknown. */
    private Set<String> appliedModelKeys(
            GovPromotionInboundEntity row) {
        if (row.getResultJson() == null) {
            return null;
        }
        JsonNode result = PromotionPackageCodec
                .readJson(row.getResultJson());
        java.util.Set<String> keys = new java.util.LinkedHashSet<>();
        for (JsonNode entry : result.path("restored")) {
            keys.add(entry.path("type").asText() + "/"
                    + entry.path("refKey").asText());
        }
        return keys;
    }

    private GovPromotionInboundEntity requireRow(
            EngineAccess.Identity identity, String workspaceKey,
            String appKey, String envKey, Long id,
            String permission) {
        governance.requireAppPermission(identity, workspaceKey,
                appKey, permission);
        String tenant = identity.effectiveTenant();
        String workspace = governance.workspaceOf(tenant,
                workspaceKey, appKey);
        targets.environment(tenant, workspace, appKey, envKey);
        return inbound
                .findFirstByTenantIdAndWorkspaceKeyAndAppKeyAndEnvKeyAndId(
                        tenant, workspace, appKey, envKey, id)
                .orElseThrow(() -> new DesignException(
                        GovernanceConstants.ERR_NOT_FOUND, 404,
                        "Inbound promotion not found"));
    }

    private PromotionPackageCodec.Parsed parseStored(
            GovPromotionInboundEntity row) {
        return PromotionPackageCodec.validate(
                PromotionPackageCodec.readJson(row.getPackageJson()),
                governance);
    }

    private boolean timestampWithinWindow(String timestamp) {
        if (timestamp == null) {
            return false;
        }
        try {
            long value = Long.parseLong(timestamp.trim());
            long now = Instant.now().getEpochSecond();
            return Math.abs(now - value)
                    <= PromotionPackageCodec
                            .TIMESTAMP_WINDOW_SECONDS;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private void auditDenied(String tenant, String envKey,
                             String idempotencyKey) {
        audit.record(tenant == null || tenant.isBlank()
                        ? AuditDefaults.DEFAULT_TENANT : tenant,
                AuditDefaults.GOVERNANCE,
                "environment.promote.inbound.denied", null, "app",
                null, AuditDefaults.DENY,
                "environment=" + envKey + " idempotencyKey="
                        + idempotencyKey);
    }

    private String resultJson(List<Map<String, Object>> restored,
                              List<Map<String, Object>> failed) {
        ObjectNode result = mapper.createObjectNode();
        result.set("restored", mapper.valueToTree(restored));
        result.set("failed", mapper.valueToTree(failed));
        return PromotionPackageCodec.writeJson(result);
    }

    private static Map<String, Object> resultRow(
            PromotionPackageCodec.Model model, String error) {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("type", model.type());
        entry.put("key", model.key());
        entry.put("refKey", model.refKey());
        if (error != null) {
            entry.put("error", error);
        }
        return entry;
    }

    static Map<String, Object> view(
            GovPromotionInboundEntity row) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("id", row.getId());
        view.put("envKey", row.getEnvKey());
        view.put("status", row.getStatus());
        view.put("packageHash", row.getPackageHash());
        view.put("snapshotHash", row.getSnapshotHash());
        view.put("sourceInstanceId", row.getSourceInstanceId());
        view.put("sourceActor", row.getSourceActor());
        view.put("reason", row.getReason());
        view.put("decidedBy", row.getDecidedBy());
        view.put("decisionReason", row.getDecisionReason());
        view.put("createdAt", String.valueOf(row.getCreatedAt()));
        view.put("updatedAt", String.valueOf(row.getUpdatedAt()));
        putResult(view, "result", row.getResultJson());
        putResult(view, "rollbackResult",
                row.getRollbackResultJson());
        return view;
    }

    private static void putResult(Map<String, Object> view,
                                  String field, String json) {
        if (json == null) {
            return;
        }
        JsonNode node = PromotionPackageCodec.readJson(json);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("restored", new ObjectMapper().convertValue(
                node.path("restored"), List.class));
        result.put("failed", new ObjectMapper().convertValue(
                node.path("failed"), List.class));
        view.put(field, result);
    }

    private static String detail(GovPromotionInboundEntity row) {
        return "environment=" + row.getEnvKey()
                + " packageHash=" + PromotionPackageCodec
                        .shortHash(row.getPackageHash())
                + " idempotencyKey=" + row.getIdempotencyKey();
    }

    private static void touch(GovPromotionInboundEntity row) {
        row.setUpdatedAt(Instant.now());
    }

    private static DesignException conflict(String message) {
        return new DesignException(
                GovernanceConstants.ERR_CONFLICT, 409, message);
    }
}
