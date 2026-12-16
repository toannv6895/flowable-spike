package com.example.spike.design.application;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.datadictionary.application.DataDictionaryService;
import com.example.spike.datadictionary.domain.DataDictionaryDefinition;
import com.example.spike.dataobject.application.DataObjectDefinitionService;
import com.example.spike.dataobject.domain.DataObjectDefinition;
import com.example.spike.design.domain.DesignDefaults;
import com.example.spike.design.domain.DesignException;
import com.example.spike.design.domain.ErrorCodes;
import com.example.spike.design.domain.ModelTypes;
import com.example.spike.design.infrastructure.persistence.DesignAppEntity;
import com.example.spike.design.infrastructure.persistence.DesignAppRepository;
import com.example.spike.design.infrastructure.persistence.DesignModelEntity;
import com.example.spike.design.infrastructure.persistence.DesignModelRepository;
import com.example.spike.design.infrastructure.persistence.DesignPackageEntity;
import com.example.spike.design.infrastructure.persistence.DesignPackageRepository;
import com.example.spike.eventregistry.application.ChannelDefinitionService;
import com.example.spike.eventregistry.application.EventDefinitionService;
import com.example.spike.eventregistry.domain.ChannelDefinition;
import com.example.spike.eventregistry.domain.EventDefinition;
import com.example.spike.form.application.FormDefinitionService;
import com.example.spike.masterdata.application.MasterDataService;
import com.example.spike.masterdata.domain.MasterDataCollection;
import com.example.spike.masterdata.domain.MasterDataDefaults;
import com.example.spike.modeling.application.BpmnRuntimeService;
import com.example.spike.modeling.application.CmmnRuntimeService;
import com.example.spike.modeling.application.DmnRuntimeService;
import com.example.spike.modeling.application.ModelingDefinitionService;
import com.example.spike.modeling.domain.ModelingDefinition;
import com.example.spike.page.application.PageDefinitionService;
import com.example.spike.serviceregistry.application.ServiceDefinitionService;
import com.example.spike.serviceregistry.domain.ServiceDefinition;
import com.example.spike.sla.application.SlaDefinitionService;
import com.example.spike.sla.domain.SlaDefinition;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Service;

/**
 * App package deploy/rollback: packages every model registered for an
 * app in the design registry (bpmn/cmmn/dmn/form/page/service/
 * dataDictionary/dataObject/masterData/sla/event/channel), snapshots
 * each owning module's current definition into a versioned manifest,
 * and deploys each model through its existing module service in
 * dependency order. Per-model failures are reported in the manifest
 * (status {@code FAILED} with the error) and never swallowed: the
 * package status is {@code DEPLOYED} (all ok), {@code PARTIAL} (some
 * failed) or {@code FAILED} (none ok), and the manifest is stored
 * either way. Rollback redeploys the snapshots of an earlier package
 * version (default: the previous one) as a new package version, so
 * history stays monotonic. Everything is tenant-scoped: another
 * tenant's app/package reads as 404.
 *
 * <p>Note the honest limit: deploys are per-module, not one atomic
 * transaction across engines — a PARTIAL package has genuinely
 * deployed its successful models, which the manifest states plainly.
 */
@Service
public class AppPackageService {

    public static final String STATUS_DEPLOYED = "DEPLOYED";
    public static final String STATUS_PARTIAL = "PARTIAL";
    public static final String STATUS_FAILED = "FAILED";
    public static final String MODEL_DEPLOYED = "DEPLOYED";
    public static final String MODEL_FAILED = "FAILED";

    /** Dependency-first deploy order across model types. */
    private static final List<String> DEPLOY_ORDER = List.of(
            ModelTypes.DATA_DICTIONARY, ModelTypes.DATA_OBJECT,
            ModelTypes.MASTER_DATA, ModelTypes.SERVICE, ModelTypes.SLA,
            ModelTypes.EVENT, ModelTypes.CHANNEL, ModelTypes.FORM,
            ModelTypes.PAGE, ModelTypes.DMN, ModelTypes.BPMN,
            ModelTypes.CMMN);

    private final DesignAppRepository apps;
    private final DesignModelRepository models;
    private final DesignPackageRepository packages;
    private final ModelingDefinitionService modelingDefinitions;
    private final BpmnRuntimeService bpmnRuntime;
    private final CmmnRuntimeService cmmnRuntime;
    private final DmnRuntimeService dmnRuntime;
    private final FormDefinitionService formDefinitions;
    private final PageDefinitionService pageDefinitions;
    private final ServiceDefinitionService serviceDefinitions;
    private final DataDictionaryService dataDictionaries;
    private final DataObjectDefinitionService dataObjects;
    private final MasterDataService masterData;
    private final SlaDefinitionService slaDefinitions;
    private final EventDefinitionService eventDefinitions;
    private final ChannelDefinitionService channelDefinitions;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public AppPackageService(DesignAppRepository apps,
                             DesignModelRepository models,
                             DesignPackageRepository packages,
                             ModelingDefinitionService modelingDefinitions,
                             BpmnRuntimeService bpmnRuntime,
                             CmmnRuntimeService cmmnRuntime,
                             DmnRuntimeService dmnRuntime,
                             FormDefinitionService formDefinitions,
                             PageDefinitionService pageDefinitions,
                             ServiceDefinitionService serviceDefinitions,
                             DataDictionaryService dataDictionaries,
                             DataObjectDefinitionService dataObjects,
                             MasterDataService masterData,
                             SlaDefinitionService slaDefinitions,
                             EventDefinitionService eventDefinitions,
                             ChannelDefinitionService channelDefinitions) {
        this.apps = apps;
        this.models = models;
        this.packages = packages;
        this.modelingDefinitions = modelingDefinitions;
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
    }

    /** Deploys the app's current models as a new package version. */
    public Map<String, Object> deploy(String tenantId, String appKey,
                                      String workspaceKey, String actor) {
        String tenant = tenant(tenantId);
        DesignAppEntity app = requireApp(tenant, appKey, workspaceKey);
        List<DesignModelEntity> appModels = latestAppModels(tenant, app);
        if (appModels.isEmpty()) {
            throw new DesignException(ErrorCodes.PACKAGE_EMPTY, 422,
                    "App '" + appKey + "' in workspace '"
                            + app.getWorkspaceKey() + "' has no models to deploy");
        }
        ArrayNode entries = objectMapper.createArrayNode();
        for (DesignModelEntity model : appModels) {
            entries.add(deployCurrent(tenant, model, actor));
        }
        return storePackage(tenant, app, "DEPLOY", null, entries, actor);
    }

    /**
     * Rolls back to an earlier package version's snapshots (the
     * previous version when {@code targetVersion} is null), stored as
     * a new package version with {@code sourceVersion} set.
     */
    public Map<String, Object> rollback(String tenantId, String appKey,
                                        String workspaceKey, Integer targetVersion,
                                        String actor) {
        String tenant = tenant(tenantId);
        DesignAppEntity app = requireApp(tenant, appKey, workspaceKey);
        List<DesignPackageEntity> history = packages
                .findByTenantIdAndWorkspaceKeyAndAppKeyOrderByVersionDesc(
                        tenant, app.getWorkspaceKey(), appKey);
        if (history.isEmpty()) {
            throw new DesignException(ErrorCodes.PACKAGE_NOT_DEPLOYED, 404,
                    "App '" + appKey + "' has no deployed package to roll back");
        }
        int latest = history.get(0).getVersion();
        int target = targetVersion == null ? latest - 1 : targetVersion;
        DesignPackageEntity source = history.stream()
                .filter(e -> e.getVersion() == target).findFirst()
                .orElseThrow(() -> new DesignException(
                        ErrorCodes.PACKAGE_NO_PREVIOUS, 409,
                        "App '" + appKey + "' has no package version " + target
                                + " to roll back to (latest is " + latest + ")"));
        JsonNode manifest = readManifest(source);
        ArrayNode entries = objectMapper.createArrayNode();
        for (JsonNode entry : manifest.path("models")) {
            entries.add(deploySnapshot(tenant, entry, actor));
        }
        return storePackage(tenant, app, "ROLLBACK", target, entries, actor);
    }

    /** Latest package status/manifest (snapshots stripped), 404 if none. */
    public Map<String, Object> status(String tenantId, String appKey,
                                      String workspaceKey) {
        String tenant = tenant(tenantId);
        DesignAppEntity app = requireApp(tenant, appKey, workspaceKey);
        return packages.findFirstByTenantIdAndWorkspaceKeyAndAppKeyOrderByVersionDesc(
                        tenant, app.getWorkspaceKey(), appKey)
                .map(this::view)
                .orElseThrow(() -> new DesignException(
                        ErrorCodes.PACKAGE_NOT_DEPLOYED, 404,
                        "App '" + appKey + "' has no deployed package yet"));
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

    private ObjectNode deployCurrent(String tenant, DesignModelEntity model,
                                     String actor) {
        ObjectNode entry = baseEntry(model.getModelType(), model.getModelKey(),
                refKey(model), model.getVersion());
        try {
            Snapshot snapshot = snapshotCurrent(tenant, model.getModelType(),
                    refKey(model));
            entry.set("snapshot", snapshot.content());
            if (snapshot.definitionVersion() != null) {
                entry.put("definitionVersion", snapshot.definitionVersion());
            }
            DeployOutcome outcome = deploySnapshotContent(tenant,
                    model.getModelType(), refKey(model), snapshot.content(), actor);
            markDeployed(entry, outcome);
        } catch (RuntimeException e) {
            markFailed(entry, e);
        }
        return entry;
    }

    private ObjectNode deploySnapshot(String tenant, JsonNode sourceEntry,
                                      String actor) {
        String type = sourceEntry.path("type").asText();
        String key = sourceEntry.path("key").asText();
        String refKey = sourceEntry.path("refKey").asText(key);
        ObjectNode entry = baseEntry(type, key, refKey,
                sourceEntry.path("registryVersion").asInt(0));
        JsonNode snapshot = sourceEntry.get("snapshot");
        if (snapshot == null || snapshot.isNull()) {
            entry.put("status", MODEL_FAILED);
            entry.put("error", "No snapshot in the source package version "
                    + "(the model failed to snapshot then); nothing to redeploy");
            return entry;
        }
        entry.set("snapshot", snapshot.deepCopy());
        if (sourceEntry.hasNonNull("definitionVersion")) {
            entry.put("definitionVersion",
                    sourceEntry.get("definitionVersion").asInt());
        }
        try {
            markDeployed(entry, deploySnapshotContent(
                    tenant, type, refKey, snapshot, actor));
        } catch (RuntimeException e) {
            markFailed(entry, e);
        }
        return entry;
    }

    private record Snapshot(JsonNode content, Integer definitionVersion) {
    }

    private record DeployOutcome(Integer deployedVersion, String deploymentId) {
    }

    /** Current definition of one model, as a JSON snapshot + its version. */
    private Snapshot snapshotCurrent(String tenant, String type, String refKey) {
        return switch (type) {
            case ModelTypes.BPMN, ModelTypes.CMMN, ModelTypes.DMN -> {
                ModelingDefinition definition = modelingDefinitions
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
                SlaDefinition definition =
                        slaDefinitions.getRequired(tenant, refKey, null);
                yield new Snapshot(objectMapper.valueToTree(definition),
                        definition.version());
            }
            case ModelTypes.EVENT -> {
                EventDefinition definition =
                        eventDefinitions.getRequired(tenant, refKey, null);
                yield new Snapshot(objectMapper.valueToTree(definition),
                        definition.version());
            }
            case ModelTypes.CHANNEL -> {
                ChannelDefinition definition =
                        channelDefinitions.getRequired(tenant, refKey, null);
                yield new Snapshot(objectMapper.valueToTree(definition),
                        definition.version());
            }
            default -> throw new DesignException(ErrorCodes.INVALID, 400,
                    "Unknown model type '" + type + "'");
        };
    }

    /** Deploys one snapshot through its owning module service. */
    private DeployOutcome deploySnapshotContent(String tenant, String type,
                                                String refKey, JsonNode snapshot,
                                                String actor) {
        return switch (type) {
            case ModelTypes.BPMN, ModelTypes.CMMN, ModelTypes.DMN -> {
                // Save the snapshot as a new modeling version first when it
                // differs from the current latest, so rollback really
                // redeploys the snapshot instead of the newest edit.
                ModelingDefinition current = null;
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
                    modelingDefinitions.save(tenant, type, refKey,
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
                    formDefinitions.deployForKey(tenant, refKey,
                            snapshot.deepCopy())), null);
            case ModelTypes.PAGE -> new DeployOutcome(versionOf(
                    pageDefinitions.deployForKey(tenant, refKey,
                            snapshot.deepCopy())), null);
            case ModelTypes.SERVICE -> new DeployOutcome(serviceDefinitions
                    .deploy(objectMapper.convertValue(
                            snapshot, ServiceDefinition.class)).version(), null);
            case ModelTypes.DATA_DICTIONARY -> new DeployOutcome(dataDictionaries
                    .deploy(objectMapper.convertValue(
                            snapshot, DataDictionaryDefinition.class)).version(), null);
            case ModelTypes.DATA_OBJECT -> new DeployOutcome(dataObjects
                    .deploy(objectMapper.convertValue(
                            snapshot, DataObjectDefinition.class)).version(), null);
            case ModelTypes.MASTER_DATA -> new DeployOutcome(masterData
                    .importCollection(objectMapper.convertValue(
                                    snapshot, MasterDataCollection.class),
                            MasterDataDefaults.IMPORT_REPLACE).version(), null);
            case ModelTypes.SLA -> new DeployOutcome(slaDefinitions
                    .deploy(tenant, snapshot.deepCopy(), actor).version(), null);
            case ModelTypes.EVENT -> {
                EventDefinition deployed = eventDefinitions.deploy(tenant,
                        objectMapper.convertValue(snapshot, EventDefinition.class));
                yield new DeployOutcome(deployed.version(),
                        deployed.engineDeploymentId());
            }
            case ModelTypes.CHANNEL -> {
                ChannelDefinition deployed = channelDefinitions.deploy(tenant,
                        objectMapper.convertValue(snapshot, ChannelDefinition.class));
                yield new DeployOutcome(deployed.version(),
                        deployed.engineDeploymentId());
            }
            default -> throw new DesignException(ErrorCodes.INVALID, 400,
                    "Unknown model type '" + type + "'");
        };
    }

    // --- manifest / views ---

    private Map<String, Object> storePackage(String tenant, DesignAppEntity app,
                                             String action, Integer sourceVersion,
                                             ArrayNode entries, String actor) {
        long deployed = 0;
        for (JsonNode entry : entries) {
            if (MODEL_DEPLOYED.equals(entry.path("status").asText())) {
                deployed++;
            }
        }
        String status = deployed == entries.size() ? STATUS_DEPLOYED
                : deployed == 0 ? STATUS_FAILED : STATUS_PARTIAL;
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
        manifest.put("actor", actor);
        manifest.put("deployedAt", Instant.now().toString());
        manifest.set("models", entries);
        DesignPackageEntity saved = packages.save(new DesignPackageEntity(
                tenant, app.getWorkspaceKey(), app.getAppKey(), version, status,
                writeJson(manifest), Instant.now()));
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
        view.put("status", entity.getStatus());
        view.put("action", manifest.path("action").asText("DEPLOY"));
        if (manifest.hasNonNull("sourceVersion")) {
            view.put("sourceVersion", manifest.get("sourceVersion").asInt());
        }
        view.put("actor", manifest.path("actor").asText(null));
        view.put("deployedAt", manifest.path("deployedAt").asText(null));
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
            modelViews.add(model);
        }
        view.put("models", modelViews);
        return view;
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
        Map<String, DesignModelEntity> latest = new LinkedHashMap<>();
        for (DesignModelEntity row : models
                .findByTenantIdOrderByModelTypeAscModelKeyAscVersionDesc(tenant)) {
            if (app.getAppKey().equals(row.getAppKey())
                    && app.getWorkspaceKey().equals(row.getWorkspaceKey())) {
                latest.putIfAbsent(row.getModelType() + "/" + row.getModelKey(), row);
            }
        }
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
