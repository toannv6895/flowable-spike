package com.example.spike.hub.application;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.hub.api.HubException;
import com.example.spike.hub.domain.HubConstants;
import org.flowable.cmmn.api.CmmnHistoryService;
import org.flowable.cmmn.api.CmmnMigrationService;
import org.flowable.cmmn.api.CmmnRepositoryService;
import org.flowable.cmmn.api.CmmnRuntimeService;
import org.flowable.cmmn.api.history.HistoricCaseInstance;
import org.flowable.cmmn.api.migration.CaseInstanceMigrationBuilder;
import org.flowable.cmmn.api.migration.ChangePlanItemDefinitionWithNewTargetIdsMapping;
import org.flowable.cmmn.api.migration.PlanItemDefinitionMappingBuilder;
import org.flowable.cmmn.api.repository.CaseDefinition;
import org.flowable.cmmn.api.runtime.CaseInstance;
import org.flowable.common.engine.api.FlowableException;
import org.flowable.engine.HistoryService;
import org.flowable.engine.ProcessMigrationService;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.history.HistoricProcessInstance;
import org.flowable.engine.migration.ActivityMigrationMapping;
import org.flowable.engine.migration.ProcessInstanceMigrationBuilder;
import org.flowable.engine.repository.ProcessDefinition;
import org.flowable.engine.runtime.ProcessInstance;
import org.springframework.stereotype.Service;

/**
 * Hub instance migration (HUB-03, narrowed slice, design
 * 2026-12-23-hub-inspect-2 §5.1): migrate one running process/case
 * instance — or a synchronous bulk of at most 100 — to another
 * version of the same definition key in the same tenant, through
 * the OSS engine migration services
 * ({@code ProcessMigrationService}/{@code CmmnMigrationService}
 * [docs OSS]). Validate is a dry run; migrate re-validates
 * server-side and never trusts an earlier validate call.
 *
 * <p>Fail-closed: the caller needs
 * {@code hub:instance:work:migrate} (enforced in the controller;
 * the reader role never passes), another tenant's instance or
 * target definition is 404, a different definition key is 400, a
 * finished/suspended instance is 409, and an engine validation
 * failure is 422 {@code HUB_MIGRATION_INVALID} with the engine
 * messages and no state change. Every migrate attempt (single or
 * per bulk item) is audited SUCCESS/FAILURE on the instance trail;
 * the dry-run validate is not audited [own-decision].
 *
 * <p>Out of scope (design §5.1): historic migration, cross-key
 * migration, pre/post upgrade scripts or expressions, complex
 * subprocess/call-activity mapping, async engine batch. CMMN
 * plan-item mappings support rename ({@code from}/{@code to}) plus
 * terminate/activate/moveToAvailable/waitingForRepetition/
 * removeWaitingForRepetition actions; if the engine rejects a
 * CMMN migration the caller gets the same explicit 422, never a
 * fake success.
 */
@Service
public class HubMigrationService {

    /** Fine-grained permission [docs: Hub migration]. */
    public static final String PERMISSION_MIGRATE =
            "hub:instance:work:migrate";
    public static final String ERR_MIGRATION_INVALID =
            "HUB_MIGRATION_INVALID";
    public static final String ERR_MIGRATION_UNSUPPORTED =
            "HUB_MIGRATION_UNSUPPORTED";
    public static final int MAX_BULK = 100;
    public static final int MAX_MAPPINGS = 100;
    public static final int MAX_REASON_LENGTH = 500;
    /** Variable caps mirror design §3.5 (object/list write). */
    public static final int MAX_VARIABLE_DEPTH = 5;
    public static final int MAX_VARIABLE_NODES = 500;
    public static final int MAX_VARIABLE_BYTES = 64 * 1024;

    private static final String ACTION_MIGRATE = "instance.migrate";
    private static final Set<String> PLAN_ITEM_ACTIONS = Set.of(
            "terminate", "activate", "moveToAvailable",
            "waitingForRepetition", "removeWaitingForRepetition");

    private final HubSupport support;
    private final RuntimeService runtimeService;
    private final RepositoryService repositoryService;
    private final HistoryService historyService;
    private final CmmnRuntimeService cmmnRuntimeService;
    private final CmmnRepositoryService cmmnRepositoryService;
    private final CmmnHistoryService cmmnHistoryService;
    private final ProcessMigrationService processMigrationService;
    private final CmmnMigrationService cmmnMigrationService;

    public HubMigrationService(HubSupport support,
                               RuntimeService runtimeService,
                               RepositoryService repositoryService,
                               HistoryService historyService,
                               CmmnRuntimeService cmmnRuntimeService,
                               CmmnRepositoryService cmmnRepositoryService,
                               CmmnHistoryService cmmnHistoryService,
                               ProcessMigrationService processMigrationService,
                               CmmnMigrationService cmmnMigrationService) {
        this.support = support;
        this.runtimeService = runtimeService;
        this.repositoryService = repositoryService;
        this.historyService = historyService;
        this.cmmnRuntimeService = cmmnRuntimeService;
        this.cmmnRepositoryService = cmmnRepositoryService;
        this.cmmnHistoryService = cmmnHistoryService;
        this.processMigrationService = processMigrationService;
        this.cmmnMigrationService = cmmnMigrationService;
    }

    /** One activity/plan-item mapping. For BPMN and CMMN rename
     * mappings {@code from}/{@code to} are definition ids;
     * {@code toPlanItemId} (CMMN only, optional) is the new plan
     * item id when it differs from {@code to}. For CMMN action
     * mappings {@code action} is set and {@code from} is the plan
     * item definition id the action applies to. */
    public record Mapping(String from, String to, String toPlanItemId,
                          String action) {
    }

    public record Request(String toDefinitionId,
                          List<Mapping> activityMappings,
                          List<Mapping> planItemMappings,
                          Map<String, Object> variables,
                          String reason) {
    }

    public record BulkItem(String type, String id) {
    }

    /** Authenticated caller as resolved by the controller gate.
     * A plain tenant/user pair (not the web identity type) so this
     * service adds no new cross-module import edge (arch ratchet:
     * hub->web may only decrease). */
    public record Caller(String tenant, String userId) {
    }

    /** 422 carrying the engine validation errors for the API body. */
    public static class MigrationInvalidException extends HubException {
        private final List<Map<String, Object>> errors;

        public MigrationInvalidException(
                List<Map<String, Object>> errors) {
            super(ERR_MIGRATION_INVALID, 422,
                    "Instance cannot be migrated to the target "
                            + "definition version");
            this.errors = errors;
        }

        public List<Map<String, Object>> errors() {
            return errors;
        }
    }

    /** Resolved source/target pair after tenant/key guards. */
    private record Context(String kind, String id, String tenant,
                           boolean finished, boolean suspended,
                           String fromDefinitionId, String fromKey,
                           Integer fromVersion, String fromName,
                           String toDefinitionId, String toKey,
                           int toVersion, String toName) {
        boolean alreadyMigrated() {
            return !finished
                    && fromDefinitionId.equals(toDefinitionId);
        }
    }

    // --- validate (dry run) -----------------------------------------

    public Map<String, Object> validate(
            Caller caller, String type,
            String id, Request request) {
        Context context = resolve(caller, type, id, request);
        List<Map<String, Object>> errors = stateErrors(context);
        boolean valid = errors.isEmpty();
        if (valid && !context.alreadyMigrated()) {
            errors = engineValidate(context, request);
            valid = errors.isEmpty();
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", context.kind());
        body.put("id", context.id());
        body.put("valid", valid);
        body.put("alreadyMigrated", context.alreadyMigrated());
        body.put("errors", errors);
        body.put("from", definitionView(context.fromDefinitionId(),
                context.fromKey(), context.fromVersion(),
                context.fromName()));
        body.put("to", definitionView(context.toDefinitionId(),
                context.toKey(), context.toVersion(),
                context.toName()));
        return body;
    }

    // --- migrate single ---------------------------------------------

    public Map<String, Object> migrate(
            Caller caller, String type,
            String id, Request request) {
        String kind = requireMigratableType(type);
        if (id == null || id.isBlank()) {
            throw HubException.invalid("instance id is required");
        }
        String scopeType = HubConstants.TYPE_CASE.equals(kind)
                ? "cmmn" : "bpmn";
        String detail = "type=" + kind
                + " toDefinitionId=" + text(request.toDefinitionId())
                + " mappings=" + mappingCount(request)
                + variableNamesDetail(request)
                + reasonDetail(request);
        return support.auditedScoped(caller.tenant(), caller.userId(), ACTION_MIGRATE,
                HubConstants.RES_INSTANCE, id, detail,
                scopeType, id, null, kind, "migrate",
                () -> doMigrate(caller, kind, id, request));
    }

    private Map<String, Object> doMigrate(
            Caller caller, String kind,
            String id, Request request) {
        Context context = resolve(caller, kind, id, request);
        if (context.finished()) {
            throw HubException.conflict(
                    "Instance has already finished and cannot be "
                            + "migrated");
        }
        if (context.suspended()) {
            throw HubException.conflict(
                    "Instance is suspended; activate it before "
                            + "migrating");
        }
        if (context.alreadyMigrated()) {
            return resultBody(context, true);
        }
        // Re-validate server-side; an earlier dry run proves
        // nothing about the current state (design §5.1).
        List<Map<String, Object>> errors =
                engineValidate(context, request);
        if (!errors.isEmpty()) {
            throw new MigrationInvalidException(errors);
        }
        try {
            if (HubConstants.TYPE_PROCESS.equals(kind)) {
                processBuilder(context, request).migrate(id);
            } else {
                caseBuilder(context, request).migrate(id);
            }
        } catch (FlowableException e) {
            // Validation passed but the engine still refused (race,
            // timer/job state): explicit 409, never fake success.
            throw HubException.conflict(
                    "Instance could not be migrated in its current "
                            + "state; validate again and retry");
        }
        applyVariables(context, request);
        return resultBody(context, false);
    }

    // --- migrate bulk ------------------------------------------------

    public Map<String, Object> bulk(
            Caller caller, Request request,
            List<BulkItem> items) {
        if (items == null || items.isEmpty()) {
            throw HubException.invalid("items is required");
        }
        if (items.size() > MAX_BULK) {
            throw HubException.invalid(
                    "bulk migration is capped at " + MAX_BULK
                            + " instances");
        }
        if (request.toDefinitionId() == null
                || request.toDefinitionId().isBlank()) {
            throw HubException.invalid("toDefinitionId is required");
        }
        List<Map<String, Object>> results = new ArrayList<>();
        int succeeded = 0;
        for (BulkItem item : items) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("type", item.type());
            row.put("id", item.id());
            try {
                Map<String, Object> migrated = migrate(caller,
                        item.type(), item.id(), request);
                row.put("ok", true);
                row.put("alreadyMigrated",
                        migrated.get("alreadyMigrated"));
                row.put("definitionId", migrated.get("definitionId"));
                row.put("definitionVersion",
                        migrated.get("definitionVersion"));
                succeeded++;
            } catch (MigrationInvalidException e) {
                row.put("ok", false);
                row.put("error", e.getMessage());
                row.put("errorCode", e.getErrorCode());
                row.put("errors", e.errors());
            } catch (RuntimeException e) {
                row.put("ok", false);
                // Sanitised like instance bulk: raw engine/DB text
                // never reaches the caller.
                row.put("error", HubSupport.failureLabel(e));
                row.put("errorCode", HubSupport.failureCode(e));
            }
            results.add(row);
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("toDefinitionId", request.toDefinitionId().trim());
        body.put("succeeded", succeeded);
        body.put("failed", results.size() - succeeded);
        body.put("results", results);
        return body;
    }

    // --- resolution / guards -----------------------------------------

    private Context resolve(Caller caller,
                            String type, String id, Request request) {
        String kind = requireMigratableType(type);
        if (id == null || id.isBlank()) {
            throw HubException.invalid("instance id is required");
        }
        if (request == null || request.toDefinitionId() == null
                || request.toDefinitionId().isBlank()) {
            throw HubException.invalid("toDefinitionId is required");
        }
        validateRequestShape(kind, request);
        String tenant = caller.tenant();
        String toDefinitionId = request.toDefinitionId().trim();
        return HubConstants.TYPE_PROCESS.equals(kind)
                ? resolveProcess(tenant, id, toDefinitionId)
                : resolveCase(tenant, id, toDefinitionId);
    }

    private Context resolveProcess(String tenant, String id,
                                   String toDefinitionId) {
        ProcessInstance running = runtimeService
                .createProcessInstanceQuery().processInstanceId(id)
                .singleResult();
        boolean finished = false;
        boolean suspended = false;
        String fromId;
        String fromKey;
        Integer fromVersion;
        String fromName;
        if (running != null
                && support.matchesTenant(tenant,
                        running.getTenantId())) {
            suspended = running.isSuspended();
            fromId = running.getProcessDefinitionId();
            fromKey = running.getProcessDefinitionKey();
            fromVersion = running.getProcessDefinitionVersion();
            fromName = running.getProcessDefinitionName();
        } else {
            HistoricProcessInstance historic = historyService
                    .createHistoricProcessInstanceQuery()
                    .processInstanceId(id).singleResult();
            if (historic == null || historic.getEndTime() == null
                    || !support.matchesTenant(tenant,
                            historic.getTenantId())) {
                // Missing, still-running-but-other-tenant, or
                // other tenant's finished instance: one 404, no
                // existence leak across tenants.
                throw HubException.notFound("Process instance");
            }
            finished = true;
            fromId = historic.getProcessDefinitionId();
            fromKey = historic.getProcessDefinitionKey();
            fromVersion = historic.getProcessDefinitionVersion();
            fromName = historic.getProcessDefinitionName();
        }
        ProcessDefinition target = repositoryService
                .createProcessDefinitionQuery()
                .processDefinitionId(toDefinitionId).singleResult();
        if (target == null
                || !support.matchesTenant(tenant,
                        target.getTenantId())) {
            throw HubException.notFound("Target definition");
        }
        if (!target.getKey().equals(fromKey)) {
            throw HubException.invalid(
                    "Target definition must be another version of "
                            + "the same definition key");
        }
        return new Context(HubConstants.TYPE_PROCESS, id, tenant,
                finished, suspended, fromId, fromKey, fromVersion,
                fromName, target.getId(), target.getKey(),
                target.getVersion(), target.getName());
    }

    private Context resolveCase(String tenant, String id,
                                String toDefinitionId) {
        CaseInstance running = cmmnRuntimeService
                .createCaseInstanceQuery().caseInstanceId(id)
                .singleResult();
        boolean finished = false;
        String fromId;
        String fromKey;
        Integer fromVersion;
        String fromName;
        if (running != null
                && support.matchesTenant(tenant,
                        running.getTenantId())) {
            fromId = running.getCaseDefinitionId();
            fromKey = running.getCaseDefinitionKey();
            fromVersion = running.getCaseDefinitionVersion();
            fromName = running.getCaseDefinitionName();
        } else {
            HistoricCaseInstance historic = cmmnHistoryService
                    .createHistoricCaseInstanceQuery()
                    .caseInstanceId(id).singleResult();
            if (historic == null || historic.getEndTime() == null
                    || !support.matchesTenant(tenant,
                            historic.getTenantId())) {
                throw HubException.notFound("Case instance");
            }
            finished = true;
            fromId = historic.getCaseDefinitionId();
            fromKey = historic.getCaseDefinitionKey();
            fromVersion = historic.getCaseDefinitionVersion();
            fromName = historic.getCaseDefinitionName();
        }
        CaseDefinition target = cmmnRepositoryService
                .createCaseDefinitionQuery()
                .caseDefinitionId(toDefinitionId).singleResult();
        if (target == null
                || !support.matchesTenant(tenant,
                        target.getTenantId())) {
            throw HubException.notFound("Target definition");
        }
        if (!target.getKey().equals(fromKey)) {
            throw HubException.invalid(
                    "Target definition must be another version of "
                            + "the same definition key");
        }
        return new Context(HubConstants.TYPE_CASE, id, tenant,
                finished, false, fromId, fromKey, fromVersion,
                fromName, target.getId(), target.getKey(),
                target.getVersion(), target.getName());
    }

    private String requireMigratableType(String type) {
        String kind = type == null ? null : type.trim();
        if (HubConstants.TYPE_TASK.equals(kind)) {
            throw HubException.invalid(
                    "Only case and process instances can be "
                            + "migrated, not tasks");
        }
        if (!HubConstants.TYPE_CASE.equals(kind)
                && !HubConstants.TYPE_PROCESS.equals(kind)) {
            throw HubException.invalid("Unknown instance type");
        }
        return kind;
    }

    private void validateRequestShape(String kind, Request request) {
        List<Mapping> activity = orEmpty(request.activityMappings());
        List<Mapping> planItem = orEmpty(request.planItemMappings());
        if (activity.size() > MAX_MAPPINGS
                || planItem.size() > MAX_MAPPINGS) {
            throw HubException.invalid(
                    "at most " + MAX_MAPPINGS + " mappings");
        }
        if (HubConstants.TYPE_CASE.equals(kind)
                && !activity.isEmpty()) {
            throw HubException.invalid(
                    "activityMappings apply to process instances; "
                            + "use planItemMappings for cases");
        }
        if (HubConstants.TYPE_PROCESS.equals(kind)
                && !planItem.isEmpty()) {
            throw HubException.invalid(
                    "planItemMappings apply to case instances; "
                            + "use activityMappings for processes");
        }
        Set<String> seenFrom = new LinkedHashSet<>();
        for (Mapping mapping : activity) {
            requireMappingEnds(mapping);
            if (mapping.action() != null) {
                throw HubException.invalid(
                        "activity mappings do not take an action");
            }
            if (!seenFrom.add(mapping.from().trim())) {
                throw HubException.invalid(
                        "duplicate activity mapping for "
                                + mapping.from().trim());
            }
        }
        seenFrom.clear();
        for (Mapping mapping : planItem) {
            if (mapping.action() != null
                    && !mapping.action().isBlank()) {
                if (!PLAN_ITEM_ACTIONS.contains(
                        mapping.action().trim())) {
                    throw HubException.invalid(
                            "unknown plan item mapping action");
                }
                if (mapping.from() == null
                        || mapping.from().isBlank()) {
                    throw HubException.invalid(
                            "plan item action mapping needs from "
                                    + "(plan item definition id)");
                }
            } else {
                requireMappingEnds(mapping);
                if (!seenFrom.add(mapping.from().trim())) {
                    throw HubException.invalid(
                            "duplicate plan item mapping for "
                                    + mapping.from().trim());
                }
            }
        }
        if (request.reason() != null
                && request.reason().trim().length()
                        > MAX_REASON_LENGTH) {
            throw HubException.invalid("reason is too long");
        }
        validateVariables(request.variables());
    }

    private void requireMappingEnds(Mapping mapping) {
        if (mapping.from() == null || mapping.from().isBlank()
                || mapping.to() == null || mapping.to().isBlank()) {
            throw HubException.invalid(
                    "each mapping needs from and to");
        }
    }

    /** §3.5 caps: depth, node count, approximate serialized size,
     * root keys must not start with {@code flowable}. Values are
     * already converted to scalar/Map/List by the controller. */
    private void validateVariables(Map<String, Object> variables) {
        if (variables == null || variables.isEmpty()) {
            return;
        }
        int[] nodes = {0};
        long[] bytes = {0};
        for (Map.Entry<String, Object> entry : variables.entrySet()) {
            String name = entry.getKey();
            if (name == null || name.isBlank()
                    || name.length() > HubConstants.MAX_VARIABLE_NAME) {
                throw HubException.invalid(
                        "variable name is required and at most "
                                + HubConstants.MAX_VARIABLE_NAME
                                + " characters");
            }
            if (name.trim().toLowerCase().startsWith("flowable")) {
                throw HubException.invalid(
                        "variable name must not start with flowable");
            }
            validateVariableValue(entry.getValue(), 1, nodes, bytes);
        }
    }

    private void validateVariableValue(Object value, int depth,
                                       int[] nodes, long[] bytes) {
        if (depth > MAX_VARIABLE_DEPTH) {
            throw HubException.invalid(
                    "variable value is nested too deeply");
        }
        if (++nodes[0] > MAX_VARIABLE_NODES) {
            throw HubException.invalid(
                    "variable value has too many nodes");
        }
        if (value instanceof String text) {
            bytes[0] += text.length();
        } else if (value instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (!(entry.getKey() instanceof String key)
                        || key.isBlank()
                        || key.length()
                                > HubConstants.MAX_VARIABLE_NAME) {
                    throw HubException.invalid(
                            "variable object keys must be non-empty "
                                    + "text");
                }
                bytes[0] += key.length();
                validateVariableValue(entry.getValue(), depth + 1,
                        nodes, bytes);
            }
        } else if (value instanceof List<?> list) {
            for (Object item : list) {
                validateVariableValue(item, depth + 1, nodes, bytes);
            }
        } else if (value != null && !(value instanceof Number)
                && !(value instanceof Boolean)) {
            throw HubException.invalid(
                    "variable value must be text, number, boolean, "
                            + "object or list");
        }
        if (value instanceof Number number
                && !Double.isFinite(number.doubleValue())) {
            throw HubException.invalid(
                    "variable value must be a finite number");
        }
        if (bytes[0] > MAX_VARIABLE_BYTES) {
            throw HubException.invalid("variable value is too large");
        }
    }

    // --- engine builders ----------------------------------------------

    private List<Map<String, Object>> engineValidate(
            Context context, Request request) {
        try {
            List<String> messages;
            if (HubConstants.TYPE_PROCESS.equals(context.kind())) {
                var result = processBuilder(context, request)
                        .validateMigration(context.id());
                messages = result.isMigrationValid()
                        ? List.of() : result.getValidationMessages();
            } else {
                var result = caseBuilder(context, request)
                        .validateMigration(context.id());
                messages = result.isMigrationValid()
                        ? List.of() : result.getValidationMessages();
            }
            List<Map<String, Object>> errors = new ArrayList<>();
            for (String message : messages) {
                errors.add(error(ERR_MIGRATION_INVALID, message));
            }
            if (errors.isEmpty() && messages.isEmpty()) {
                return errors;
            }
            return errors;
        } catch (FlowableException e) {
            // Engine refused to even validate (unsupported state):
            // explicit error entry, never a silent valid.
            return List.of(error(ERR_MIGRATION_UNSUPPORTED,
                    "Migration is not supported for this instance "
                            + "in its current state"));
        }
    }

    private ProcessInstanceMigrationBuilder processBuilder(
            Context context, Request request) {
        ProcessInstanceMigrationBuilder builder =
                processMigrationService
                        .createProcessInstanceMigrationBuilder()
                        .migrateToProcessDefinition(
                                context.toDefinitionId());
        String engineTenant = support.engineTenantId(context.tenant());
        if (engineTenant != null) {
            builder.withMigrateToProcessDefinitionTenantId(
                    engineTenant);
        }
        for (Mapping mapping : orEmpty(request.activityMappings())) {
            builder.addActivityMigrationMapping(
                    ActivityMigrationMapping.createMappingFor(
                            mapping.from().trim(),
                            mapping.to().trim()));
        }
        if (request.variables() != null
                && !request.variables().isEmpty()) {
            builder.withProcessInstanceVariables(request.variables());
        }
        return builder;
    }

    private CaseInstanceMigrationBuilder caseBuilder(
            Context context, Request request) {
        CaseInstanceMigrationBuilder builder = cmmnMigrationService
                .createCaseInstanceMigrationBuilder()
                .migrateToCaseDefinition(context.toDefinitionId())
                // Plan items that only exist in the target version
                // get an instance, like a case started on that
                // version [own-decision; sentries still apply].
                .enableAutomaticPlanItemInstanceCreation();
        String engineTenant = support.engineTenantId(context.tenant());
        if (engineTenant != null) {
            builder.withMigrateToCaseDefinitionTenantId(engineTenant);
        }
        for (Mapping mapping : orEmpty(request.planItemMappings())) {
            String from = mapping.from().trim();
            String action = mapping.action() == null ? null
                    : mapping.action().trim();
            if (action == null || action.isEmpty()) {
                String to = mapping.to().trim();
                String toPlanItemId = mapping.toPlanItemId() == null
                        || mapping.toPlanItemId().isBlank()
                        ? to : mapping.toPlanItemId().trim();
                builder.addChangePlanItemDefinitionWithNewTargetIdsMapping(
                        new ChangePlanItemDefinitionWithNewTargetIdsMapping(
                                from, toPlanItemId, to));
            } else {
                switch (action) {
                    case "terminate" -> builder
                            .addTerminatePlanItemDefinitionMapping(
                                    PlanItemDefinitionMappingBuilder
                                            .createTerminatePlanItemDefinitionMappingFor(from));
                    case "activate" -> builder
                            .addActivatePlanItemDefinitionMapping(
                                    PlanItemDefinitionMappingBuilder
                                            .createActivatePlanItemDefinitionMappingFor(from));
                    case "moveToAvailable" -> builder
                            .addMoveToAvailablePlanItemDefinitionMapping(
                                    PlanItemDefinitionMappingBuilder
                                            .createMoveToAvailablePlanItemDefinitionMappingFor(from));
                    case "waitingForRepetition" -> builder
                            .addWaitingForRepetitionPlanItemDefinitionMapping(
                                    PlanItemDefinitionMappingBuilder
                                            .createWaitingForRepetitionPlanItemDefinitionMappingFor(from));
                    case "removeWaitingForRepetition" -> builder
                            .removeWaitingForRepetitionPlanItemDefinitionMapping(
                                    PlanItemDefinitionMappingBuilder
                                            .createRemoveWaitingForRepetitionPlanItemDefinitionMappingFor(from));
                    default -> throw HubException.invalid(
                            "unknown plan item mapping action");
                }
            }
        }
        if (request.variables() != null
                && !request.variables().isEmpty()) {
            builder.withCaseInstanceVariables(request.variables());
        }
        return builder;
    }

    /** Migration variables are also set explicitly after the move
     * so they persist even where the engine only exposes them
     * during migration; a case/process that completed as part of
     * the migration has nothing left to set. */
    private void applyVariables(Context context, Request request) {
        if (request.variables() == null
                || request.variables().isEmpty()) {
            return;
        }
        try {
            if (HubConstants.TYPE_PROCESS.equals(context.kind())) {
                if (runtimeService.createProcessInstanceQuery()
                        .processInstanceId(context.id())
                        .singleResult() != null) {
                    runtimeService.setVariables(context.id(),
                            request.variables());
                }
            } else if (cmmnRuntimeService.createCaseInstanceQuery()
                    .caseInstanceId(context.id())
                    .singleResult() != null) {
                cmmnRuntimeService.setVariables(context.id(),
                        request.variables());
            }
        } catch (FlowableException e) {
            throw HubException.conflict(
                    "Instance migrated but variables could not be "
                            + "set; reload the instance");
        }
    }

    // --- bodies / helpers ----------------------------------------------

    private Map<String, Object> resultBody(Context context,
                                           boolean alreadyMigrated) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", context.kind());
        body.put("id", context.id());
        body.put("alreadyMigrated", alreadyMigrated);
        // Re-read the instance so the response is the real state,
        // not the requested target (reported = real).
        if (HubConstants.TYPE_PROCESS.equals(context.kind())) {
            ProcessInstance after = runtimeService
                    .createProcessInstanceQuery()
                    .processInstanceId(context.id()).singleResult();
            if (after != null) {
                body.put("definitionId",
                        after.getProcessDefinitionId());
                body.put("definitionKey",
                        after.getProcessDefinitionKey());
                body.put("definitionVersion",
                        after.getProcessDefinitionVersion());
                body.put("status", after.isSuspended()
                        ? HubConstants.STATUS_SUSPENDED
                        : HubConstants.STATUS_RUNNING);
                return body;
            }
            HistoricProcessInstance historic = historyService
                    .createHistoricProcessInstanceQuery()
                    .processInstanceId(context.id()).singleResult();
            body.put("definitionId", historic == null
                    ? context.toDefinitionId()
                    : historic.getProcessDefinitionId());
            body.put("definitionKey", context.toKey());
            body.put("definitionVersion", historic == null
                    ? context.toVersion()
                    : historic.getProcessDefinitionVersion());
            body.put("status", HubConstants.STATUS_COMPLETED);
            return body;
        }
        CaseInstance after = cmmnRuntimeService
                .createCaseInstanceQuery()
                .caseInstanceId(context.id()).singleResult();
        if (after != null) {
            body.put("definitionId", after.getCaseDefinitionId());
            body.put("definitionKey", after.getCaseDefinitionKey());
            body.put("definitionVersion",
                    after.getCaseDefinitionVersion());
            body.put("status", HubConstants.STATUS_RUNNING);
            return body;
        }
        HistoricCaseInstance historic = cmmnHistoryService
                .createHistoricCaseInstanceQuery()
                .caseInstanceId(context.id()).singleResult();
        body.put("definitionId", historic == null
                ? context.toDefinitionId()
                : historic.getCaseDefinitionId());
        body.put("definitionKey", context.toKey());
        body.put("definitionVersion", historic == null
                ? context.toVersion()
                : historic.getCaseDefinitionVersion());
        body.put("status", HubConstants.STATUS_COMPLETED);
        return body;
    }

    private List<Map<String, Object>> stateErrors(Context context) {
        if (context.finished()) {
            return List.of(error("HUB_INSTANCE_FINISHED",
                    "Instance has already finished and cannot be "
                            + "migrated"));
        }
        if (context.suspended()) {
            return List.of(error(HubConstants.ERR_INSTANCE_SUSPENDED,
                    "Instance is suspended; activate it before "
                            + "migrating"));
        }
        return List.of();
    }

    private Map<String, Object> definitionView(String id, String key,
                                               Integer version,
                                               String name) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("definitionId", id);
        view.put("definitionKey", key);
        view.put("definitionVersion", version);
        view.put("definitionName", name);
        return view;
    }

    private Map<String, Object> error(String code, String message) {
        Map<String, Object> error = new LinkedHashMap<>();
        error.put("code", code);
        String text = message == null ? "Migration is not valid"
                : message.trim();
        error.put("message", text.length() > 500
                ? text.substring(0, 500) : text);
        return error;
    }

    private List<Mapping> orEmpty(List<Mapping> mappings) {
        return mappings == null ? List.of() : mappings;
    }

    private int mappingCount(Request request) {
        return request == null ? 0
                : orEmpty(request.activityMappings()).size()
                        + orEmpty(request.planItemMappings()).size();
    }

    /** Audit names only, never variable values. */
    private String variableNamesDetail(Request request) {
        if (request == null || request.variables() == null
                || request.variables().isEmpty()) {
            return "";
        }
        return " variables=" + String.join(",",
                new LinkedHashSet<>(request.variables().keySet()));
    }

    private String reasonDetail(Request request) {
        return request == null || request.reason() == null
                || request.reason().isBlank() ? ""
                : " reason=" + request.reason().trim();
    }

    private String text(String value) {
        return value == null ? "" : value.trim();
    }
}
