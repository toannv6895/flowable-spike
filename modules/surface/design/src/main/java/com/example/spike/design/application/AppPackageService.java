package com.example.spike.design.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

import com.example.spike.action.api.ActionDefinitions;
import com.example.spike.dashboard.api.DashboardComponentDefinitions;
import com.example.spike.decisionservice.api.DecisionDefinitions;
import com.example.spike.design.api.VersionedModelDeployContribution;
import com.example.spike.notification.api.NotificationDefinitions;
import com.example.spike.content.api.ContentDefinitions;
import com.example.spike.query.api.QueryDefinitions;
import com.example.spike.search.api.VariableExtractorDefinitions;
import com.example.spike.content.api.ContentTemplates;
import com.example.spike.datadictionary.api.DataDictionaryService;
import com.example.spike.datadictionary.api.DataDictionaryDefinition;
import com.example.spike.dataobject.api.DataObjectDefinitionService;
import com.example.spike.dataobject.api.DataObjectDefinition;
import com.example.spike.design.domain.DesignDefaults;
import com.example.spike.design.api.DesignException;
import com.example.spike.design.domain.ErrorCodes;
import com.example.spike.design.api.ModelTypes;
import com.example.spike.design.infrastructure.persistence.DesignAppEntity;
import com.example.spike.design.infrastructure.persistence.DesignAppRepository;
import com.example.spike.design.infrastructure.persistence.DesignModelEntity;
import com.example.spike.design.infrastructure.persistence.DesignModelRepository;
import com.example.spike.design.infrastructure.persistence.DesignPackageEntity;
import com.example.spike.design.infrastructure.persistence.DesignPackageRepository;
import com.example.spike.design.infrastructure.persistence.DesignWorkspaceEntity;
import com.example.spike.design.infrastructure.persistence.DesignWorkspaceRepository;
import com.example.spike.eventregistry.api.ChannelDefinitions;
import com.example.spike.design.api.AppPackages;
import com.example.spike.design.api.WorkspaceAppConfigPort;
import com.example.spike.eventregistry.api.EventDefinitions;
import com.example.spike.form.api.FormDefinitions;
import com.example.spike.masterdata.api.MasterDataService;
import com.example.spike.masterdata.api.MasterDataCollection;
import com.example.spike.masterdata.api.MasterDataDefaults;
import com.example.spike.bpmn.api.BpmnDeployment;
import com.example.spike.cmmn.api.CmmnDeployment;
import com.example.spike.dmn.api.DmnDeployment;
import com.example.spike.engineshared.api.EngineDefinition;
import com.example.spike.engineshared.api.EngineDefinitionReader;
import com.example.spike.engineshared.api.EngineDefinitionWriter;
import com.example.spike.page.api.PageDefinitions;
import com.example.spike.serviceregistry.api.ServiceDefinitionService;
import com.example.spike.report.api.ReportAclEntry;
import com.example.spike.report.api.ReportDefinitionPort;
import com.example.spike.serviceregistry.api.ServiceDefinition;
import com.example.spike.sla.api.SlaDefinitions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Service;
import com.example.spike.audit.api.AuditTrail;

/**
 * App package deploy/rollback, atomic by compensation: packages every
 * model registered for an app in the design registry (bpmn/cmmn/dmn/
 * form/page/service/dataDictionary/dataObject/masterData/sla/event/
 * channel) and deploys them in dependency order in two phases.
 * Phase 1 snapshots every model's current definition; if any snapshot
 * fails, NOTHING is deployed (other entries {@code SKIPPED}) and the
 * package is stored {@code FAILED} — the previous package stays
 * effective. Phase 2 deploys sequentially; on the first failure the
 * already-attempted models are compensated in reverse order by
 * redeploying their snapshots from the latest {@code DEPLOYED}
 * baseline package. Package status is then {@code ROLLED_BACK} when
 * every attempted model was restored, or {@code FAILED} when some
 * model could not be restored (no baseline snapshot — e.g. first-ever
 * deploy — or compensation itself failed; per-model
 * {@code compensation} in the manifest says which). There is no
 * {@code PARTIAL} state anymore. Rollback redeploys an earlier
 * package version's snapshots through the same atomic path, stored
 * as a new package version so history stays monotonic. Deploys of one
 * app are serialized on a per-app lock so package versions cannot
 * race. Everything is tenant-scoped: another tenant's app/package
 * reads as 404.
 *
 * <p>Honest limit: compensation is redeploy-of-previous-snapshot, not
 * a cross-engine transaction — a model with no baseline snapshot
 * cannot be un-deployed, which is exactly the {@code FAILED} case
 * above, stated in the manifest rather than hidden.
 */
@Service
public class AppPackageService implements AppPackages {

    public static final String STATUS_DEPLOYED = "DEPLOYED";
    public static final String STATUS_ROLLED_BACK = "ROLLED_BACK";
    public static final String STATUS_FAILED = "FAILED";
    public static final String STATUS_UNDEPLOYED = "UNDEPLOYED";
    public static final String MODEL_DEPLOYED = "DEPLOYED";
    public static final String MODEL_FAILED = "FAILED";
    public static final String MODEL_SKIPPED = "SKIPPED";
    public static final String MODEL_UNDEPLOYED = "UNDEPLOYED";
    public static final String COMPENSATION_ROLLED_BACK = "ROLLED_BACK";
    public static final String COMPENSATION_FAILED = "FAILED";
    public static final String COMPENSATION_NO_PREVIOUS =
            "NO_PREVIOUS_SNAPSHOT";

    /** Per tenant+workspace+app deploy serialization. */
    private static final ConcurrentHashMap<String, Object> APP_LOCKS =
            new ConcurrentHashMap<>();

    /** Dependency-first deploy order across model types. */
    private static final List<String> DEPLOY_ORDER = List.of(
            ModelTypes.DATA_DICTIONARY, ModelTypes.DATA_OBJECT,
            ModelTypes.MASTER_DATA, ModelTypes.SERVICE,
            // Đợt 2: notification before the sla/bpmn/cmmn that
            // reference it; dashboardComponent before form/page;
            // decisionService after dmn, before bpmn/cmmn.
            ModelTypes.NOTIFICATION, ModelTypes.SLA,
            ModelTypes.EVENT, ModelTypes.CHANNEL,
            // Đợt 1: security/sequence before the bpmn/cmmn that
            // reference them; query/action before the form/page that
            // reference them.
            ModelTypes.SECURITY, ModelTypes.SEQUENCE,
            ModelTypes.QUERY, ModelTypes.ACTION,
            ModelTypes.DASHBOARD_COMPONENT, ModelTypes.FORM,
            ModelTypes.DOCUMENT, ModelTypes.TEMPLATE, ModelTypes.PAGE,
            ModelTypes.REPORT,
            ModelTypes.DMN, ModelTypes.DECISION_SERVICE, ModelTypes.BPMN,
            ModelTypes.CMMN,
            // Variable extractor after bpmn/cmmn (PLAN-20261227 D9):
            // its scope keys reference those definitions. Deploys go
            // through the search.api port with the per-model reindex
            // suppressed; execute() flushes one batched scoped
            // reindex per extractor at the end.
            ModelTypes.VARIABLE_EXTRACTOR,
            // Đợt 3: businessApi/test last (they reference
            // bpmn/cmmn/action and the tested models); user with them
            // (nothing deploys against it at package time).
            ModelTypes.USER, ModelTypes.BUSINESS_API, ModelTypes.TEST);

    private final DesignAppRepository apps;
    private final DesignModelRepository models;
    private final DesignPackageRepository packages;
    private final DesignWorkspaceRepository workspaces;
    private final EngineDefinitionReader modelingDefinitions;
    private final EngineDefinitionWriter modelingDefinitionWriter;
    private final BpmnDeployment bpmnRuntime;
    private final CmmnDeployment cmmnRuntime;
    private final DmnDeployment dmnRuntime;
    private final FormDefinitions formDefinitions;
    private final PageDefinitions pageDefinitions;
    private final ServiceDefinitionService serviceDefinitions;
    private final DataDictionaryService dataDictionaries;
    private final DataObjectDefinitionService dataObjects;
    private final MasterDataService masterData;
    private final SlaDefinitions slaDefinitions;
    private final EventDefinitions eventDefinitions;
    private final ChannelDefinitions channelDefinitions;
    private final WorkspaceAppConfigPort workspaceAppConfigs;
    private final ContentDefinitions contentDefinitions;
    private final ContentTemplates templateDefinitions;
    private final ActionDefinitions actionDefinitions;
    private final VariableExtractorDefinitions variableExtractors;
    private final QueryDefinitions queryDefinitions;
    private final SecurityPolicyService securityPolicies;
    private final SequenceService sequenceDefinitions;
    private final DashboardComponentDefinitions dashboardComponents;
    private final NotificationDefinitions notifications;
    private final DecisionDefinitions decisionServices;
    private final Map<String, VersionedModelDeployContribution>
            versionedModels;
    private final ObjectMapper objectMapper = new ObjectMapper();
    // R5: audit is a required dependency (constructor injection like
    // every other collaborator). Optional setter injection failed
    // open: a missing bean silently skipped deploy/rollback audit.
    private final AuditTrail audit;

    public AppPackageService(DesignAppRepository apps,
                             DesignModelRepository models,
                             DesignPackageRepository packages,
                             DesignWorkspaceRepository workspaces,
                             EngineDefinitionReader modelingDefinitions,
                             EngineDefinitionWriter modelingDefinitionWriter,
                             BpmnDeployment bpmnRuntime,
                             CmmnDeployment cmmnRuntime,
                             DmnDeployment dmnRuntime,
                             FormDefinitions formDefinitions,
                             PageDefinitions pageDefinitions,
                             ServiceDefinitionService serviceDefinitions,
                             DataDictionaryService dataDictionaries,
                             DataObjectDefinitionService dataObjects,
                             MasterDataService masterData,
                             SlaDefinitions slaDefinitions,
                             EventDefinitions eventDefinitions,
                             ChannelDefinitions channelDefinitions,
                             WorkspaceAppConfigPort workspaceAppConfigs,
                             ContentDefinitions contentDefinitions,
                             ContentTemplates templateDefinitions,
                             ActionDefinitions actionDefinitions,
                             VariableExtractorDefinitions
                                     variableExtractors,
                             QueryDefinitions queryDefinitions,
                             SecurityPolicyService securityPolicies,
                             SequenceService sequenceDefinitions,
                             DashboardComponentDefinitions dashboardComponents,
                             NotificationDefinitions notifications,
                             DecisionDefinitions decisionServices,
                             List<VersionedModelDeployContribution>
                                     versionedContributions,
                             com.example.spike.audit.api.AuditTrail audit) {
        this.apps = apps;
        this.models = models;
        this.packages = packages;
        this.workspaces = workspaces;
        this.modelingDefinitions = modelingDefinitions;
        this.modelingDefinitionWriter = modelingDefinitionWriter;
        this.bpmnRuntime = bpmnRuntime;
        this.cmmnRuntime = cmmnRuntime;
        this.dmnRuntime = dmnRuntime;
        this.formDefinitions = formDefinitions;
        this.pageDefinitions = pageDefinitions;
        this.serviceDefinitions = serviceDefinitions;
        this.dataDictionaries = dataDictionaries;
        this.dataObjects = dataObjects;
        this.masterData = masterData;
        this.slaDefinitions = slaDefinitions;
        this.eventDefinitions = eventDefinitions;
        this.channelDefinitions = channelDefinitions;
        this.workspaceAppConfigs = workspaceAppConfigs;
        this.contentDefinitions = contentDefinitions;
        this.templateDefinitions = templateDefinitions;
        this.actionDefinitions = actionDefinitions;
        this.variableExtractors = variableExtractors;
        this.queryDefinitions = queryDefinitions;
        this.securityPolicies = securityPolicies;
        this.sequenceDefinitions = sequenceDefinitions;
        this.dashboardComponents = dashboardComponents;
        this.notifications = notifications;
        this.decisionServices = decisionServices;
        // Hard type set (step 6b B2): missing/duplicated deploy
        // contribution fails startup; DEPLOY_ORDER stays the order.
        Map<String, VersionedModelDeployContribution> byType =
                new java.util.LinkedHashMap<>();
        for (VersionedModelDeployContribution contribution
                : versionedContributions) {
            if (byType.putIfAbsent(contribution.type(), contribution)
                    != null) {
                throw new IllegalStateException(
                        "Duplicate versioned-model deploy contribution"
                                + " for type " + contribution.type());
            }
        }
        if (!byType.keySet().equals(java.util.Set.of(ModelTypes.USER,
                ModelTypes.BUSINESS_API, ModelTypes.TEST))) {
            throw new IllegalStateException(
                    "Versioned-model deploy contributions must be"
                            + " exactly user/businessApi/test, got "
                            + byType.keySet());
        }
        this.versionedModels = byType;
        this.audit = audit;
    }

    private org.springframework.beans.factory.ObjectProvider<
            ReportDefinitionPort> reportDefinitions;

    @org.springframework.beans.factory.annotation.Autowired(
            required = false)
    void setReportDefinitions(
            org.springframework.beans.factory.ObjectProvider<
                    ReportDefinitionPort>
                    reportDefinitions) {
        this.reportDefinitions = reportDefinitions;
    }

    private ReportDefinitionPort reportService() {
        var service = reportDefinitions == null ? null
                : reportDefinitions.getIfAvailable();
        if (service == null) {
            throw new DesignException(ErrorCodes.INVALID, 400,
                    "Report designer chưa sẵn sàng");
        }
        return service;
    }

    /**
     * R3: audit a deploy/rollback attempt rejected before a package
     * version could be stored (guard 409/422/404 in this service, or
     * a controller-side gate such as reader 403 / approval / step-up
     * whose owner calls this seam). Stored FAILED/ROLLED_BACK
     * packages are audited once in storePackage instead.
     */
    public void auditRejectedAttempt(String tenantId, String appKey,
                                     String action, String actor,
                                     String reason) {
        audit.record(tenant(tenantId),
                com.example.spike.audit.api.AuditDefaults.CONFIG,
                "app-package." + action.toLowerCase(), actor,
                "appPackage", appKey,
                com.example.spike.audit.api.AuditDefaults.FAILURE,
                "rejected: " + reason);
    }

    private RuntimeException rejected(String tenant, String appKey,
                                      String action, String actor,
                                      RuntimeException failure) {
        try {
            auditRejectedAttempt(tenant, appKey, action, actor,
                    failure.getMessage());
        } catch (RuntimeException auditFailure) {
            failure.addSuppressed(auditFailure);
        }
        return failure;
    }

    /** Deploys the app's current models as a new package version. */
    public Map<String, Object> deploy(String tenantId, String appKey,
                                      String workspaceKey, String actor) {
        try {
            return deployInternal(tenantId, appKey, workspaceKey, actor);
        } catch (RuntimeException e) {
            throw rejected(tenant(tenantId), appKey, "DEPLOY", actor, e);
        }
    }

    private Map<String, Object> deployInternal(String tenantId,
                                               String appKey,
                                               String workspaceKey,
                                               String actor) {
        String tenant = tenant(tenantId);
        DesignAppEntity app = requireApp(tenant, appKey, workspaceKey);
        synchronized (lockFor(tenant, app)) {
            List<DesignModelEntity> appModels = latestAppModels(tenant, app);
            if (appModels.isEmpty()) {
                throw new DesignException(ErrorCodes.PACKAGE_EMPTY, 422,
                        "App '" + appKey + "' in workspace '"
                                + app.getWorkspaceKey()
                                + "' has no models to deploy");
            }
            // Phase 1: snapshot everything before deploying anything.
            List<Prepared> prepared = new ArrayList<>();
            for (DesignModelEntity model : appModels) {
                ObjectNode entry = baseEntry(model.getModelType(),
                        model.getModelKey(), refKey(model),
                        model.getVersion());
                JsonNode snapshot = null;
                try {
                    Snapshot taken = snapshotCurrent(tenant,
                            model.getModelType(), refKey(model));
                    snapshot = taken.content();
                    entry.set("snapshot", snapshot);
                    if (taken.definitionVersion() != null) {
                        entry.put("definitionVersion",
                                taken.definitionVersion());
                    }
                } catch (RuntimeException e) {
                    markFailed(entry, e);
                }
                prepared.add(new Prepared(entry, model.getModelType(),
                        refKey(model), snapshot));
            }
            Map<String, Object> workspaceAppSnapshot = workspaceAppConfigs.snapshot(tenant, appKey);
            JsonNode workspaceApp = workspaceAppSnapshot == null ? null
                    : objectMapper.valueToTree(workspaceAppSnapshot);
            // GF-6 idempotency [own-decision, ADR-0005]: deploying
            // content identical to the latest DEPLOYED package is a
            // replay, not a new version — parallel/retried deploys
            // of the same content return that version with
            // idempotent=true and store/audit nothing new. The
            // check runs inside the per-app lock, so concurrent
            // callers serialize onto the first deploy's version.
            boolean snapshotFailed = prepared.stream()
                    .anyMatch(p -> p.snapshot() == null);
            if (!snapshotFailed) {
                var latest = packages
                        .findFirstByTenantIdAndWorkspaceKeyAndAppKeyOrderByVersionDesc(
                                tenant, app.getWorkspaceKey(), appKey);
                if (latest.isPresent()
                        && STATUS_DEPLOYED.equals(latest.get().getStatus())
                        && contentHash(preparedEntries(prepared),
                                workspaceApp)
                                .equals(contentHashOf(latest.get()))) {
                    Map<String, Object> replay = view(latest.get());
                    replay.put("idempotent", true);
                    return replay;
                }
            }
            return execute(tenant, app, "DEPLOY", null, prepared, actor, workspaceApp);
        }
    }

    // --- governance seams (revision diff / approval / git) ---

    /** One app model reference for governance snapshots. */

    /** Latest models of an app (404 when the app is not in tenant). */
    public List<ModelRef> appModelRefs(String tenantId, String appKey,
                                       String workspaceKey) {
        String tenant = tenant(tenantId);
        DesignAppEntity app = requireApp(tenant, appKey, workspaceKey);
        return latestAppModels(tenant, app).stream()
                .map(m -> new ModelRef(m.getModelType(), m.getModelKey(),
                        refKey(m), m.getName(), m.getVersion(),
                        m.getWorkspaceKey(), m.getAppKey()))
                .toList();
    }

    /** Workspace of an app in tenant (404 otherwise). */
    public String appWorkspace(String tenantId, String appKey,
                               String workspaceKey) {
        return requireApp(tenant(tenantId), appKey, workspaceKey)
                .getWorkspaceKey();
    }

    @Override
    public List<AppRef> listAppRefs() {
        Map<String, DesignAppEntity> latest = new LinkedHashMap<>();
        for (DesignAppEntity app : apps.findAll()) {
            String key = app.getTenantId() + "|" + app.getAppKey();
            latest.merge(key, app, (a, b) ->
                    a.getVersion() >= b.getVersion() ? a : b);
        }
        return latest.values().stream()
                .map(app -> new AppRef(app.getTenantId(),
                        app.getWorkspaceKey(), app.getAppKey()))
                .toList();
    }

    /** Current owning-module snapshot of one model, any of 24 types. */
    public JsonNode snapshotModel(String tenantId, String type,
                                  String refKey) {
        return snapshotCurrent(tenant(tenantId), type, refKey).content();
    }

    /** Deploys one snapshot back through its owning module. */
    public Integer deployModelSnapshot(String tenantId, String type,
                                       String refKey, JsonNode snapshot,
                                       String actor) {
        String tenant = tenant(tenantId);
        try {
            return deploySnapshotContent(tenant, type, refKey,
                    snapshot.deepCopy(), actor, false)
                    .deployedVersion();
        } finally {
            // Single-model restore of an extractor suppressed its
            // reindex like a package deploy; flush it here.
            variableExtractors.flushPendingReindex(tenant);
        }
    }

    /** Snapshots in the latest DEPLOYED package, keyed type/refKey. */
    public Map<String, JsonNode> deployedSnapshots(String tenantId,
                                                   String appKey,
                                                   String workspaceKey) {
        String tenant = tenant(tenantId);
        DesignAppEntity app = requireApp(tenant, appKey, workspaceKey);
        return baseline(tenant, app).snapshots();
    }

    /**
     * Rolls back to an earlier package version's snapshots (the
     * previous version when {@code targetVersion} is null), stored as
     * a new package version with {@code sourceVersion} set.
     */
    public Map<String, Object> rollback(String tenantId, String appKey,
                                        String workspaceKey, Integer targetVersion,
                                        String actor) {
        try {
            return rollbackInternal(tenantId, appKey, workspaceKey,
                    targetVersion, actor);
        } catch (RuntimeException e) {
            throw rejected(tenant(tenantId), appKey, "ROLLBACK", actor, e);
        }
    }

    private Map<String, Object> rollbackInternal(String tenantId,
                                                 String appKey,
                                                 String workspaceKey,
                                                 Integer targetVersion,
                                                 String actor) {
        String tenant = tenant(tenantId);
        DesignAppEntity app = requireApp(tenant, appKey, workspaceKey);
        synchronized (lockFor(tenant, app)) {
        List<DesignPackageEntity> history = packages
                .findByTenantIdAndWorkspaceKeyAndAppKeyOrderByVersionDesc(
                        tenant, app.getWorkspaceKey(), appKey);
        if (history.isEmpty()) {
            throw new DesignException(ErrorCodes.PACKAGE_NOT_DEPLOYED, 404,
                    "App '" + appKey + "' has no deployed package to roll back");
        }
        int latest = history.get(0).getVersion();
        // Only a DEPLOYED package was ever the runtime truth: rolling
        // back to a FAILED/ROLLED_BACK version would deploy content
        // that never passed a deploy (wave-5 AP-3).
        // R1/R2 consistent oracle: the current DEPLOYED version is a
        // valid target only when a later FAILED/ROLLED_BACK attempt
        // sits on top of it (restoring the last truth after a failed
        // deploy is a real effect). When it is also the latest
        // package, rollback to it is a no-op: explicit and default
        // both reject 409 instead of storing a duplicate version.
        // Otherwise the default target is the DEPLOYED version
        // before the current DEPLOYED one.
        List<DesignPackageEntity> deployed = history.stream()
                .filter(e -> STATUS_DEPLOYED.equals(e.getStatus()))
                .toList();
        boolean latestIsDeployed = STATUS_DEPLOYED.equals(
                history.get(0).getStatus());
        DesignPackageEntity source;
        if (targetVersion == null) {
            if (deployed.isEmpty()
                    || (latestIsDeployed && deployed.size() < 2)) {
                throw new DesignException(
                        ErrorCodes.PACKAGE_NO_PREVIOUS, 409,
                        "App '" + appKey + "' has no previous deployed "
                                + "package version to roll back to (latest "
                                + "is " + latest + ")");
            }
            // R2B: latest FAILED/ROLLED_BACK on top -> restore the
            // newest DEPLOYED truth, however many DEPLOYED precede
            // it; previous DEPLOYED only when latest is DEPLOYED.
            source = !latestIsDeployed ? deployed.get(0)
                    : deployed.get(1);
        } else {
            source = history.stream()
                    .filter(e -> e.getVersion() == targetVersion)
                    .findFirst()
                    .orElseThrow(() -> new DesignException(
                            ErrorCodes.PACKAGE_NO_PREVIOUS, 409,
                            "App '" + appKey + "' has no package version "
                                    + targetVersion + " to roll back to "
                                    + "(latest is " + latest + ")"));
            if (!STATUS_DEPLOYED.equals(source.getStatus())) {
                throw new DesignException(
                        ErrorCodes.PACKAGE_NO_PREVIOUS, 409,
                        "App '" + appKey + "' package version "
                                + targetVersion + " is " + source.getStatus()
                                + ", not DEPLOYED; only a deployed package "
                                + "version can be rolled back to");
            }
            if (targetVersion == latest) {
                // R1: already the runtime truth; storing a duplicate
                // version + SUCCESS audit would report an effect
                // that never happened.
                throw new DesignException(
                        ErrorCodes.PACKAGE_NO_PREVIOUS, 409,
                        "App '" + appKey + "' package version "
                                + targetVersion + " is already the "
                                + "current deployed version; nothing to "
                                + "roll back");
            }
        }
        int target = source.getVersion();
        JsonNode manifest = readManifest(source);
        {
            List<Prepared> prepared = new ArrayList<>();
            for (JsonNode sourceEntry : manifest.path("models")) {
                String type = sourceEntry.path("type").asText();
                String key = sourceEntry.path("key").asText();
                String refKey = sourceEntry.path("refKey").asText(key);
                ObjectNode entry = baseEntry(type, key, refKey,
                        sourceEntry.path("registryVersion").asInt(0));
                JsonNode snapshot = sourceEntry.get("snapshot");
                if (snapshot == null || snapshot.isNull()) {
                    entry.put("status", MODEL_FAILED);
                    entry.put("error", "No snapshot in the source package "
                            + "version (the model failed to snapshot then); "
                            + "nothing to redeploy");
                    prepared.add(new Prepared(entry, type, refKey, null));
                    continue;
                }
                JsonNode copy = snapshot.deepCopy();
                entry.set("snapshot", copy);
                if (sourceEntry.hasNonNull("definitionVersion")) {
                    entry.put("definitionVersion",
                            sourceEntry.get("definitionVersion").asInt());
                }
                prepared.add(new Prepared(entry, type, refKey, copy));
            }
            JsonNode workspaceApp = manifest.get("workspaceApp");
            return execute(tenant, app, "ROLLBACK", target, prepared, actor,
                    workspaceApp == null || workspaceApp.isNull() ? null : workspaceApp.deepCopy());
        }
        }
    }

    // --- zip export / import (DES-04) and undeploy (EVT-05) ---

    /** A downloadable app-package archive. */
    public record ExportedArchive(String fileName, byte[] content) {
    }

    /**
     * Where an import will land, handed to the caller's permission
     * gate after archive validation and before any mutation.
     */
    public record ImportTarget(String workspaceKey, String appKey,
                               boolean appExists) {
    }

    /**
     * Exports the app as a zip archive: current model snapshots, or
     * the snapshots of one DEPLOYED package version when
     * {@code version} is given. Fail-closed: a model that cannot be
     * snapshotted fails the whole export (no partial zip). Tenant and
     * optimistic-lock tokens are stripped from snapshots; the archive
     * carries no tenant identity and imports into the caller's tenant.
     */
    public ExportedArchive exportArchive(String tenantId, String appKey,
                                         String workspaceKey,
                                         Integer version, String actor) {
        try {
            return exportInternal(tenant(tenantId), appKey, workspaceKey,
                    version, actor);
        } catch (RuntimeException e) {
            throw rejected(tenant(tenantId), appKey, "EXPORT", actor, e);
        }
    }

    private ExportedArchive exportInternal(String tenant, String appKey,
                                           String workspaceKey,
                                           Integer version, String actor) {
        DesignAppEntity app = requireApp(tenant, appKey, workspaceKey);
        List<AppPackageArchive.ArchiveModel> archiveModels =
                new ArrayList<>();
        JsonNode workspaceApp;
        Integer packageVersion;
        if (version != null) {
            DesignPackageEntity pkg = packages
                    .findByTenantIdAndWorkspaceKeyAndAppKeyAndVersion(
                            tenant, app.getWorkspaceKey(), appKey, version)
                    .orElseThrow(() -> new DesignException(
                            ErrorCodes.PACKAGE_NOT_DEPLOYED, 404,
                            "App '" + appKey + "' has no package version "
                                    + version));
            if (!STATUS_DEPLOYED.equals(pkg.getStatus())) {
                throw new DesignException(ErrorCodes.CONFLICT, 409,
                        "App '" + appKey + "' package version " + version
                                + " is " + pkg.getStatus()
                                + ", not DEPLOYED; only a deployed package"
                                + " version can be exported");
            }
            JsonNode manifest = readManifest(pkg);
            for (JsonNode entry : manifest.path("models")) {
                JsonNode snapshot = entry.get("snapshot");
                if (snapshot == null || snapshot.isNull()) {
                    throw new DesignException(
                            ErrorCodes.PACKAGE_ARCHIVE_INVALID, 422,
                            "Package version " + version + " has no "
                                    + "snapshot for model "
                                    + entry.path("type").asText() + "/"
                                    + entry.path("key").asText()
                                    + "; export aborted");
                }
                String type = entry.path("type").asText();
                String key = entry.path("key").asText();
                archiveModels.add(new AppPackageArchive.ArchiveModel(
                        type, key, entry.path("refKey").asText(key),
                        registryName(tenant, type, key),
                        registryDescription(tenant, type, key),
                        entry.path("registryVersion").asInt(0),
                        entry.hasNonNull("definitionVersion")
                                ? entry.get("definitionVersion").asInt()
                                : null,
                        sanitizedSnapshot(snapshot, null)));
            }
            JsonNode stored = manifest.get("workspaceApp");
            workspaceApp = stored == null || stored.isNull() ? null
                    : sanitizedSnapshot(stored, null);
            packageVersion = version;
        } else {
            List<DesignModelEntity> appModels =
                    latestAppModels(tenant, app);
            if (appModels.isEmpty()) {
                throw new DesignException(ErrorCodes.PACKAGE_EMPTY, 422,
                        "App '" + appKey + "' in workspace '"
                                + app.getWorkspaceKey()
                                + "' has no models to export");
            }
            for (DesignModelEntity model : appModels) {
                Snapshot taken;
                try {
                    taken = snapshotCurrent(tenant, model.getModelType(),
                            refKey(model));
                } catch (RuntimeException e) {
                    throw new DesignException(
                            ErrorCodes.PACKAGE_ARCHIVE_INVALID, 422,
                            "Model " + model.getModelType() + "/"
                                    + model.getModelKey()
                                    + " cannot be exported: "
                                    + e.getMessage()
                                    + "; export aborted, no partial "
                                    + "archive");
                }
                archiveModels.add(new AppPackageArchive.ArchiveModel(
                        model.getModelType(), model.getModelKey(),
                        refKey(model), model.getName(),
                        model.getDescription(), model.getVersion(),
                        taken.definitionVersion(),
                        sanitizedSnapshot(taken.content(), null)));
            }
            Map<String, Object> config =
                    workspaceAppConfigs.snapshot(tenant, appKey);
            workspaceApp = config == null ? null : sanitizedSnapshot(
                    objectMapper.valueToTree(config), null);
            packageVersion = baseline(tenant, app).version();
        }
        ObjectNode manifest = objectMapper.createObjectNode();
        manifest.put("format", AppPackageArchive.FORMAT);
        manifest.put("formatVersion", AppPackageArchive.FORMAT_VERSION);
        manifest.put("appKey", app.getAppKey());
        manifest.put("appName", app.getName());
        if (app.getDescription() != null) {
            manifest.put("appDescription", app.getDescription());
        }
        manifest.put("workspaceKey", app.getWorkspaceKey());
        manifest.put("workspaceName", workspaces
                .findFirstByTenantIdAndWorkspaceKeyOrderByVersionDesc(
                        tenant, app.getWorkspaceKey())
                .map(DesignWorkspaceEntity::getName)
                .orElse(app.getWorkspaceKey()));
        if (packageVersion != null) {
            manifest.put("packageVersion", packageVersion);
        }
        manifest.put("exportedAt", Instant.now().toString());
        manifest.put("exportedBy", actor);
        byte[] content = AppPackageArchive.encode(manifest,
                archiveModels, workspaceApp);
        audit.record(tenant,
                com.example.spike.audit.api.AuditDefaults.CONFIG,
                "app-package.export", actor, "appPackage", appKey,
                com.example.spike.audit.api.AuditDefaults.SUCCESS,
                "workspace=" + app.getWorkspaceKey()
                        + " packageVersion=" + packageVersion
                        + " models=" + archiveModels.size()
                        + " bytes=" + content.length);
        String fileName = appKey + "-"
                + (packageVersion != null ? "v" + packageVersion
                        : "current")
                + ".zip";
        return new ExportedArchive(fileName, content);
    }

    /**
     * Imports an app-package archive into the caller's tenant.
     * Validation (archive shape, quotas, checksums, key resolution,
     * conflicts) completes before anything mutates; the caller's
     * permission {@code gate} then runs with the resolved target,
     * still before any mutation. Definitions deploy through the same
     * two-phase atomic path as package deploy (compensation from the
     * previous DEPLOYED baseline on failure) and the result is stored
     * as a new package version with action IMPORT, so status /
     * rollback / undeploy / export-by-version stay coherent.
     *
     * <p>Overwrite is never implicit: when the app already exists in
     * the target workspace, {@code overwrite} must be true, otherwise
     * 409. A model that currently belongs to another app/workspace is
     * a 409 conflict (import never steals or moves models silently),
     * as is a model locked by another user. Snapshot tenant identity
     * is rewritten to the caller's tenant: several owning modules
     * deploy by the tenant inside the definition, so trusting the
     * archive's tenant would write across tenants.
     */
    public Map<String, Object> importArchive(
            String tenantId, byte[] zipBytes, String workspaceOverride,
            boolean overwrite, String actor,
            java.util.function.Consumer<ImportTarget> gate) {
        String tenant = tenant(tenantId);
        String[] appKeyHolder = { "(unparsed)" };
        try {
            AppPackageArchive.Archive archive =
                    AppPackageArchive.decode(zipBytes);
            appKeyHolder[0] = archive.appKey();
            return importInternal(tenant, archive, workspaceOverride,
                    overwrite, actor, gate);
        } catch (RuntimeException e) {
            throw rejected(tenant, appKeyHolder[0], "IMPORT", actor, e);
        }
    }

    private Map<String, Object> importInternal(
            String tenant, AppPackageArchive.Archive archive,
            String workspaceOverride, boolean overwrite, String actor,
            java.util.function.Consumer<ImportTarget> gate) {
        String targetWorkspace = workspaceOverride != null
                && !workspaceOverride.isBlank() ? workspaceOverride.trim()
                        : archive.workspaceKey();
        if (!targetWorkspace.matches(DesignDefaults.KEY_PATTERN)) {
            throw new DesignException(ErrorCodes.INVALID, 400,
                    "workspaceKey must match "
                            + DesignDefaults.KEY_PATTERN);
        }
        synchronized (lockFor(tenant, targetWorkspace,
                archive.appKey())) {
            var existingApp = apps
                    .findFirstByTenantIdAndAppKeyOrderByVersionDesc(tenant,
                            archive.appKey());
            if (existingApp.isPresent()
                    && !existingApp.get().getWorkspaceKey()
                            .equals(targetWorkspace)) {
                throw new DesignException(
                        ErrorCodes.PACKAGE_ARCHIVE_CONFLICT, 409,
                        "App '" + archive.appKey()
                                + "' already exists in workspace '"
                                + existingApp.get().getWorkspaceKey()
                                + "'; import into workspace '"
                                + targetWorkspace
                                + "' would move it. Import into its "
                                + "current workspace instead");
            }
            if (existingApp.isPresent() && !overwrite) {
                throw new DesignException(
                        ErrorCodes.PACKAGE_ARCHIVE_CONFLICT, 409,
                        "App '" + archive.appKey()
                                + "' already exists in workspace '"
                                + targetWorkspace
                                + "'; re-send with overwrite=true to "
                                + "replace its models with the archive");
            }
            // Conflict precheck over the whole graph, before mutation.
            Map<String, DesignModelEntity> previousModels =
                    new LinkedHashMap<>();
            for (AppPackageArchive.ArchiveModel model
                    : archive.models()) {
                models.findFirstByTenantIdAndModelTypeAndModelKeyOrderByVersionDesc(
                        tenant, model.type(), model.key())
                        .ifPresent(previous -> {
                            if (!archive.appKey()
                                    .equals(previous.getAppKey())
                                    || !targetWorkspace.equals(
                                            previous.getWorkspaceKey())) {
                                throw new DesignException(
                                        ErrorCodes.PACKAGE_ARCHIVE_CONFLICT,
                                        409,
                                        "Model " + model.id()
                                                + " already belongs to app '"
                                                + previous.getAppKey()
                                                + "' in workspace '"
                                                + previous.getWorkspaceKey()
                                                + "'; import will not move "
                                                + "it into app '"
                                                + archive.appKey() + "'");
                            }
                            String holder = previous.getLockedBy();
                            if (holder != null
                                    && !holder.equals(actor)) {
                                throw new DesignException(
                                        ErrorCodes.CONFLICT, 409,
                                        "Model " + model.id()
                                                + " is locked by "
                                                + holder);
                            }
                            previousModels.put(model.id(), previous);
                        });
            }
            if (gate != null) {
                gate.accept(new ImportTarget(targetWorkspace,
                        archive.appKey(), existingApp.isPresent()));
            }
            Instant now = Instant.now();
            if (workspaces
                    .findFirstByTenantIdAndWorkspaceKeyOrderByVersionDesc(
                            tenant, targetWorkspace).isEmpty()) {
                workspaces.save(new DesignWorkspaceEntity(tenant,
                        targetWorkspace,
                        targetWorkspace.equals(archive.workspaceKey())
                                ? archive.workspaceName()
                                : targetWorkspace,
                        null, 1, now));
            }
            DesignAppEntity app = apps.save(new DesignAppEntity(tenant,
                    targetWorkspace, archive.appKey(), archive.appName(),
                    archive.appDescription(),
                    existingApp.map(e -> e.getVersion() + 1).orElse(1),
                    now));
            List<AppPackageArchive.ArchiveModel> ordered =
                    new ArrayList<>(archive.models());
            ordered.sort(Comparator
                    .comparingInt((AppPackageArchive.ArchiveModel m) -> {
                        int index = DEPLOY_ORDER.indexOf(m.type());
                        return index < 0 ? DEPLOY_ORDER.size() : index;
                    })
                    .thenComparing(AppPackageArchive.ArchiveModel::key));
            List<Prepared> prepared = new ArrayList<>();
            for (AppPackageArchive.ArchiveModel model : ordered) {
                DesignModelEntity previous =
                        previousModels.get(model.id());
                int registryVersion = previous == null ? 1
                        : previous.getVersion() + 1;
                ObjectNode entry = baseEntry(model.type(), model.key(),
                        model.refKey(), registryVersion);
                JsonNode snapshot = sanitizedSnapshot(model.snapshot(),
                        tenant);
                entry.set("snapshot", snapshot);
                if (model.definitionVersion() != null) {
                    entry.put("definitionVersion",
                            model.definitionVersion());
                }
                prepared.add(new Prepared(entry, model.type(),
                        model.refKey(), snapshot));
            }
            // Registry rows land before deploy, at the versions the
            // manifest records: form/page/modeling deploy auto-
            // registers unknown models into the default app
            // (ensureModel), which would otherwise collide with the
            // imported row and orphan the model outside this app.
            // If the deploy phase then fails, the package is stored
            // FAILED/ROLLED_BACK and the catalog keeps the imported
            // models for fix-and-redeploy, exactly like a manual
            // create followed by a failed deploy.
            for (AppPackageArchive.ArchiveModel model : ordered) {
                DesignModelEntity previous =
                        previousModels.get(model.id());
                DesignModelEntity row = new DesignModelEntity(tenant,
                        targetWorkspace, archive.appKey(),
                        model.type(), model.key(), model.name(),
                        model.description(), model.refKey(),
                        registryContent(model),
                        previous == null ? 1
                                : previous.getVersion() + 1,
                        Instant.now());
                if (previous != null) {
                    row.setStarred(previous.isStarred());
                    row.setLockedBy(previous.getLockedBy());
                }
                row.setUpdatedBy(actor);
                models.save(row);
            }
            JsonNode workspaceApp = archive.workspaceApp() == null ? null
                    : sanitizedSnapshot(archive.workspaceApp(), tenant);
            return execute(tenant, app, "IMPORT",
                    archive.packageVersion(), prepared, actor,
                    workspaceApp);
        }
    }

    /**
     * Undeploys the app package (EVT-05). Semantics [own-decision]:
     * the Workspace App mounting is removed so the app leaves Work,
     * and a new package version with status UNDEPLOYED is stored
     * (sourceVersion = the DEPLOYED version withdrawn), audited once
     * as SUCCESS. Engine definitions are deliberately NOT deleted:
     * running instances keep resolving them, and other apps may share
     * the same models; undeploy withdraws this app's package, it does
     * not cascade-delete definitions. Rollback after undeploy
     * redeploys the withdrawn version; deploy after undeploy starts
     * from the same baseline compensation as before.
     *
     * <p>Idempotent: undeploying an already-UNDEPLOYED app returns
     * the existing UNDEPLOYED version with {@code idempotent=true},
     * storing nothing and auditing nothing new. An app that was never
     * deployed (or only ever failed) is a 409, not a silent success.
     */
    public Map<String, Object> undeploy(String tenantId, String appKey,
                                        String workspaceKey,
                                        String actor) {
        try {
            return undeployInternal(tenant(tenantId), appKey,
                    workspaceKey, actor);
        } catch (RuntimeException e) {
            throw rejected(tenant(tenantId), appKey, "UNDEPLOY", actor,
                    e);
        }
    }

    private Map<String, Object> undeployInternal(String tenant,
                                                 String appKey,
                                                 String workspaceKey,
                                                 String actor) {
        DesignAppEntity app = requireApp(tenant, appKey, workspaceKey);
        synchronized (lockFor(tenant, app)) {
            List<DesignPackageEntity> history = packages
                    .findByTenantIdAndWorkspaceKeyAndAppKeyOrderByVersionDesc(
                            tenant, app.getWorkspaceKey(), appKey);
            if (!history.isEmpty()
                    && STATUS_UNDEPLOYED.equals(
                            history.get(0).getStatus())) {
                Map<String, Object> view = view(history.get(0));
                view.put("idempotent", true);
                return view;
            }
            DesignPackageEntity deployed = history.stream()
                    .filter(e -> STATUS_DEPLOYED.equals(e.getStatus()))
                    .findFirst()
                    .orElseThrow(() -> new DesignException(
                            ErrorCodes.PACKAGE_NOT_DEPLOYED, 409,
                            "App '" + appKey
                                    + "' has no deployed package to "
                                    + "undeploy"));
            JsonNode manifest = readManifest(deployed);
            ArrayNode entries = objectMapper.createArrayNode();
            for (JsonNode sourceEntry : manifest.path("models")) {
                ObjectNode entry = baseEntry(
                        sourceEntry.path("type").asText(),
                        sourceEntry.path("key").asText(),
                        sourceEntry.path("refKey").asText(),
                        sourceEntry.path("registryVersion").asInt(0));
                JsonNode snapshot = sourceEntry.get("snapshot");
                if (snapshot != null && !snapshot.isNull()) {
                    entry.set("snapshot", snapshot.deepCopy());
                }
                if (sourceEntry.hasNonNull("definitionVersion")) {
                    entry.put("definitionVersion",
                            sourceEntry.get("definitionVersion").asInt());
                }
                entry.put("status", MODEL_UNDEPLOYED);
                entries.add(entry);
            }
            // Remove the Work mounting first (retry-safe: removing an
            // absent mounting is a no-op), then store the UNDEPLOYED
            // version. The reverse order could report UNDEPLOYED
            // while the app still mounts in Work.
            workspaceAppConfigs.restoreSnapshot(tenant, appKey, null);
            return storePackage(tenant, app, "UNDEPLOY",
                    deployed.getVersion(), entries, STATUS_UNDEPLOYED,
                    "Package v" + deployed.getVersion()
                            + " undeployed: Workspace App mounting "
                            + "removed; engine definitions retained for "
                            + "running instances",
                    deployed.getVersion(), actor, null);
        }
    }

    /**
     * Snapshot copy safe to leave/enter the tenant: tenant identity
     * and optimistic-lock tokens never travel in an archive. On
     * import ({@code importTenant} non-null) the tenant is rewritten
     * to the caller's, because service/dataDictionary/dataObject/
     * masterData deploy by the tenant inside the definition.
     */
    private JsonNode sanitizedSnapshot(JsonNode snapshot,
                                       String importTenant) {
        JsonNode copy = snapshot.deepCopy();
        if (copy.isObject()) {
            ObjectNode object = (ObjectNode) copy;
            object.remove("expectedVersion");
            if (importTenant != null) {
                object.put("tenantId", importTenant);
            } else {
                object.remove("tenantId");
            }
        }
        return copy;
    }

    private String registryName(String tenant, String type, String key) {
        return models
                .findFirstByTenantIdAndModelTypeAndModelKeyOrderByVersionDesc(
                        tenant, type, key)
                .map(DesignModelEntity::getName).orElse(key);
    }

    private String registryDescription(String tenant, String type,
                                       String key) {
        return models
                .findFirstByTenantIdAndModelTypeAndModelKeyOrderByVersionDesc(
                        tenant, type, key)
                .map(DesignModelEntity::getDescription).orElse(null);
    }

    /** Inline registry content for modeling types (their XML). */
    private String registryContent(
            AppPackageArchive.ArchiveModel model) {
        if (ModelTypes.BPMN.equals(model.type())
                || ModelTypes.CMMN.equals(model.type())
                || ModelTypes.DMN.equals(model.type())) {
            JsonNode xml = model.snapshot().get("xml");
            return xml != null && xml.isString() ? xml.asText() : null;
        }
        return null;
    }

    /** One model ready for phase 2; snapshot null = phase 1 failed. */
    private record Prepared(ObjectNode entry, String type, String refKey,
                            JsonNode snapshot) {
    }

    /**
     * Phase 2 + compensation (see class javadoc). Caller holds the
     * per-app lock.
     */
    private Map<String, Object> execute(String tenant, DesignAppEntity app,
                                        String action, Integer sourceVersion,
                                        List<Prepared> prepared,
                                        String actor, JsonNode workspaceApp) {
        try {
            return executeInternal(tenant, app, action, sourceVersion,
                    prepared, actor, workspaceApp);
        } finally {
            // B9: extractor deploys above suppressed their per-model
            // reindex (scrub already ran synchronously per model);
            // schedule the batched scoped reindex once, whatever the
            // outcome (deploy, rollback, compensation, abort), still
            // before the package response returns.
            variableExtractors.flushPendingReindex(tenant);
        }
    }

    private Map<String, Object> executeInternal(
            String tenant, DesignAppEntity app, String action,
            Integer sourceVersion, List<Prepared> prepared,
            String actor, JsonNode workspaceApp) {
        Baseline baseline = baseline(tenant, app);
        ArrayNode entries = objectMapper.createArrayNode();
        prepared.forEach(p -> entries.add(p.entry()));

        boolean snapshotFailed = prepared.stream()
                .anyMatch(p -> p.snapshot() == null);
        if (snapshotFailed) {
            for (Prepared p : prepared) {
                if (p.snapshot() != null) {
                    p.entry().put("status", MODEL_SKIPPED);
                    p.entry().put("error", "Not deployed: package aborted "
                            + "in the snapshot phase, nothing was deployed");
                }
            }
            return storePackage(tenant, app, action, sourceVersion, entries,
                    STATUS_FAILED,
                    "Snapshot phase failed; no model was deployed"
                            + baselineNote(baseline),
                    baseline.version(), actor, workspaceApp);
        }

        List<Prepared> attempted = new ArrayList<>();
        Prepared failed = null;
        for (Prepared p : prepared) {
            attempted.add(p);
            try {
                markDeployed(p.entry(), deploySnapshotContent(tenant,
                        p.type(), p.refKey(), p.snapshot(), actor,
                        "DEPLOY".equals(action)));
            } catch (RuntimeException e) {
                markFailed(p.entry(), e);
                failed = p;
                break;
            }
        }
        if (failed == null) {
            // Models deployed: apply the package's Workspace App mounting
            // (deploy = current config snapshot, rollback = source
            // package snapshot; null removes the mounting).
            try {
                workspaceAppConfigs.restoreSnapshot(tenant, app.getAppKey(), workspaceApp);
            } catch (RuntimeException e) {
                boolean allRestored = compensate(tenant, attempted,
                        baseline, actor);
                return storePackage(tenant, app, action, sourceVersion,
                        entries,
                        allRestored ? STATUS_ROLLED_BACK : STATUS_FAILED,
                        "Workspace App config restore failed: "
                                + e.getMessage()
                                + (allRestored
                                        ? "; attempted models were restored "
                                                + "from baseline package v"
                                                + baseline.version()
                                        : "; not every attempted model "
                                                + "could be restored"
                                                + baselineNote(baseline)),
                        baseline.version(), actor, workspaceApp);
            }
            return storePackage(tenant, app, action, sourceVersion, entries,
                    STATUS_DEPLOYED, null, baseline.version(), actor, workspaceApp);
        }
        for (Prepared p : prepared) {
            if (!attempted.contains(p)) {
                p.entry().put("status", MODEL_SKIPPED);
                p.entry().put("error", "Not deployed: package aborted "
                        + "after '" + failed.refKey() + "' failed");
            }
        }
        boolean allRestored = compensate(tenant, attempted, baseline, actor);
        String status = allRestored ? STATUS_ROLLED_BACK : STATUS_FAILED;
        String message = allRestored
                ? "Deploy of '" + failed.refKey() + "' failed; attempted "
                        + "models were restored from baseline package v"
                        + baseline.version()
                : "Deploy of '" + failed.refKey() + "' failed and not "
                        + "every attempted model could be restored"
                        + baselineNote(baseline)
                        + "; see per-model compensation";
        return storePackage(tenant, app, action, sourceVersion, entries,
                status, message, baseline.version(), actor, workspaceApp);
    }

    /**
     * Redeploys baseline snapshots for attempted models, reverse order.
     * True when every attempted model was restored.
     */
    private boolean compensate(String tenant, List<Prepared> attempted,
                               Baseline baseline, String actor) {
        boolean allRestored = true;
        for (int i = attempted.size() - 1; i >= 0; i--) {
            Prepared p = attempted.get(i);
            JsonNode previous = baseline.snapshots()
                    .get(p.type() + "/" + p.refKey());
            if (previous == null) {
                p.entry().put("compensation", COMPENSATION_NO_PREVIOUS);
                allRestored = false;
                continue;
            }
            try {
                DeployOutcome outcome = deploySnapshotContent(tenant,
                        p.type(), p.refKey(), previous.deepCopy(), actor,
                        false);
                p.entry().put("compensation", COMPENSATION_ROLLED_BACK);
                if (outcome.deployedVersion() != null) {
                    p.entry().put("compensatedVersion",
                            outcome.deployedVersion());
                }
            } catch (RuntimeException e) {
                p.entry().put("compensation", COMPENSATION_FAILED);
                p.entry().put("compensationError",
                        String.valueOf(e.getMessage()));
                allRestored = false;
            }
        }
        return allRestored;
    }

    private record Baseline(Integer version,
                            Map<String, JsonNode> snapshots) {
    }

    /** Latest DEPLOYED package's snapshots: the compensation baseline. */
    private Baseline baseline(String tenant, DesignAppEntity app) {
        for (DesignPackageEntity candidate : packages
                .findByTenantIdAndWorkspaceKeyAndAppKeyOrderByVersionDesc(
                        tenant, app.getWorkspaceKey(), app.getAppKey())) {
            if (!STATUS_DEPLOYED.equals(candidate.getStatus())) {
                continue;
            }
            Map<String, JsonNode> snapshots = new LinkedHashMap<>();
            for (JsonNode entry : readManifest(candidate).path("models")) {
                JsonNode snapshot = entry.get("snapshot");
                if (snapshot != null && !snapshot.isNull()) {
                    snapshots.put(entry.path("type").asText() + "/"
                            + entry.path("refKey").asText(), snapshot);
                }
            }
            return new Baseline(candidate.getVersion(), snapshots);
        }
        return new Baseline(null, Map.of());
    }

    private String baselineNote(Baseline baseline) {
        return baseline.version() == null
                ? " (no previous DEPLOYED package to restore from)"
                : "; baseline package v" + baseline.version()
                        + " remains the last DEPLOYED version";
    }

    private Object lockFor(String tenant, DesignAppEntity app) {
        return lockFor(tenant, app.getWorkspaceKey(), app.getAppKey());
    }

    private Object lockFor(String tenant, String workspaceKey,
                           String appKey) {
        return APP_LOCKS.computeIfAbsent(
                tenant + "/" + workspaceKey + "/" + appKey,
                key -> new Object());
    }

    /**
     * Latest package status/manifest (snapshots stripped). An app
     * whose package was never deployed is a normal state, not an
     * error: 200 with {@code status=NOT_DEPLOYED} and a null
     * packageVersion, so the UI can say "not deployed yet" instead of
     * swallowing a 404 into an ambiguous dash.
     */
    public Map<String, Object> status(String tenantId, String appKey,
                                      String workspaceKey) {
        String tenant = tenant(tenantId);
        DesignAppEntity app = requireApp(tenant, appKey, workspaceKey);
        return packages.findFirstByTenantIdAndWorkspaceKeyAndAppKeyOrderByVersionDesc(
                        tenant, app.getWorkspaceKey(), appKey)
                .map(this::view)
                .orElseGet(() -> {
                    Map<String, Object> notDeployed =
                            new LinkedHashMap<>();
                    notDeployed.put("appKey", appKey);
                    notDeployed.put("workspaceKey",
                            app.getWorkspaceKey());
                    notDeployed.put("status", "NOT_DEPLOYED");
                    notDeployed.put("packageVersion", null);
                    return notDeployed;
                });
    }

    /** All package versions, newest first (snapshots stripped). */
    public List<Map<String, Object>> versions(String tenantId, String appKey,
                                              String workspaceKey) {
        String tenant = tenant(tenantId);
        DesignAppEntity app = requireApp(tenant, appKey, workspaceKey);
        return packages.findByTenantIdAndWorkspaceKeyAndAppKeyOrderByVersionDesc(
                        tenant, app.getWorkspaceKey(), appKey)
                .stream().map(this::view).toList();
    }

    // --- per-model deploy ---

    private record Snapshot(JsonNode content, Integer definitionVersion) {
    }

    private record DeployOutcome(Integer deployedVersion, String deploymentId) {
    }

    /** Current definition of one model, as a JSON snapshot + its version. */
    /**
     * Definition của service/dictionary/object/master-data mang
     * tenantId trong thân; snapshot gói không có (hoặc của tenant
     * nguồn) nên phải đóng dấu tenant đích, tránh deploy vào
     * tenant mặc định và snapshot đọc lại không thấy.
     */
    private JsonNode withTenant(JsonNode snapshot, String tenant) {
        JsonNode copy = snapshot.deepCopy();
        if (copy instanceof ObjectNode object) {
            object.put("tenantId", tenant);
        }
        return copy;
    }

    private Snapshot snapshotCurrent(String tenant, String type, String refKey) {
        return switch (type) {
            case ModelTypes.BPMN, ModelTypes.CMMN, ModelTypes.DMN -> {
                EngineDefinition definition = modelingDefinitions
                        .getRequired(tenant, type, refKey);
                ObjectNode snapshot = objectMapper.createObjectNode();
                snapshot.put("name", definition.name());
                snapshot.set("content", definition.content());
                snapshot.put("xml", definition.xml());
                yield new Snapshot(snapshot, definition.version());
            }
            case ModelTypes.FORM -> {
                JsonNode node = formDefinitions.getRequired(tenant, refKey, null);
                yield new Snapshot(node, versionOf(node));
            }
            case ModelTypes.PAGE -> {
                JsonNode node = pageDefinitions.getRequired(tenant, refKey, null);
                yield new Snapshot(node, versionOf(node));
            }
            case ModelTypes.DOCUMENT -> new Snapshot(
                    contentDefinitions.modelSnapshot(tenant, refKey),
                    contentDefinitions.modelVersion(tenant, refKey));
            case ModelTypes.TEMPLATE -> new Snapshot(
                    templateDefinitions.modelSnapshot(tenant, refKey),
                    templateDefinitions.modelVersion(tenant, refKey));
            case ModelTypes.ACTION -> new Snapshot(
                    actionDefinitions.modelSnapshot(tenant, refKey),
                    actionDefinitions.modelVersion(tenant, refKey));
            case ModelTypes.VARIABLE_EXTRACTOR -> new Snapshot(
                    variableExtractors.modelSnapshot(tenant, refKey),
                    variableExtractors.modelVersion(tenant, refKey));
            case ModelTypes.QUERY -> new Snapshot(
                    queryDefinitions.modelSnapshot(tenant, refKey),
                    queryDefinitions.modelVersion(tenant, refKey));
            case ModelTypes.SECURITY -> new Snapshot(
                    securityPolicies.modelSnapshot(tenant, refKey),
                    securityPolicies.modelVersion(tenant, refKey));
            // Sequence snapshot is the definition only; the counter
            // is runtime state and never rolls back (see manifest
            // note in storePackage).
            case ModelTypes.SEQUENCE -> new Snapshot(
                    sequenceDefinitions.modelSnapshot(tenant, refKey),
                    sequenceDefinitions.modelVersion(tenant, refKey));
            case ModelTypes.DASHBOARD_COMPONENT -> new Snapshot(
                    dashboardComponents.modelSnapshot(tenant, refKey),
                    dashboardComponents.modelVersion(tenant, refKey));
            case ModelTypes.NOTIFICATION -> new Snapshot(
                    notifications.modelSnapshot(tenant, refKey),
                    notifications.modelVersion(tenant, refKey));
            case ModelTypes.DECISION_SERVICE -> {
                // modelSnapshot embeds expectedVersion from the same
                // row it copied (R4): definitionVersion is that
                // token, not a second read an edit could race.
                JsonNode node = decisionServices.modelSnapshot(tenant,
                        refKey);
                yield new Snapshot(node,
                        node.path("expectedVersion").asInt());
            }
            case ModelTypes.USER -> new Snapshot(
                    versionedModels.get(ModelTypes.USER)
                            .modelSnapshot(tenant, refKey),
                    versionedModels.get(ModelTypes.USER)
                            .modelVersion(tenant, refKey));
            case ModelTypes.BUSINESS_API -> new Snapshot(
                    versionedModels.get(ModelTypes.BUSINESS_API)
                            .modelSnapshot(tenant, refKey),
                    versionedModels.get(ModelTypes.BUSINESS_API)
                            .modelVersion(tenant, refKey));
            case ModelTypes.TEST -> new Snapshot(
                    versionedModels.get(ModelTypes.TEST)
                            .modelSnapshot(tenant, refKey),
                    versionedModels.get(ModelTypes.TEST)
                            .modelVersion(tenant, refKey));
            case ModelTypes.SERVICE -> {
                ServiceDefinition definition =
                        serviceDefinitions.getRequired(tenant, refKey);
                yield new Snapshot(objectMapper.valueToTree(definition),
                        definition.version());
            }
            case ModelTypes.DATA_DICTIONARY -> {
                DataDictionaryDefinition definition =
                        dataDictionaries.getRequired(tenant, refKey);
                yield new Snapshot(objectMapper.valueToTree(definition),
                        definition.version());
            }
            case ModelTypes.DATA_OBJECT -> {
                DataObjectDefinition definition =
                        dataObjects.getRequired(tenant, refKey);
                yield new Snapshot(objectMapper.valueToTree(definition),
                        definition.version());
            }
            case ModelTypes.MASTER_DATA -> {
                MasterDataCollection collection =
                        masterData.getRequired(tenant, refKey);
                yield new Snapshot(objectMapper.valueToTree(collection),
                        collection.version());
            }
            case ModelTypes.SLA -> {
                var definition = slaDefinitions.snapshot(tenant, refKey);
                yield new Snapshot(definition.content(),
                        definition.version());
            }
            case ModelTypes.EVENT -> {
                var definition =
                        eventDefinitions.snapshot(tenant, refKey);
                yield new Snapshot(definition.content(),
                        definition.version());
            }
            case ModelTypes.CHANNEL -> {
                var definition =
                        channelDefinitions.snapshot(tenant, refKey);
                yield new Snapshot(definition.content(),
                        definition.version());
            }
            case ModelTypes.REPORT -> {
                var published = reportService().versions(tenant,
                        "app-package",
                        java.util.Set.of("admin"), refKey).stream()
                        .filter(v -> "published".equals(v.status()))
                        .findFirst()
                        .orElseThrow(() -> new DesignException(
                                ErrorCodes.INVALID, 404,
                                "Report chưa publish: " + refKey));
                yield new Snapshot(
                        objectMapper.valueToTree(
                                published.definition()),
                        published.version());
            }
            default -> throw new DesignException(ErrorCodes.INVALID, 400,
                    "Unknown model type '" + type + "'");
        };
    }

    /**
     * Deploys one snapshot through its owning module service.
     * {@code respectSnapshotVersion} is true only for the DEPLOY
     * phase-2 redeploy of a phase-1 snapshot: a decisionService
     * edited/deleted between snapshot and deploy then conflicts
     * instead of being silently overwritten/resurrected (R4,
     * section 7.5). Rollback/compensate/governance restore is an
     * explicit operator action and strips the token.
     */
    private DeployOutcome deploySnapshotContent(String tenant, String type,
                                                String refKey, JsonNode snapshot,
                                                String actor,
                                                boolean respectSnapshotVersion) {
        return switch (type) {
            case ModelTypes.BPMN, ModelTypes.CMMN, ModelTypes.DMN -> {
                // Save the snapshot as a new modeling version first when it
                // differs from the current latest, so rollback really
                // redeploys the snapshot instead of the newest edit.
                EngineDefinition current = null;
                try {
                    current = modelingDefinitions.getRequired(tenant, type, refKey);
                } catch (RuntimeException ignored) {
                    // Missing current definition: save below recreates it.
                }
                String xml = snapshot.path("xml").isString()
                        ? snapshot.path("xml").asText() : null;
                JsonNode content = snapshot.get("content");
                if (current == null || !java.util.Objects.equals(current.xml(), xml)
                        || !java.util.Objects.equals(
                                String.valueOf(current.content()),
                                String.valueOf(content))) {
                    modelingDefinitionWriter.save(tenant, type, refKey,
                            snapshot.path("name").asText(refKey), content, xml);
                }
                yield switch (type) {
                    case ModelTypes.BPMN -> {
                        var result = bpmnRuntime.deploy(tenant, refKey);
                        yield new DeployOutcome(result.version(),
                                result.deploymentId());
                    }
                    case ModelTypes.CMMN -> {
                        var result = cmmnRuntime.deploy(tenant, refKey);
                        yield new DeployOutcome(result.version(),
                                result.deploymentId());
                    }
                    default -> {
                        var result = dmnRuntime.deploy(tenant, refKey);
                        yield new DeployOutcome(result.version(),
                                result.deploymentId());
                    }
                };
            }
            case ModelTypes.FORM -> new DeployOutcome(versionOf(
                    formDefinitions.deployForKeyInternal(tenant, refKey,
                            snapshot.deepCopy(), actor)), null);
            case ModelTypes.PAGE -> new DeployOutcome(versionOf(
                    pageDefinitions.deployForKeyInternal(tenant, refKey,
                            snapshot.deepCopy(), actor)), null);
            case ModelTypes.DOCUMENT -> new DeployOutcome(
                    contentDefinitions.deployModel(tenant, refKey,
                            snapshot.deepCopy()), null);
            case ModelTypes.TEMPLATE -> new DeployOutcome(
                    templateDefinitions.deployModel(tenant, refKey,
                            snapshot.deepCopy()), null);
            case ModelTypes.ACTION -> new DeployOutcome(
                    actionDefinitions.deployModel(tenant, refKey,
                            snapshot.deepCopy()), null);
            case ModelTypes.VARIABLE_EXTRACTOR -> new DeployOutcome(
                    variableExtractors.deployModel(tenant, refKey,
                            snapshot.deepCopy()), null);
            case ModelTypes.QUERY -> new DeployOutcome(
                    queryDefinitions.deployModel(tenant, refKey,
                            snapshot.deepCopy()), null);
            case ModelTypes.SECURITY -> new DeployOutcome(
                    securityPolicies.deployModel(tenant, refKey,
                            snapshot.deepCopy(), actor).version(), null);
            case ModelTypes.SEQUENCE -> new DeployOutcome(
                    sequenceDefinitions.deployModel(tenant, refKey,
                            snapshot.deepCopy()).version(), null);
            case ModelTypes.DASHBOARD_COMPONENT -> new DeployOutcome(
                    dashboardComponents.deployModel(tenant, refKey,
                            snapshot.deepCopy()), null);
            case ModelTypes.NOTIFICATION -> new DeployOutcome(
                    notifications.deployModel(tenant, refKey,
                            snapshot.deepCopy()), null);
            case ModelTypes.DECISION_SERVICE -> {
                JsonNode copy = snapshot.deepCopy();
                if (!respectSnapshotVersion && copy.isObject()) {
                    ((ObjectNode) copy)
                            .remove("expectedVersion");
                }
                yield new DeployOutcome(
                        decisionServices.deploySnapshot(tenant, refKey,
                                copy), null);
            }
            case ModelTypes.USER -> new DeployOutcome(
                    versionedModels.get(ModelTypes.USER)
                            .deployModel(tenant, refKey,
                                    snapshot.deepCopy()), null);
            case ModelTypes.BUSINESS_API -> new DeployOutcome(
                    versionedModels.get(ModelTypes.BUSINESS_API)
                            .deployModel(tenant, refKey,
                                    snapshot.deepCopy()), null);
            case ModelTypes.TEST -> new DeployOutcome(
                    versionedModels.get(ModelTypes.TEST)
                            .deployModel(tenant, refKey,
                                    snapshot.deepCopy()), null);
            case ModelTypes.SERVICE -> new DeployOutcome(serviceDefinitions
                    .deploy(objectMapper.convertValue(
                            withTenant(snapshot, tenant),
                            ServiceDefinition.class)).version(), null);
            case ModelTypes.DATA_DICTIONARY -> new DeployOutcome(dataDictionaries
                    .deploy(objectMapper.convertValue(
                            withTenant(snapshot, tenant),
                            DataDictionaryDefinition.class)).version(), null);
            case ModelTypes.DATA_OBJECT -> new DeployOutcome(dataObjects
                    .deploy(objectMapper.convertValue(
                            withTenant(snapshot, tenant),
                            DataObjectDefinition.class)).version(), null);
            case ModelTypes.MASTER_DATA -> new DeployOutcome(masterData
                    .importCollection(objectMapper.convertValue(
                                    withTenant(snapshot, tenant),
                                    MasterDataCollection.class),
                            MasterDataDefaults.IMPORT_REPLACE).version(), null);
            case ModelTypes.SLA -> new DeployOutcome(slaDefinitions
                    .deployDefinition(tenant, snapshot.deepCopy(), actor),
                    null);
            case ModelTypes.EVENT -> {
                var deployed = eventDefinitions.deploy(tenant, snapshot);
                yield new DeployOutcome(deployed.version(),
                        deployed.engineDeploymentId());
            }
            case ModelTypes.CHANNEL -> {
                var deployed =
                        channelDefinitions.deploy(tenant, snapshot);
                yield new DeployOutcome(deployed.version(),
                        deployed.engineDeploymentId());
            }
            case ModelTypes.REPORT -> {
                @SuppressWarnings("unchecked")
                java.util.Map<String, Object> definition =
                        objectMapper.convertValue(snapshot,
                                java.util.Map.class);
                var service = reportService();
                service.saveDraftVersion(tenant, actor,
                        java.util.Set.of("admin"), definition);
                int publishedVersion = service.publishVersion(tenant,
                        actor, java.util.Set.of("admin"), refKey);
                Object acl = definition.get("acl");
                if (acl instanceof java.util.List<?> entries) {
                    service.replaceAclEntries(tenant, actor,
                            java.util.Set.of("admin"), refKey,
                            objectMapper.convertValue(entries,
                                    objectMapper.getTypeFactory()
                                            .constructCollectionType(
                                                    java.util.List.class,
                                                    ReportAclEntry.class)));
                }
                yield new DeployOutcome(publishedVersion, null);
            }
            default -> throw new DesignException(ErrorCodes.INVALID, 400,
                    "Unknown model type '" + type + "'");
        };
    }

    // --- manifest / views ---

    private Map<String, Object> storePackage(String tenant,
                                             DesignAppEntity app,
                                             String action,
                                             Integer sourceVersion,
                                             ArrayNode entries,
                                             String status, String message,
                                             Integer baselineVersion,
                                             String actor, JsonNode workspaceApp) {
        int version = packages
                .findFirstByTenantIdAndWorkspaceKeyAndAppKeyOrderByVersionDesc(
                        tenant, app.getWorkspaceKey(), app.getAppKey())
                .map(e -> e.getVersion() + 1).orElse(1);
        ObjectNode manifest = objectMapper.createObjectNode();
        manifest.put("appKey", app.getAppKey());
        manifest.put("workspaceKey", app.getWorkspaceKey());
        manifest.put("tenantId", tenant);
        manifest.put("version", version);
        manifest.put("status", status);
        manifest.put("action", action);
        if (sourceVersion != null) {
            manifest.put("sourceVersion", sourceVersion);
        }
        if (baselineVersion != null) {
            manifest.put("baselineVersion", baselineVersion);
        }
        if (message != null) {
            manifest.put("message", message);
        }
        manifest.put("actor", actor);
        manifest.put("deployedAt", Instant.now().toString());
        manifest.put("contentHash", contentHash(entries, workspaceApp));
        manifest.set("models", entries);
        for (JsonNode entry : entries) {
            if (ModelTypes.SEQUENCE.equals(
                    entry.path("type").asText())) {
                manifest.putArray("notes").add(
                        "Sequence counters are runtime state: package "
                                + "deploy/rollback restores the sequence "
                                + "definition only and does not rewind "
                                + "allocated values");
                break;
            }
        }
        if (workspaceApp != null) {
            manifest.set("workspaceApp", workspaceApp);
        }
        DesignPackageEntity saved = packages.save(new DesignPackageEntity(
                tenant, app.getWorkspaceKey(), app.getAppKey(), version, status,
                writeJson(manifest), Instant.now()));
        // §7.2: deploy/rollback is audited with actor + outcome; a
        // FAILED/ROLLED_BACK package audits as FAILURE, never success
        // (wave-5 EXP-W5-3).
        {
            audit.record(tenant,
                    com.example.spike.audit.api.AuditDefaults.CONFIG,
                    "app-package." + action.toLowerCase(),
                    actor, "appPackage", app.getAppKey(),
                    STATUS_DEPLOYED.equals(status)
                            || STATUS_UNDEPLOYED.equals(status)
                            ? com.example.spike.audit.api.AuditDefaults.SUCCESS
                            : com.example.spike.audit.api.AuditDefaults.FAILURE,
                    "workspace=" + app.getWorkspaceKey()
                            + " version=" + version + " status=" + status
                            + (sourceVersion != null
                                    ? " sourceVersion=" + sourceVersion : "")
                            + " models=" + entries.size());
        }
        return view(saved);
    }

    /** Manifest view without snapshot contents (they stay server-side). */
    private Map<String, Object> view(DesignPackageEntity entity) {
        JsonNode manifest = readManifest(entity);
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("appKey", entity.getAppKey());
        view.put("workspaceKey", entity.getWorkspaceKey());
        view.put("tenantId", entity.getTenantId());
        view.put("version", entity.getVersion());
        // Frontend contract (api/design.ts getAppPackage, DesignShell
        // deploy/rollback toast) reads packageVersion; without the
        // alias the UI reported "not deployed" for a DEPLOYED package
        // (wave-5 EXP-W5-4).
        view.put("packageVersion", entity.getVersion());
        view.put("status", entity.getStatus());
        view.put("action", manifest.path("action").asText("DEPLOY"));
        if (manifest.hasNonNull("sourceVersion")) {
            view.put("sourceVersion", manifest.get("sourceVersion").asInt());
        }
        if (manifest.hasNonNull("baselineVersion")) {
            view.put("baselineVersion",
                    manifest.get("baselineVersion").asInt());
        }
        if (manifest.hasNonNull("message")) {
            view.put("message", manifest.get("message").asText());
        }
        view.put("actor", manifest.path("actor").asText(null));
        view.put("deployedAt", manifest.path("deployedAt").asText(null));
        if (manifest.hasNonNull("contentHash")) {
            view.put("contentHash",
                    manifest.get("contentHash").asText());
        }
        view.put("idempotent", false);
        List<Map<String, Object>> modelViews = new ArrayList<>();
        for (JsonNode entry : manifest.path("models")) {
            Map<String, Object> model = new LinkedHashMap<>();
            model.put("type", entry.path("type").asText());
            model.put("key", entry.path("key").asText());
            model.put("refKey", entry.path("refKey").asText());
            model.put("registryVersion", entry.path("registryVersion").asInt());
            if (entry.hasNonNull("definitionVersion")) {
                model.put("definitionVersion",
                        entry.get("definitionVersion").asInt());
            }
            if (entry.hasNonNull("deployedVersion")) {
                model.put("deployedVersion", entry.get("deployedVersion").asInt());
            }
            if (entry.hasNonNull("deploymentId")) {
                model.put("deploymentId", entry.get("deploymentId").asText());
            }
            model.put("status", entry.path("status").asText());
            if (entry.hasNonNull("error")) {
                model.put("error", entry.get("error").asText());
            }
            if (entry.hasNonNull("errorCode")) {
                model.put("errorCode", entry.get("errorCode").asText());
            }
            if (entry.hasNonNull("compensation")) {
                model.put("compensation",
                        entry.get("compensation").asText());
            }
            if (entry.hasNonNull("compensatedVersion")) {
                model.put("compensatedVersion",
                        entry.get("compensatedVersion").asInt());
            }
            if (entry.hasNonNull("compensationError")) {
                model.put("compensationError",
                        entry.get("compensationError").asText());
            }
            modelViews.add(model);
        }
        view.put("models", modelViews);
        if (manifest.hasNonNull("notes")) {
            List<String> notes = new ArrayList<>();
            manifest.get("notes").forEach(
                    note -> notes.add(note.asText()));
            view.put("notes", notes);
        }
        if (manifest.hasNonNull("workspaceApp")) {
            view.put("workspaceApp", objectMapper.convertValue(
                    manifest.get("workspaceApp"), Map.class));
        }
        return view;
    }

    /** Entry nodes of a prepared deploy, for content hashing. */
    private ArrayNode preparedEntries(List<Prepared> prepared) {
        ArrayNode entries = objectMapper.createArrayNode();
        prepared.forEach(p -> entries.add(p.entry()));
        return entries;
    }

    /** Content hash of a stored package, recomputed for old rows. */
    private String contentHashOf(DesignPackageEntity entity) {
        JsonNode manifest = readManifest(entity);
        if (manifest.hasNonNull("contentHash")) {
            return manifest.get("contentHash").asText();
        }
        JsonNode workspaceApp = manifest.hasNonNull("workspaceApp")
                ? manifest.get("workspaceApp") : null;
        return contentHash(manifest.path("models"), workspaceApp);
    }

    /**
     * SHA-256 over the canonical package content: model identity
     * (type/key/refKey) + snapshot + workspace-app mounting, keys
     * sorted, volatile bookkeeping fields stripped (versions,
     * deployment ids, timestamps) so redeploying unchanged models
     * hashes identically even though deploy bumps their versions.
     */
    static String contentHash(JsonNode entries, JsonNode workspaceApp) {
        StringBuilder canonical = new StringBuilder();
        if (entries != null && entries.isArray()) {
            List<JsonNode> sorted = new ArrayList<>();
            entries.forEach(sorted::add);
            sorted.sort(java.util.Comparator
                    .comparing((JsonNode e) -> e.path("type").asText())
                    .thenComparing(e -> e.path("refKey").asText()));
            for (JsonNode entry : sorted) {
                canonical.append(entry.path("type").asText()).append('/')
                        .append(entry.path("key").asText()).append('/')
                        .append(entry.path("refKey").asText()).append('=');
                appendCanonical(entry.get("snapshot"), canonical);
                canonical.append(';');
            }
        }
        canonical.append("workspaceApp=");
        appendCanonical(workspaceApp, canonical);
        try {
            return HexFormat.of().formatHex(MessageDigest
                    .getInstance("SHA-256")
                    .digest(canonical.toString()
                            .getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    /** Bookkeeping that changes on deploy without content change. */
    private static final Set<String> VOLATILE_KEYS = Set.of(
            "version", "definitionVersion", "deployedVersion",
            "registryVersion", "expectedVersion", "deploymentId",
            "createdAt", "updatedAt", "deployedAt");

    private static void appendCanonical(JsonNode node,
                                        StringBuilder out) {
        if (node == null || node.isNull()) {
            out.append("null");
            return;
        }
        if (node.isObject()) {
            Map<String, JsonNode> fields = new TreeMap<>();
            node.properties().forEach(entry -> {
                if (!VOLATILE_KEYS.contains(entry.getKey())) {
                    fields.put(entry.getKey(), entry.getValue());
                }
            });
            out.append('{');
            fields.forEach((key, value) -> {
                out.append(key).append(':');
                appendCanonical(value, out);
                out.append(',');
            });
            out.append('}');
            return;
        }
        if (node.isArray()) {
            out.append('[');
            node.forEach(child -> {
                appendCanonical(child, out);
                out.append(',');
            });
            out.append(']');
            return;
        }
        out.append(node.toString());
    }

    private ObjectNode baseEntry(String type, String key, String refKey,
                                 int registryVersion) {
        ObjectNode entry = objectMapper.createObjectNode();
        entry.put("type", type);
        entry.put("key", key);
        entry.put("refKey", refKey);
        entry.put("registryVersion", registryVersion);
        return entry;
    }

    private void markDeployed(ObjectNode entry, DeployOutcome outcome) {
        entry.put("status", MODEL_DEPLOYED);
        if (outcome.deployedVersion() != null) {
            entry.put("deployedVersion", outcome.deployedVersion());
        }
        if (outcome.deploymentId() != null) {
            entry.put("deploymentId", outcome.deploymentId());
        }
    }

    private void markFailed(ObjectNode entry, RuntimeException e) {
        entry.put("status", MODEL_FAILED);
        entry.put("error", String.valueOf(e.getMessage()));
        String errorCode = errorCodeOf(e);
        if (errorCode != null) {
            entry.put("errorCode", errorCode);
        }
    }

    /** Module exceptions carry a stable error code via getErrorCode(). */
    private String errorCodeOf(RuntimeException e) {
        try {
            Object code = e.getClass().getMethod("getErrorCode").invoke(e);
            return code == null ? null : String.valueOf(code);
        } catch (ReflectiveOperationException ignored) {
            return null;
        }
    }

    // --- registry lookups ---

    private DesignAppEntity requireApp(String tenant, String appKey,
                                       String workspaceKey) {
        DesignAppEntity app = apps
                .findFirstByTenantIdAndAppKeyOrderByVersionDesc(tenant, appKey)
                .orElseThrow(() -> new DesignException(ErrorCodes.NOT_FOUND, 404,
                        "App '" + appKey + "' not found"));
        if (workspaceKey != null && !workspaceKey.isBlank()
                && !workspaceKey.equals(app.getWorkspaceKey())) {
            throw new DesignException(ErrorCodes.NOT_FOUND, 404,
                    "App '" + appKey + "' not found in workspace '"
                            + workspaceKey + "'");
        }
        return app;
    }

    private List<DesignModelEntity> latestAppModels(String tenant,
                                                    DesignAppEntity app) {
        // Latest row per model globally first, then filter by app
        // (wave-5 EXP-W5-2): filtering by app before latest kept a
        // stale row of a model moved to another app in this app's
        // package forever, with no way to remove it.
        Map<String, DesignModelEntity> latest = new LinkedHashMap<>();
        for (DesignModelEntity row : models
                .findByTenantIdOrderByModelTypeAscModelKeyAscVersionDesc(tenant)) {
            latest.putIfAbsent(row.getModelType() + "/" + row.getModelKey(), row);
        }
        latest.values().removeIf(row ->
                !app.getAppKey().equals(row.getAppKey())
                        || !app.getWorkspaceKey().equals(row.getWorkspaceKey()));
        List<DesignModelEntity> result = new ArrayList<>(latest.values());
        result.sort(Comparator
                .comparingInt((DesignModelEntity m) -> {
                    int index = DEPLOY_ORDER.indexOf(m.getModelType());
                    return index < 0 ? DEPLOY_ORDER.size() : index;
                })
                .thenComparing(DesignModelEntity::getModelKey));
        return result;
    }

    private String refKey(DesignModelEntity model) {
        return model.getRefKey() == null || model.getRefKey().isBlank()
                ? model.getModelKey() : model.getRefKey();
    }

    private Integer versionOf(JsonNode node) {
        return node != null && node.hasNonNull("version")
                ? node.get("version").asInt() : null;
    }

    private JsonNode readManifest(DesignPackageEntity entity) {
        try {
            return objectMapper.readTree(entity.getManifestJson());
        } catch (Exception e) {
            throw new DesignException(ErrorCodes.INVALID, 500,
                    "Stored package manifest cannot be parsed: " + e.getMessage());
        }
    }

    private String writeJson(JsonNode node) {
        try {
            return objectMapper.writeValueAsString(node);
        } catch (Exception e) {
            throw new DesignException(ErrorCodes.INVALID, 500,
                    "Package manifest cannot be stored: " + e.getMessage());
        }
    }

    private String tenant(String tenantId) {
        return tenantId == null || tenantId.isBlank()
                ? DesignDefaults.DEFAULT_TENANT : tenantId;
    }
}
