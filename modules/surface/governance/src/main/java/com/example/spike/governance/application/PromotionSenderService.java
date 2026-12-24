package com.example.spike.governance.application;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.example.spike.audit.api.AuditDefaults;
import com.example.spike.audit.api.AuditTrail;
import com.example.spike.design.api.AppPackages;
import com.example.spike.design.api.DesignException;
import com.example.spike.engineshared.api.EngineAccess;
import com.example.spike.governance.api.GovernanceConstants;
import com.example.spike.governance.infrastructure.persistence.GovAppEnvironmentEntity;
import com.example.spike.governance.infrastructure.persistence.GovApprovalEntity;
import com.example.spike.governance.infrastructure.persistence.GovApprovalRepository;
import com.example.spike.governance.infrastructure.persistence.GovPromotionEntity;
import com.example.spike.governance.infrastructure.persistence.GovPromotionRepository;
import com.example.spike.secrets.api.BoundSecretPort;
import com.example.spike.secrets.api.SecretContext;
import com.example.spike.web.api.EgressGuard;
import com.example.spike.web.api.EgressTarget;
import com.example.spike.web.api.HttpTransport;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Direct cross-instance promotion, source side (lát D,
 * own-decision; supersedes D9 in part, the git channel
 * stays). Builds a package v1 from the app's current model
 * snapshots, gates production/approval-required environments
 * on an existing approval whose snapshot hash matches the
 * package content, then sends it to the environment's target
 * instance: operator allowlist + egress check first, secret
 * resolved only after that through {@link BoundSecretPort}
 * (purpose GOVERNANCE_PROMOTION, exact destination), Bearer
 * token + HMAC signature over timestamp/idempotency-key/
 * package-hash, pinned transport, no redirects. The exact
 * package is stored on the promotion row before sending, so
 * a retry with the same idempotency key after a timeout
 * resends byte-identical content and the target can dedupe.
 * The token never enters a URL, log, audit row or response.
 */
@Service
public class PromotionSenderService {

    private final GovernanceService governance;
    private final GitTargetResolver targets;
    private final AppPackages packages;
    private final GovApprovalRepository approvals;
    private final GovPromotionRepository promotions;
    private final BoundSecretPort secrets;
    private final PromotionTargetPolicy policy;
    private final EgressGuard egress;
    private final HttpTransport transport;
    private final AuditTrail audit;
    private final ObjectMapper mapper = new ObjectMapper();

    @Autowired
    public PromotionSenderService(
            GovernanceService governance,
            GitTargetResolver targets, AppPackages packages,
            GovApprovalRepository approvals,
            GovPromotionRepository promotions,
            BoundSecretPort secrets,
            PromotionTargetPolicy policy, EgressGuard egress,
            HttpTransport transport, AuditTrail audit) {
        this.governance = governance;
        this.targets = targets;
        this.packages = packages;
        this.approvals = approvals;
        this.promotions = promotions;
        this.secrets = secrets;
        this.policy = policy;
        this.egress = egress;
        this.transport = transport;
        this.audit = audit;
    }

    /**
     * Promote the app's current content to the environment's
     * target instance. Body: {@code reason} (optional),
     * {@code commitSha} (optional traceability),
     * {@code approvalId} (optional; required implicitly for
     * approval-required environments — any approved/deployed
     * approval with a matching snapshot hash satisfies it),
     * {@code idempotencyKey} (optional uuid; reuse it to retry
     * the exact same package after a timeout).
     */
    public Map<String, Object> promoteDirect(
            EngineAccess.Identity identity, String workspaceKey,
            String appKey, String envKey, JsonNode body) {
        governance.requireAppPermission(identity, workspaceKey,
                appKey, GovernanceConstants.DEPLOY);
        String tenant = identity.effectiveTenant();
        String workspace = governance.workspaceOf(tenant,
                workspaceKey, appKey);
        GovAppEnvironmentEntity env = targets.environment(
                tenant, workspace, appKey, envKey);
        String reason = GovernanceService.textOrNull(body,
                "reason");
        if (reason != null && reason.length() > 1024) {
            throw invalid("reason is too long (max 1024 chars)");
        }
        String commitSha = GovernanceService.textOrNull(body,
                "commitSha");
        if (commitSha != null
                && !commitSha.matches("[0-9a-fA-F]{4,64}")) {
            throw invalid("commitSha is invalid");
        }
        String idempotencyKey = idempotencyKey(body);
        if (env.getTargetBaseUrl() == null
                || env.getTargetSecretRef() == null) {
            throw invalid("Environment '" + envKey + "' has no"
                    + " direct promotion target configured");
        }
        PromotionTargetPolicy.Target target = policy
                .validateBaseUrl(env.getTargetBaseUrl());

        GovPromotionEntity existing = promotions
                .findFirstByTenantIdAndIdempotencyKey(tenant,
                        idempotencyKey)
                .orElse(null);
        if (existing != null) {
            return resend(identity, env, target, existing);
        }

        List<PromotionPackageCodec.Model> models =
                currentModels(tenant, workspace, appKey);
        String snapshotHash = PromotionPackageCodec
                .snapshotHash(governance, models);
        Long approvalId = approvalGate(identity, workspace,
                appKey, env, snapshotHash, body);

        ObjectNode manifest = buildManifest(identity, workspace,
                appKey, envKey, reason, commitSha, approvalId,
                snapshotHash, models);
        String packageJson = PromotionPackageCodec
                .writeJson(manifest);
        if (packageJson.getBytes(StandardCharsets.UTF_8).length
                > PromotionPackageCodec.MAX_PACKAGE_BYTES) {
            throw new DesignException(
                    GovernanceConstants.ERR_PROMOTION_TOO_LARGE,
                    413, "Promotion package exceeds the size"
                            + " limit");
        }
        GovPromotionEntity row = new GovPromotionEntity();
        row.setTenantId(tenant);
        row.setWorkspaceKey(workspace);
        row.setAppKey(appKey);
        row.setEnvKey(envKey);
        row.setChannel("DIRECT");
        row.setCommitSha(commitSha);
        row.setSnapshotHash(snapshotHash);
        row.setPackageHash(manifest.path("packageHash").asText());
        row.setPackageJson(packageJson);
        row.setTargetBaseUrl(target.baseUrl());
        row.setIdempotencyKey(idempotencyKey);
        row.setStatus("SENDING");
        row.setActor(identity.effectiveUser());
        row.setReason(reason);
        row.setCreatedAt(Instant.now());
        try {
            promotions.save(row);
        } catch (DataIntegrityViolationException race) {
            GovPromotionEntity winner = promotions
                    .findFirstByTenantIdAndIdempotencyKey(tenant,
                            idempotencyKey)
                    .orElseThrow(() -> race);
            return resend(identity, env, target, winner);
        }
        return send(identity, env, target, row);
    }

    /** Retry: resend the stored package byte-identically. */
    private Map<String, Object> resend(
            EngineAccess.Identity identity,
            GovAppEnvironmentEntity env,
            PromotionTargetPolicy.Target target,
            GovPromotionEntity row) {
        if (!"DIRECT".equals(row.getChannel())
                || row.getPackageJson() == null
                || !row.getEnvKey().equals(env.getEnvKey())
                || !row.getAppKey().equals(env.getAppKey())) {
            throw new DesignException(
                    GovernanceConstants.ERR_CONFLICT, 409,
                    "Idempotency-Key was already used for a"
                            + " different promotion");
        }
        return send(identity, env, target, row);
    }

    private Map<String, Object> send(
            EngineAccess.Identity identity,
            GovAppEnvironmentEntity env,
            PromotionTargetPolicy.Target target,
            GovPromotionEntity row) {
        String tenant = identity.effectiveTenant();
        // Allowlist + egress before the secret is touched.
        EgressTarget pinned = policy.requireSendable(egress,
                target);
        String secret;
        try {
            secret = secrets.resolveBound(
                    SecretContext.tenant(tenant,
                            SecretContext.Purpose
                                    .GOVERNANCE_PROMOTION,
                            SecretContext.Destination.of(
                                    target.scheme(), target.host(),
                                    target.port())),
                    env.getTargetSecretRef()).value();
        } catch (RuntimeException e) {
            audit.record(tenant, AuditDefaults.GOVERNANCE,
                    "environment.promote.direct.denied",
                    identity.effectiveUser(), "app",
                    row.getAppKey(), AuditDefaults.DENY,
                    detail(env, row) + " reason=secret");
            throw invalid("Promotion secret could not be"
                    + " resolved for this target");
        }
        String timestamp = String.valueOf(
                Instant.now().getEpochSecond());
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Authorization", "Bearer " + secret);
        headers.put("Content-Type", "application/json");
        headers.put("Idempotency-Key", row.getIdempotencyKey());
        headers.put("X-Promotion-Timestamp", timestamp);
        headers.put("X-Promotion-Signature",
                PromotionPackageCodec.signature(secret, timestamp,
                        row.getIdempotencyKey(),
                        row.getPackageHash()));
        HttpTransport.Response response;
        try {
            response = transport.send(pinned, "POST", headers,
                    row.getPackageJson(),
                    Duration.ofSeconds(10),
                    Duration.ofSeconds(60));
        } catch (IOException | InterruptedException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            row.setStatus("FAILED");
            row.setRemoteStatus("UNREACHABLE");
            promotions.save(row);
            audit.record(tenant, AuditDefaults.GOVERNANCE,
                    "environment.promote.direct.failed",
                    identity.effectiveUser(), "app",
                    row.getAppKey(), AuditDefaults.FAILURE,
                    detail(env, row) + " reason=unreachable");
            throw new DesignException(
                    GovernanceConstants.ERR_PROMOTION_FAILED, 502,
                    "Promotion target could not be reached;"
                            + " retry with the same"
                            + " Idempotency-Key");
        }
        JsonNode remote = parseRemote(response.body());
        String remoteStatus = remote == null ? null
                : remote.path("status").asText(null);
        row.setRemoteStatus(remoteStatus == null
                ? "HTTP_" + response.status()
                : truncate(remoteStatus, 32));
        if (response.status() < 200 || response.status() >= 300
                || remoteStatus == null) {
            row.setStatus("FAILED");
            promotions.save(row);
            audit.record(tenant, AuditDefaults.GOVERNANCE,
                    "environment.promote.direct.failed",
                    identity.effectiveUser(), "app",
                    row.getAppKey(), AuditDefaults.FAILURE,
                    detail(env, row) + " http="
                            + response.status());
            throw new DesignException(
                    GovernanceConstants.ERR_PROMOTION_FAILED, 502,
                    "Promotion target rejected the package"
                            + " (HTTP " + response.status() + ")");
        }
        row.setStatus(switch (remoteStatus) {
            case "APPLIED" -> "SUCCESS";
            case "PARTIAL" -> "PARTIAL";
            case "PENDING_APPROVAL" -> "PENDING_APPROVAL";
            default -> "FAILED";
        });
        promotions.save(row);
        audit.record(tenant, AuditDefaults.GOVERNANCE,
                "environment.promote.direct.sent",
                identity.effectiveUser(), "app", row.getAppKey(),
                "FAILED".equals(row.getStatus())
                        ? AuditDefaults.FAILURE
                        : AuditDefaults.SUCCESS,
                detail(env, row) + " remoteStatus="
                        + remoteStatus);
        Map<String, Object> view = GovernanceEnvironmentService
                .view(row);
        view.put("idempotencyKey", row.getIdempotencyKey());
        view.put("remote", mapper.convertValue(remote, Map.class));
        return view;
    }

    /**
     * Production/approval-required environments only send
     * content an approval already covered: an APPROVED or
     * DEPLOYED approval for this app whose snapshot hash
     * equals the package snapshot hash. Content changed after
     * approval hashes differently and is refused (409).
     */
    private Long approvalGate(EngineAccess.Identity identity,
                              String workspace, String appKey,
                              GovAppEnvironmentEntity env,
                              String snapshotHash, JsonNode body) {
        Long approvalId = body != null
                && body.path("approvalId").isNumber()
                        ? body.path("approvalId").asLong() : null;
        if (!env.isApprovalRequired() && !env.isProduction()) {
            return approvalId;
        }
        List<GovApprovalEntity> candidates = approvals
                .findByTenantIdAndWorkspaceKeyAndAppKeyOrderByIdDesc(
                        identity.effectiveTenant(), workspace,
                        appKey);
        for (GovApprovalEntity candidate : candidates) {
            if (approvalId != null
                    && !approvalId.equals(candidate.getId())) {
                continue;
            }
            boolean decided = GovernanceConstants.APPROVED
                    .equals(candidate.getStatus())
                    || GovernanceConstants.DEPLOYED
                            .equals(candidate.getStatus());
            if (decided && snapshotHash.equals(
                    governance.approvalSnapshotHash(candidate))) {
                return candidate.getId();
            }
        }
        audit.record(identity.effectiveTenant(),
                AuditDefaults.GOVERNANCE,
                "environment.promote.direct.denied",
                identity.effectiveUser(), "app", appKey,
                AuditDefaults.DENY,
                "environment=" + env.getEnvKey()
                        + " approvalRequired=true snapshotHash="
                        + PromotionPackageCodec
                                .shortHash(snapshotHash));
        throw new DesignException(
                GovernanceConstants.ERR_APPROVAL_REQUIRED, 409,
                "Deployment approval is required for"
                        + " environment '" + env.getEnvKey()
                        + "'; submit and approve the current"
                        + " content first");
    }

    private List<PromotionPackageCodec.Model> currentModels(
            String tenant, String workspace, String appKey) {
        List<AppPackages.ModelRef> refs = packages.appModelRefs(
                tenant, appKey, workspace);
        if (refs.size() > PromotionPackageCodec.MAX_MODELS) {
            throw new DesignException(
                    GovernanceConstants.ERR_PROMOTION_TOO_LARGE,
                    413, "App has more than "
                            + PromotionPackageCodec.MAX_MODELS
                            + " models; promotion package cap"
                            + " exceeded");
        }
        List<PromotionPackageCodec.Model> models =
                new ArrayList<>();
        for (AppPackages.ModelRef ref : refs) {
            JsonNode snapshot = packages.snapshotModel(tenant,
                    ref.type(), ref.refKey());
            models.add(new PromotionPackageCodec.Model(
                    ref.type(), ref.key(), ref.refKey(), snapshot,
                    governance.snapshotHash(snapshot)));
        }
        return models;
    }

    private ObjectNode buildManifest(
            EngineAccess.Identity identity, String workspace,
            String appKey, String envKey, String reason,
            String commitSha, Long approvalId, String snapshotHash,
            List<PromotionPackageCodec.Model> models) {
        ObjectNode manifest = mapper.createObjectNode();
        manifest.put("formatVersion",
                PromotionPackageCodec.FORMAT_VERSION);
        manifest.put("packageId", UUID.randomUUID().toString());
        manifest.put("sourceInstanceId", policy.instanceId());
        manifest.put("tenantId", identity.effectiveTenant());
        manifest.put("workspaceKey", workspace);
        manifest.put("appKey", appKey);
        manifest.put("envKey", envKey);
        manifest.put("createdAt", Instant.now().toString());
        manifest.put("actor", identity.effectiveUser());
        if (reason != null) {
            manifest.put("reason", reason);
        }
        if (commitSha != null) {
            manifest.put("commitSha", commitSha);
        }
        if (approvalId != null) {
            manifest.put("approvalId", approvalId);
        }
        manifest.put("snapshotHash", snapshotHash);
        ArrayNode array = manifest.putArray("models");
        for (PromotionPackageCodec.Model model : models) {
            ObjectNode entry = array.addObject();
            entry.put("type", model.type());
            entry.put("key", model.key());
            entry.put("refKey", model.refKey());
            entry.set("snapshot", model.snapshot());
            entry.put("modelHash", model.modelHash());
        }
        manifest.put("packageHash",
                PromotionPackageCodec.packageHash(manifest));
        return manifest;
    }

    private JsonNode parseRemote(String body) {
        if (body == null || body.isBlank()
                || body.length() > 1_000_000) {
            return null;
        }
        try {
            JsonNode node = mapper.readTree(body);
            return node.isObject() ? node : null;
        } catch (Exception e) {
            return null;
        }
    }

    private String idempotencyKey(JsonNode body) {
        String value = GovernanceService.textOrNull(body,
                "idempotencyKey");
        if (value == null) {
            return UUID.randomUUID().toString();
        }
        try {
            return UUID.fromString(value).toString();
        } catch (RuntimeException e) {
            throw invalid("idempotencyKey must be a uuid");
        }
    }

    private static String detail(GovAppEnvironmentEntity env,
                                 GovPromotionEntity row) {
        return "environment=" + env.getEnvKey()
                + " packageHash=" + PromotionPackageCodec
                        .shortHash(row.getPackageHash())
                + " idempotencyKey=" + row.getIdempotencyKey();
    }

    private static String truncate(String value, int max) {
        return value.length() <= max ? value
                : value.substring(0, max);
    }

    private static DesignException invalid(String message) {
        return new DesignException(
                GovernanceConstants.ERR_INVALID, 400, message);
    }
}
