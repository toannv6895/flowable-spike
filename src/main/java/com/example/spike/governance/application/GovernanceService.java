package com.example.spike.governance.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.design.application.AppPackageService;
import com.example.spike.design.domain.DesignException;
import com.example.spike.design.domain.ModelTypes;
import com.example.spike.governance.domain.GovernanceConstants;
import com.example.spike.governance.infrastructure.persistence.GovApprovalEntity;
import com.example.spike.governance.infrastructure.persistence.GovApprovalRepository;
import com.example.spike.governance.infrastructure.persistence.GovAssignmentEntity;
import com.example.spike.governance.infrastructure.persistence.GovAssignmentRepository;
import com.example.spike.governance.infrastructure.persistence.GovPolicyEntity;
import com.example.spike.governance.infrastructure.persistence.GovPolicyRepository;
import com.example.spike.governance.infrastructure.persistence.GovRevisionEntity;
import com.example.spike.governance.infrastructure.persistence.GovRevisionRepository;
import com.example.spike.governance.infrastructure.persistence.GovRoleEntity;
import com.example.spike.governance.infrastructure.persistence.GovRoleRepository;
import com.example.spike.modeling.application.ModelingAccessControl;
import com.example.spike.platform.audit.AuditDefaults;
import com.example.spike.platform.audit.UnifiedAuditService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Design governance [own-decision; concepts from public docs]:
 * unified revision diff for all 24 model types, deployment approval
 * (requester != approver), per-app custom roles, and the app policy
 * (approval on/off + git remote config). Revisions snapshot the
 * owning-module definition through AppPackageService, captured on
 * demand / approval submit / git commit / restore, and lazily when
 * history is read and the current snapshot changed — so diff always
 * compares real stored snapshots, never a re-render.
 */
@Service
public class GovernanceService {

    private final AppPackageService packages;
    private final StructuralDiff differ;
    private final GovRevisionRepository revisions;
    private final GovPolicyRepository policies;
    private final GovApprovalRepository approvals;
    private final GovRoleRepository roles;
    private final GovAssignmentRepository assignments;
    private final UnifiedAuditService audit;
    private final ObjectMapper mapper = new ObjectMapper();

    public GovernanceService(AppPackageService packages,
                             StructuralDiff differ,
                             GovRevisionRepository revisions,
                             GovPolicyRepository policies,
                             GovApprovalRepository approvals,
                             GovRoleRepository roles,
                             GovAssignmentRepository assignments,
                             UnifiedAuditService audit) {
        this.packages = packages;
        this.differ = differ;
        this.revisions = revisions;
        this.policies = policies;
        this.approvals = approvals;
        this.roles = roles;
        this.assignments = assignments;
        this.audit = audit;
    }

    // --- app-level permission ---

    /**
     * Effective app permissions. Global admin / dev-system caller keep
     * full access. When no assignment exists for the app, legacy
     * behavior applies (all permissions, gated by the global design
     * permissions upstream). Once assignments exist, only assigned
     * users/groups hold their role permissions; admin implies all.
     */
    public Set<String> appPermissions(
            ModelingAccessControl.Identity identity,
            String workspaceKey, String appKey) {
        String tenant = identity.effectiveTenant();
        String workspace = packages.appWorkspace(tenant, appKey,
                workspaceKey);
        if (identity.isAdmin() || identity.isDevMode()) {
            return new LinkedHashSet<>(GovernanceConstants.PERMISSIONS);
        }
        List<GovAssignmentEntity> appAssignments = assignments
                .findByTenantIdAndWorkspaceKeyAndAppKey(tenant, workspace,
                        appKey);
        if (appAssignments.isEmpty()) {
            return new LinkedHashSet<>(GovernanceConstants.PERMISSIONS);
        }
        Map<String, GovRoleEntity> byKey = new LinkedHashMap<>();
        roles.findByTenantIdAndWorkspaceKeyAndAppKeyOrderByRoleKeyAsc(
                tenant, workspace, appKey)
                .forEach(r -> byKey.put(r.getRoleKey(), r));
        Set<String> granted = new LinkedHashSet<>();
        for (GovAssignmentEntity a : appAssignments) {
            boolean mine = ("user".equals(a.getSubjectType())
                    && a.getSubjectKey().equals(identity.effectiveUser()))
                    || ("group".equals(a.getSubjectType())
                    && identity.groups().contains(a.getSubjectKey()));
            GovRoleEntity role = byKey.get(a.getRoleKey());
            if (mine && role != null) {
                granted.addAll(splitCsv(role.getPermissions()));
            }
        }
        if (granted.contains(GovernanceConstants.ADMIN)) {
            granted.addAll(GovernanceConstants.PERMISSIONS);
        }
        return granted;
    }

    public void requireAppPermission(
            ModelingAccessControl.Identity identity,
            String workspaceKey, String appKey, String permission) {
        if (!appPermissions(identity, workspaceKey, appKey)
                .contains(permission)) {
            audit.record(identity.effectiveTenant(),
                    AuditDefaults.GOVERNANCE, "app-permission.denied",
                    identity.effectiveUser(), "app", appKey,
                    AuditDefaults.DENY, "permission=" + permission);
            throw new DesignException(GovernanceConstants.ERR_FORBIDDEN,
                    403, "App permission '" + permission
                    + "' is required for app '" + appKey + "'");
        }
    }

    // --- policy ---

    public Map<String, Object> policy(
            ModelingAccessControl.Identity identity,
            String workspaceKey, String appKey) {
        String workspace = packages.appWorkspace(
                identity.effectiveTenant(), appKey, workspaceKey);
        return policyView(policyRow(identity.effectiveTenant(), workspace,
                appKey), workspace, appKey);
    }

    @Transactional
    public Map<String, Object> savePolicy(
            ModelingAccessControl.Identity identity,
            String workspaceKey, String appKey, JsonNode body) {
        requireAppPermission(identity, workspaceKey, appKey,
                GovernanceConstants.ADMIN);
        String tenant = identity.effectiveTenant();
        String workspace = packages.appWorkspace(tenant, appKey,
                workspaceKey);
        GovPolicyEntity row = policies
                .findFirstByTenantIdAndWorkspaceKeyAndAppKey(tenant,
                        workspace, appKey)
                .orElseGet(GovPolicyEntity::new);
        row.setTenantId(tenant);
        row.setWorkspaceKey(workspace);
        row.setAppKey(appKey);
        if (body != null && body.has("approvalRequired")) {
            row.setApprovalRequired(
                    body.path("approvalRequired").asBoolean(false));
        }
        if (body != null && body.has("gitRemoteUrl")) {
            row.setGitRemoteUrl(validateRemoteUrl(
                    textOrNull(body, "gitRemoteUrl")));
        }
        if (body != null && body.has("gitBranch")) {
            String branch = textOrNull(body, "gitBranch");
            row.setGitBranch(branch == null ? "main" : branch);
        }
        if (body != null && body.has("gitSecretRef")) {
            String ref = textOrNull(body, "gitSecretRef");
            if (ref != null && !ref.startsWith("secret://")) {
                throw invalid("gitSecretRef must be a secret:// "
                        + "reference; plaintext git credentials are "
                        + "never stored");
            }
            row.setGitSecretRef(ref);
        }
        row.setUpdatedBy(identity.effectiveUser());
        row.setUpdatedAt(Instant.now());
        policies.save(row);
        audit.record(tenant, AuditDefaults.GOVERNANCE, "policy.save",
                identity.effectiveUser(), "app", appKey,
                AuditDefaults.SUCCESS,
                "approvalRequired=" + row.getApprovalRequired()
                        + " gitRemote=" + (row.getGitRemoteUrl() != null));
        return policyView(row, workspace, appKey);
    }

    public boolean approvalRequired(String tenant, String workspaceKey,
                                    String appKey) {
        String workspace = packages.appWorkspace(tenant, appKey,
                workspaceKey);
        return policyRow(tenant, workspace, appKey)
                .getApprovalRequired();
    }

    private GovPolicyEntity policyRow(String tenant, String workspace,
                                      String appKey) {
        return policies.findFirstByTenantIdAndWorkspaceKeyAndAppKey(
                tenant, workspace, appKey).orElseGet(() -> {
            GovPolicyEntity row = new GovPolicyEntity();
            row.setTenantId(tenant);
            row.setWorkspaceKey(workspace);
            row.setAppKey(appKey);
            row.setApprovalRequired(false);
            row.setGitBranch("main");
            return row;
        });
    }

    GovPolicyEntity policyEntity(String tenant, String workspace,
                                 String appKey) {
        return policyRow(tenant, workspace, appKey);
    }

    private Map<String, Object> policyView(GovPolicyEntity row,
                                           String workspace,
                                           String appKey) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("appKey", appKey);
        view.put("workspaceKey", workspace);
        view.put("approvalRequired", row.getApprovalRequired());
        view.put("gitRemoteUrl", row.getGitRemoteUrl());
        view.put("gitBranch", row.getGitBranch() == null ? "main"
                : row.getGitBranch());
        // Only the reference is exposed, never a resolved value.
        view.put("gitSecretRef", row.getGitSecretRef());
        view.put("updatedBy", row.getUpdatedBy());
        return view;
    }

    static String validateRemoteUrl(String url) {
        if (url == null) {
            return null;
        }
        // Reject embedded credentials (https://user:pass@host/...).
        if (url.matches("(?i)^[a-z][a-z0-9+.-]*://[^/@\\s]+:[^/@\\s]+@.*")) {
            throw invalid("git remote URL must not embed credentials; "
                    + "use gitSecretRef secret:// instead");
        }
        return url;
    }

    // --- revision diff (all 24 types) ---

    /** History for one model; lazily captures a changed snapshot. */
    @Transactional
    public List<Map<String, Object>> revisionHistory(
            ModelingAccessControl.Identity identity, String workspaceKey,
            String appKey, String type, String key) {
        requireAppPermission(identity, workspaceKey, appKey,
                GovernanceConstants.VIEW);
        AppPackageService.ModelRef ref = requireModel(identity,
                workspaceKey, appKey, type, key);
        captureIfChanged(identity, ref, "auto");
        return revisions
                .findByTenantIdAndWorkspaceKeyAndAppKeyAndModelTypeAndModelKeyOrderBySeqDesc(
                        identity.effectiveTenant(), ref.workspaceKey(),
                        appKey, type, key)
                .stream().map(this::revisionView).toList();
    }

    @Transactional
    public Map<String, Object> captureRevision(
            ModelingAccessControl.Identity identity, String workspaceKey,
            String appKey, String type, String key) {
        requireAppPermission(identity, workspaceKey, appKey,
                GovernanceConstants.EDIT);
        AppPackageService.ModelRef ref = requireModel(identity,
                workspaceKey, appKey, type, key);
        GovRevisionEntity row = captureIfChanged(identity, ref, "manual");
        audit.record(identity.effectiveTenant(),
                AuditDefaults.GOVERNANCE, "revision.capture",
                identity.effectiveUser(), type, key,
                AuditDefaults.SUCCESS, "seq=" + row.getSeq());
        return revisionView(row);
    }

    /** Capture every app model (approval submit / git commit). */
    @Transactional
    public int captureAppRevisions(
            ModelingAccessControl.Identity identity, String workspaceKey,
            String appKey, String source) {
        int captured = 0;
        for (AppPackageService.ModelRef ref : packages.appModelRefs(
                identity.effectiveTenant(), appKey, workspaceKey)) {
            try {
                int before = latestSeq(identity, ref);
                GovRevisionEntity row = captureIfChanged(identity, ref,
                        source);
                if (row.getSeq() > before) {
                    captured++;
                }
            } catch (RuntimeException ignored) {
                // A model whose owning definition is missing does not
                // block capturing the rest; deploy surfaces the error.
            }
        }
        return captured;
    }

    @Transactional
    public Map<String, Object> revisionDiff(
            ModelingAccessControl.Identity identity, String workspaceKey,
            String appKey, String type, String key, Integer fromSeq,
            Integer toSeq) {
        requireAppPermission(identity, workspaceKey, appKey,
                GovernanceConstants.VIEW);
        AppPackageService.ModelRef ref = requireModel(identity,
                workspaceKey, appKey, type, key);
        captureIfChanged(identity, ref, "auto");
        List<GovRevisionEntity> history = revisions
                .findByTenantIdAndWorkspaceKeyAndAppKeyAndModelTypeAndModelKeyOrderBySeqDesc(
                        identity.effectiveTenant(), ref.workspaceKey(),
                        appKey, type, key);
        if (history.isEmpty()) {
            throw new DesignException(
                    GovernanceConstants.ERR_NOT_FOUND, 404,
                    "No revisions captured for " + type + "/" + key
                    + " yet");
        }
        GovRevisionEntity to = pick(history, toSeq, history.get(0));
        GovRevisionEntity from = pick(history, fromSeq,
                history.size() > 1 ? history.get(1) : history.get(0));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("type", type);
        result.put("key", key);
        result.put("name", ref.name());
        result.put("from", revisionView(from));
        result.put("to", revisionView(to));
        result.putAll(differ.diff(readJson(from.getContentJson()),
                readJson(to.getContentJson())));
        return result;
    }

    private GovRevisionEntity pick(List<GovRevisionEntity> history,
                                   Integer seq,
                                   GovRevisionEntity fallback) {
        if (seq == null) {
            return fallback;
        }
        return history.stream().filter(r -> r.getSeq() == seq)
                .findFirst().orElseThrow(() -> new DesignException(
                        GovernanceConstants.ERR_NOT_FOUND, 404,
                        "Revision " + seq + " not found"));
    }

    private int latestSeq(ModelingAccessControl.Identity identity,
                          AppPackageService.ModelRef ref) {
        return revisions
                .findFirstByTenantIdAndWorkspaceKeyAndAppKeyAndModelTypeAndModelKeyOrderBySeqDesc(
                        identity.effectiveTenant(), ref.workspaceKey(),
                        ref.appKey(), ref.type(), ref.key())
                .map(GovRevisionEntity::getSeq).orElse(0);
    }

    GovRevisionEntity captureIfChanged(
            ModelingAccessControl.Identity identity,
            AppPackageService.ModelRef ref, String source) {
        return captureIfChanged(identity, ref.appKey(), ref, source);
    }

    @Transactional
    public GovRevisionEntity captureIfChanged(
            ModelingAccessControl.Identity identity, String appKey,
            AppPackageService.ModelRef ref, String source) {
        JsonNode snapshot = packages.snapshotModel(
                identity.effectiveTenant(), ref.type(), ref.refKey());
        String json = writeJson(snapshot);
        String hash = sha256(json);
        var latest = revisions
                .findFirstByTenantIdAndWorkspaceKeyAndAppKeyAndModelTypeAndModelKeyOrderBySeqDesc(
                        identity.effectiveTenant(), ref.workspaceKey(),
                        appKey, ref.type(), ref.key());
        if (latest.isPresent()
                && hash.equals(latest.get().getContentHash())) {
            return latest.get();
        }
        GovRevisionEntity row = new GovRevisionEntity();
        row.setTenantId(identity.effectiveTenant());
        row.setWorkspaceKey(ref.workspaceKey());
        row.setAppKey(appKey);
        row.setModelType(ref.type());
        row.setModelKey(ref.key());
        row.setRefKey(ref.refKey());
        row.setSeq(latest.map(r -> r.getSeq() + 1).orElse(1));
        row.setRegistryVersion(ref.registryVersion());
        row.setDefinitionVersion(snapshot.hasNonNull("version")
                ? snapshot.get("version").asInt() : null);
        row.setContentJson(json);
        row.setContentHash(hash);
        row.setActor(identity.effectiveUser());
        row.setSource(source);
        row.setCreatedAt(Instant.now());
        return revisions.save(row);
    }

    private Map<String, Object> revisionView(GovRevisionEntity r) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("seq", r.getSeq());
        view.put("type", r.getModelType());
        view.put("key", r.getModelKey());
        view.put("registryVersion", r.getRegistryVersion());
        view.put("definitionVersion", r.getDefinitionVersion());
        view.put("actor", r.getActor());
        view.put("source", r.getSource());
        view.put("createdAt", String.valueOf(r.getCreatedAt()));
        view.put("hash", r.getContentHash() == null ? null
                : r.getContentHash().substring(0, 12));
        return view;
    }

    AppPackageService.ModelRef requireModel(
            ModelingAccessControl.Identity identity, String workspaceKey,
            String appKey, String type, String key) {
        if (!ModelTypes.isKnown(type)) {
            throw invalid("Unknown model type '" + type + "'");
        }
        return packages.appModelRefs(identity.effectiveTenant(), appKey,
                        workspaceKey).stream()
                .filter(m -> m.type().equals(type) && m.key().equals(key))
                .findFirst()
                .orElseThrow(() -> new DesignException(
                        GovernanceConstants.ERR_NOT_FOUND, 404,
                        "Model " + type + "/" + key + " not found in app '"
                        + appKey + "'"));
    }

    // --- deployment approval ---

    @Transactional
    public Map<String, Object> submitApproval(
            ModelingAccessControl.Identity identity, String workspaceKey,
            String appKey, JsonNode body) {
        requireAppPermission(identity, workspaceKey, appKey,
                GovernanceConstants.DEPLOY);
        String tenant = identity.effectiveTenant();
        String workspace = packages.appWorkspace(tenant, appKey,
                workspaceKey);
        captureAppRevisions(identity, workspaceKey, appKey,
                "approval-submit");
        // Snapshot + diff vs latest DEPLOYED package, per model.
        Map<String, JsonNode> deployed = packages.deployedSnapshots(
                tenant, appKey, workspaceKey);
        ObjectNode snapshot = mapper.createObjectNode();
        List<Map<String, Object>> diffs = new ArrayList<>();
        for (AppPackageService.ModelRef ref : packages.appModelRefs(
                tenant, appKey, workspaceKey)) {
            JsonNode current;
            try {
                current = packages.snapshotModel(tenant, ref.type(),
                        ref.refKey());
            } catch (RuntimeException e) {
                current = mapper.createObjectNode()
                        .put("snapshotError", String.valueOf(
                                e.getMessage()));
            }
            ObjectNode entry = mapper.createObjectNode();
            entry.put("type", ref.type());
            entry.put("key", ref.key());
            entry.put("refKey", ref.refKey());
            entry.set("snapshot", current);
            snapshot.set(ref.type() + "/" + ref.key(), entry);
            JsonNode before = deployed.get(ref.type() + "/" + ref.refKey());
            Map<String, Object> d = differ.diff(
                    before == null ? mapper.createObjectNode() : before,
                    current);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("type", ref.type());
            row.put("key", ref.key());
            row.put("name", ref.name());
            row.put("added", d.get("added"));
            row.put("removed", d.get("removed"));
            row.put("changed", d.get("changed"));
            row.put("total", d.get("total"));
            row.put("changes", d.get("changes"));
            diffs.add(row);
        }
        GovApprovalEntity row = new GovApprovalEntity();
        row.setTenantId(tenant);
        row.setWorkspaceKey(workspace);
        row.setAppKey(appKey);
        row.setRequester(identity.effectiveUser());
        row.setStatus(GovernanceConstants.PENDING);
        row.setReason(textOrNull(body, "reason"));
        row.setSnapshotJson(writeJson(snapshot));
        row.setDiffJson(writeJson(mapper.valueToTree(diffs)));
        row.setCreatedAt(Instant.now());
        approvals.save(row);
        audit.record(tenant, AuditDefaults.GOVERNANCE,
                "approval.submit", identity.effectiveUser(), "app",
                appKey, AuditDefaults.SUCCESS,
                "request=" + requestKey(row) + " models=" + diffs.size());
        return approvalView(row, true);
    }

    public List<Map<String, Object>> listApprovals(
            ModelingAccessControl.Identity identity, String workspaceKey,
            String appKey) {
        requireAppPermission(identity, workspaceKey, appKey,
                GovernanceConstants.VIEW);
        String workspace = packages.appWorkspace(
                identity.effectiveTenant(), appKey, workspaceKey);
        return approvals
                .findByTenantIdAndWorkspaceKeyAndAppKeyOrderByIdDesc(
                        identity.effectiveTenant(), workspace, appKey)
                .stream().map(r -> approvalView(r, false)).toList();
    }

    public Map<String, Object> getApproval(
            ModelingAccessControl.Identity identity, Long id) {
        GovApprovalEntity row = requireApproval(identity, id);
        requireAppPermission(identity, row.getWorkspaceKey(),
                row.getAppKey(), GovernanceConstants.VIEW);
        return approvalView(row, true);
    }

    /** Approve (deploys) or reject. Self-approval is always blocked. */
    @Transactional
    public Map<String, Object> decideApproval(
            ModelingAccessControl.Identity identity, Long id,
            boolean approve, JsonNode body) {
        GovApprovalEntity row = requireApproval(identity, id);
        requireAppPermission(identity, row.getWorkspaceKey(),
                row.getAppKey(), GovernanceConstants.APPROVE);
        if (!GovernanceConstants.PENDING.equals(row.getStatus())) {
            throw new DesignException(GovernanceConstants.ERR_CONFLICT,
                    409, "Request " + requestKey(row) + " is already "
                    + row.getStatus());
        }
        if (row.getRequester().equals(identity.effectiveUser())) {
            audit.record(identity.effectiveTenant(),
                    AuditDefaults.GOVERNANCE, "approval.self-denied",
                    identity.effectiveUser(), "app", row.getAppKey(),
                    AuditDefaults.DENY, "request=" + requestKey(row));
            throw new DesignException(
                    GovernanceConstants.ERR_SELF_APPROVAL, 403,
                    "Requester cannot approve or reject their own "
                    + "deployment request");
        }
        String reason = textOrNull(body, "reason");
        if (!approve && reason == null) {
            throw invalid("Reject requires a reason");
        }
        row.setDecidedBy(identity.effectiveUser());
        row.setDecisionReason(reason);
        row.setDecidedAt(Instant.now());
        if (!approve) {
            row.setStatus(GovernanceConstants.REJECTED);
            approvals.save(row);
            audit.record(identity.effectiveTenant(),
                    AuditDefaults.GOVERNANCE, "approval.reject",
                    identity.effectiveUser(), "app", row.getAppKey(),
                    AuditDefaults.SUCCESS,
                    "request=" + requestKey(row) + " reason=" + reason);
            return approvalView(row, true);
        }
        row.setStatus(GovernanceConstants.APPROVED);
        approvals.save(row);
        audit.record(identity.effectiveTenant(),
                AuditDefaults.GOVERNANCE, "approval.approve",
                identity.effectiveUser(), "app", row.getAppKey(),
                AuditDefaults.SUCCESS, "request=" + requestKey(row)
                        + (reason == null ? "" : " reason=" + reason));
        try {
            Map<String, Object> result = packages.deploy(
                    identity.effectiveTenant(), row.getAppKey(),
                    row.getWorkspaceKey(), identity.effectiveUser());
            Object version = result.get("version");
            row.setPackageVersion(version instanceof Number n
                    ? n.intValue() : null);
            row.setStatus(GovernanceConstants.DEPLOYED);
            approvals.save(row);
            audit.record(identity.effectiveTenant(),
                    AuditDefaults.GOVERNANCE, "approval.deployed",
                    identity.effectiveUser(), "app", row.getAppKey(),
                    AuditDefaults.SUCCESS, "request=" + requestKey(row)
                            + " packageVersion=" + row.getPackageVersion());
        } catch (RuntimeException e) {
            row.setStatus(GovernanceConstants.FAILED);
            row.setDecisionReason((reason == null ? "" : reason + " ")
                    + "deploy failed: " + e.getMessage());
            approvals.save(row);
            audit.record(identity.effectiveTenant(),
                    AuditDefaults.GOVERNANCE, "approval.deploy-failed",
                    identity.effectiveUser(), "app", row.getAppKey(),
                    AuditDefaults.FAILURE, "request=" + requestKey(row)
                            + " " + e.getMessage());
        }
        return approvalView(row, true);
    }

    private GovApprovalEntity requireApproval(
            ModelingAccessControl.Identity identity, Long id) {
        return approvals.findFirstByTenantIdAndId(
                        identity.effectiveTenant(), id)
                .orElseThrow(() -> new DesignException(
                        GovernanceConstants.ERR_NOT_FOUND, 404,
                        "Approval request not found"));
    }

    static String requestKey(GovApprovalEntity row) {
        return "APR-" + row.getId();
    }

    private Map<String, Object> approvalView(GovApprovalEntity r,
                                             boolean withDiff) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("id", r.getId());
        view.put("requestKey", requestKey(r));
        view.put("appKey", r.getAppKey());
        view.put("workspaceKey", r.getWorkspaceKey());
        view.put("requester", r.getRequester());
        view.put("status", r.getStatus());
        view.put("reason", r.getReason());
        view.put("decidedBy", r.getDecidedBy());
        view.put("decisionReason", r.getDecisionReason());
        view.put("packageVersion", r.getPackageVersion());
        view.put("createdAt", String.valueOf(r.getCreatedAt()));
        view.put("decidedAt", r.getDecidedAt() == null ? null
                : r.getDecidedAt().toString());
        if (withDiff && r.getDiffJson() != null) {
            view.put("diff", mapper.convertValue(
                    readJson(r.getDiffJson()), List.class));
        }
        return view;
    }

    // --- custom roles ---

    public Map<String, Object> listRoles(
            ModelingAccessControl.Identity identity, String workspaceKey,
            String appKey) {
        requireAppPermission(identity, workspaceKey, appKey,
                GovernanceConstants.VIEW);
        String tenant = identity.effectiveTenant();
        String workspace = packages.appWorkspace(tenant, appKey,
                workspaceKey);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("roles", roles
                .findByTenantIdAndWorkspaceKeyAndAppKeyOrderByRoleKeyAsc(
                        tenant, workspace, appKey).stream()
                .map(this::roleView).toList());
        result.put("assignments", assignments
                .findByTenantIdAndWorkspaceKeyAndAppKey(tenant, workspace,
                        appKey).stream().map(this::assignmentView).toList());
        result.put("myPermissions", new ArrayList<>(
                appPermissions(identity, workspaceKey, appKey)));
        result.put("allPermissions", GovernanceConstants.PERMISSIONS);
        return result;
    }

    @Transactional
    public Map<String, Object> saveRole(
            ModelingAccessControl.Identity identity, String workspaceKey,
            String appKey, JsonNode body) {
        requireAppPermission(identity, workspaceKey, appKey,
                GovernanceConstants.ADMIN);
        String tenant = identity.effectiveTenant();
        String workspace = packages.appWorkspace(tenant, appKey,
                workspaceKey);
        String roleKey = textOrNull(body, "key");
        if (roleKey == null || !roleKey.matches("[A-Za-z0-9_-]+")) {
            throw invalid("Role key is required ([A-Za-z0-9_-]+)");
        }
        List<String> permissions = new ArrayList<>();
        if (body != null && body.path("permissions").isArray()) {
            body.path("permissions").forEach(p -> {
                String value = p.asText();
                if (!GovernanceConstants.PERMISSIONS.contains(value)) {
                    throw invalid("Unknown permission '" + value
                            + "'; known: "
                            + GovernanceConstants.PERMISSIONS);
                }
                permissions.add(value);
            });
        }
        if (permissions.isEmpty()) {
            throw invalid("Role needs at least one permission");
        }
        GovRoleEntity row = roles
                .findFirstByTenantIdAndWorkspaceKeyAndAppKeyAndRoleKey(
                        tenant, workspace, appKey, roleKey)
                .orElseGet(GovRoleEntity::new);
        row.setTenantId(tenant);
        row.setWorkspaceKey(workspace);
        row.setAppKey(appKey);
        row.setRoleKey(roleKey);
        String name = textOrNull(body, "name");
        row.setName(name == null ? roleKey : name);
        row.setPermissions(String.join(",", permissions));
        if (row.getCreatedAt() == null) {
            row.setCreatedAt(Instant.now());
        }
        roles.save(row);
        audit.record(tenant, AuditDefaults.GOVERNANCE, "role.save",
                identity.effectiveUser(), "app", appKey,
                AuditDefaults.SUCCESS, "role=" + roleKey
                        + " permissions=" + row.getPermissions());
        return roleView(row);
    }

    @Transactional
    public Map<String, Object> assignRole(
            ModelingAccessControl.Identity identity, String workspaceKey,
            String appKey, JsonNode body) {
        requireAppPermission(identity, workspaceKey, appKey,
                GovernanceConstants.ADMIN);
        String tenant = identity.effectiveTenant();
        String workspace = packages.appWorkspace(tenant, appKey,
                workspaceKey);
        String roleKey = textOrNull(body, "roleKey");
        String subjectType = textOrNull(body, "subjectType");
        String subjectKey = textOrNull(body, "subjectKey");
        if (roleKey == null || roles
                .findFirstByTenantIdAndWorkspaceKeyAndAppKeyAndRoleKey(
                        tenant, workspace, appKey, roleKey).isEmpty()) {
            throw new DesignException(
                    GovernanceConstants.ERR_NOT_FOUND, 404,
                    "Role '" + roleKey + "' not found in app '" + appKey
                    + "'");
        }
        if (!"user".equals(subjectType) && !"group".equals(subjectType)
                || subjectKey == null) {
            throw invalid("subjectType must be user|group and "
                    + "subjectKey is required");
        }
        // Bootstrap: the first assignment would otherwise lock the
        // creator out of app admin; grant them an appAdmin role.
        if (assignments.findByTenantIdAndWorkspaceKeyAndAppKey(tenant,
                workspace, appKey).isEmpty()
                && !identity.isAdmin() && !identity.isDevMode()) {
            GovRoleEntity admin = roles
                    .findFirstByTenantIdAndWorkspaceKeyAndAppKeyAndRoleKey(
                            tenant, workspace, appKey, "appAdmin")
                    .orElseGet(GovRoleEntity::new);
            admin.setTenantId(tenant);
            admin.setWorkspaceKey(workspace);
            admin.setAppKey(appKey);
            admin.setRoleKey("appAdmin");
            admin.setName("App Admin");
            admin.setPermissions(String.join(",",
                    GovernanceConstants.PERMISSIONS));
            if (admin.getCreatedAt() == null) {
                admin.setCreatedAt(Instant.now());
            }
            roles.save(admin);
            GovAssignmentEntity mine = new GovAssignmentEntity();
            mine.setTenantId(tenant);
            mine.setWorkspaceKey(workspace);
            mine.setAppKey(appKey);
            mine.setRoleKey("appAdmin");
            mine.setSubjectType("user");
            mine.setSubjectKey(identity.effectiveUser());
            mine.setCreatedAt(Instant.now());
            assignments.save(mine);
        }
        boolean exists = assignments
                .findByTenantIdAndWorkspaceKeyAndAppKey(tenant, workspace,
                        appKey).stream()
                .anyMatch(a -> a.getRoleKey().equals(roleKey)
                        && a.getSubjectType().equals(subjectType)
                        && a.getSubjectKey().equals(subjectKey));
        if (!exists) {
            GovAssignmentEntity row = new GovAssignmentEntity();
            row.setTenantId(tenant);
            row.setWorkspaceKey(workspace);
            row.setAppKey(appKey);
            row.setRoleKey(roleKey);
            row.setSubjectType(subjectType);
            row.setSubjectKey(subjectKey);
            row.setCreatedAt(Instant.now());
            assignments.save(row);
            audit.record(tenant, AuditDefaults.GOVERNANCE,
                    "role.assign", identity.effectiveUser(), "app",
                    appKey, AuditDefaults.SUCCESS, "role=" + roleKey
                            + " subject=" + subjectType + ":"
                            + subjectKey);
        }
        return listRoles(identity, workspaceKey, appKey);
    }

    @Transactional
    public Map<String, Object> deleteRole(
            ModelingAccessControl.Identity identity, String workspaceKey,
            String appKey, String roleKey) {
        requireAppPermission(identity, workspaceKey, appKey,
                GovernanceConstants.ADMIN);
        String tenant = identity.effectiveTenant();
        String workspace = packages.appWorkspace(tenant, appKey,
                workspaceKey);
        roles.findFirstByTenantIdAndWorkspaceKeyAndAppKeyAndRoleKey(
                tenant, workspace, appKey, roleKey)
                .ifPresent(roles::delete);
        assignments.findByTenantIdAndWorkspaceKeyAndAppKey(tenant,
                        workspace, appKey).stream()
                .filter(a -> a.getRoleKey().equals(roleKey))
                .forEach(assignments::delete);
        audit.record(tenant, AuditDefaults.GOVERNANCE, "role.delete",
                identity.effectiveUser(), "app", appKey,
                AuditDefaults.SUCCESS, "role=" + roleKey);
        return listRoles(identity, workspaceKey, appKey);
    }

    private Map<String, Object> roleView(GovRoleEntity r) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("key", r.getRoleKey());
        view.put("name", r.getName());
        view.put("permissions", splitCsv(r.getPermissions()));
        return view;
    }

    private Map<String, Object> assignmentView(GovAssignmentEntity a) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("roleKey", a.getRoleKey());
        view.put("subjectType", a.getSubjectType());
        view.put("subjectKey", a.getSubjectKey());
        return view;
    }

    // --- helpers ---

    static List<String> splitCsv(String csv) {
        if (csv == null || csv.isBlank()) {
            return List.of();
        }
        return List.of(csv.split(","));
    }

    static String textOrNull(JsonNode body, String field) {
        if (body == null || !body.hasNonNull(field)
                || !body.get(field).isString()) {
            return null;
        }
        String value = body.get(field).asText().trim();
        return value.isEmpty() ? null : value;
    }

    static DesignException invalid(String message) {
        return new DesignException(GovernanceConstants.ERR_INVALID, 400,
                message);
    }

    JsonNode readJson(String json) {
        try {
            return json == null ? mapper.createObjectNode()
                    : mapper.readTree(json);
        } catch (Exception e) {
            return mapper.createObjectNode();
        }
    }

    String writeJson(JsonNode node) {
        try {
            return mapper.writeValueAsString(node);
        } catch (Exception e) {
            throw invalid("Snapshot cannot be stored: " + e.getMessage());
        }
    }

    static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest
                    .getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            return String.valueOf(value.hashCode());
        }
    }
}
