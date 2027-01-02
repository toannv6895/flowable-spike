package com.example.spike.form.application;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.audit.api.AuditTrail;
import com.example.spike.dataobject.api.DataObjectException;
import com.example.spike.dataobject.api.DataObjectInstance;
import com.example.spike.dataobject.api.DataObjectInstanceService;
import com.example.spike.dataobject.api.GridDataQuery;
import com.example.spike.form.api.FormException;
import com.example.spike.form.domain.ErrorCodes;
import com.example.spike.form.domain.GridTypes;
import com.example.spike.form.domain.ProblemIds;
import com.example.spike.kernel.context.CurrentUserContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Batch cell edit and master-detail save for data-object grids, in
 * ONE transaction: every row is resolved and version-checked
 * before the first write, then all writes join the caller's
 * transaction, so any failure rolls the whole batch back.
 *
 * <p>Optimistic lock: each edit carries the {@code version} the
 * client saw (query-table rows expose it); a mismatch is a 409
 * listing every conflicting row, with nothing written. Writes are
 * version-conditional (updateExpected/deleteExpected) inside the
 * single batch transaction — no per-row REQUIRES_NEW — so a race
 * loser rolls the whole batch back: no lost update, no partial
 * commit (QA Q2 S3). Rows write in id order (deterministic lock
 * order). Service-backed definitions have no version column to
 * condition on (documented partial in the instance service).
 *
 * <p>Fail-closed: unknown definition / row outside the tenant /
 * detail row not belonging to the master all reject the batch;
 * allowedGroups is enforced by the data-object service on every
 * read and write. Writes require an authenticated user (controller).
 */
@Service
public class GridBatchEditService {

    private final DataObjectInstanceService instances;
    private final CurrentUserContext userContext;
    private final AuditTrail auditTrail;
    private final org.springframework.beans.factory.ObjectProvider<
            GridDataQuery> gridQuery;
    private final org.springframework.transaction.PlatformTransactionManager txManager;

    public GridBatchEditService(DataObjectInstanceService instances,
                                CurrentUserContext userContext,
                                AuditTrail auditTrail,
                                org.springframework.beans.factory.ObjectProvider<
                                        GridDataQuery> gridQuery,
                                org.springframework.transaction.PlatformTransactionManager txManager) {
        this.instances = instances;
        this.userContext = userContext;
        this.auditTrail = auditTrail;
        this.gridQuery = gridQuery;
        this.txManager = txManager;
    }

    /**
     * One row write inside the batch transaction. A version race
     * (409 from the conditional write, optimistic-lock flush
     * failure, or a deadlock loser) becomes a clean 409 conflicts[]
     * and propagates, rolling back every earlier row of the batch.
     */
    private DataObjectInstance writeRow(
            java.util.function.Supplier<DataObjectInstance> write,
            PlannedEdit edit, String scope, String definitionKey) {
        try {
            return write.get();
        } catch (DataObjectException e) {
            if (e.getStatus() == 409 && edit != null) {
                throw raceConflict(edit, scope);
            }
            throw e;
        } catch (org.springframework.orm.ObjectOptimisticLockingFailureException
                | jakarta.persistence.OptimisticLockException
                | org.springframework.dao.PessimisticLockingFailureException e) {
            if (edit != null) {
                throw raceConflict(edit, scope);
            }
            throw e;
        }
    }

    private void deleteRow(Runnable delete, PlannedEdit edit, String scope) {
        try {
            delete.run();
        } catch (DataObjectException e) {
            if (e.getStatus() == 409 && edit != null) {
                throw raceConflict(edit, scope);
            }
            throw e;
        } catch (org.springframework.orm.ObjectOptimisticLockingFailureException
                | jakarta.persistence.OptimisticLockException
                | org.springframework.dao.PessimisticLockingFailureException e) {
            if (edit != null) {
                throw raceConflict(edit, scope);
            }
            throw e;
        }
    }

    private FormException raceConflict(PlannedEdit edit, String scope) {
        Map<String, Object> conflict = new LinkedHashMap<>();
        conflict.put("id", edit.current().id());
        conflict.put("expectedVersion", edit.current().version());
        conflict.put("currentVersion", null);
        if (scope != null) {
            conflict.put("scope", scope);
        }
        conflict.put("current", null);
        conflict.put("diff", List.of());
        return new FormException(GridTypes.VERSION_CONFLICT, 409,
                ProblemIds.INVALID_QUERY,
                "Dòng dữ liệu đã thay đổi từ lúc đọc, chưa lưu thay đổi nào",
                Map.of("conflicts", List.of(conflict)));
    }

    private List<PlannedEdit> byId(List<PlannedEdit> edits) {
        return edits.stream()
                .sorted(java.util.Comparator.comparingLong(
                        e -> e.current().id()))
                .toList();
    }

    private record PlannedEdit(DataObjectInstance current, ObjectNode mergedData,
                               int rowIndex, Set<String> changedFields,
                               boolean conflicted) {
        PlannedEdit(DataObjectInstance current, ObjectNode mergedData,
                    int rowIndex, Set<String> changedFields) {
            this(current, mergedData, rowIndex, changedFields, false);
        }
        PlannedEdit(DataObjectInstance current, ObjectNode mergedData) {
            this(current, mergedData, 0, Set.of(), false);
        }
    }

    /**
     * {@code {definitionKey, edits:[{id, version, changes}],
     * creates?:[data], deletes?:[{id, version}]}}.
     */
    @Transactional
    public Map<String, Object> batchEdit(String userId, String tenantId,
                                         Set<String> groups, JsonNode body) {
        String definitionKey = requireDefinitionKey(body);
        return withContext(userId, tenantId, groups, () -> {
            List<DataObjectInstance> existing = listAll(definitionKey);
            var policy = policy(definitionKey);
            List<Map<String, Object>> conflicts = new ArrayList<>();
            List<PlannedEdit> edits = planEdits(definitionKey, existing,
                    body.get("edits"), false, null, conflicts, policy);
            List<PlannedEdit> deletes = planDeletes(definitionKey, existing,
                    body.get("deletes"), null, conflicts, policy);
            List<ObjectNode> creates = planCreates(body.get("creates"));
            GridSchemaValidator validator = validate(definitionKey, edits,
                    creates, null);
            throwIfInvalid(validator, conflicts);

            Map<Long, ObjectNode> savedById = new LinkedHashMap<>();
            for (PlannedEdit edit : byId(edits)) {
                if (edit.conflicted()) {
                    continue;
                }
                DataObjectInstance saved = writeRow(
                        () -> instances.guardedWrite(
                                edit.changedFields(),
                                () -> instances.updateExpected(
                                        definitionKey,
                                        edit.current().id(),
                                        edit.mergedData(),
                                        edit.current().version())),
                        edit, null, definitionKey);
                savedById.put(edit.current().id(),
                        rowView(definitionKey, saved, policy));
            }
            ArrayNode updated = GridRowValues.MAPPER.createArrayNode();
            for (PlannedEdit edit : edits) {
                ObjectNode row = savedById.get(edit.current().id());
                if (row != null) {
                    updated.add(row);
                }
            }
            ArrayNode created = GridRowValues.MAPPER.createArrayNode();
            for (ObjectNode data : creates) {
                created.add(rowView(definitionKey,
                        instances.create(definitionKey, data), policy));
            }
            for (PlannedEdit delete : byId(deletes)) {
                deleteRow(() -> instances.deleteExpected(definitionKey,
                        delete.current().id(), delete.current().version()),
                        delete, null);
            }
            audit(userId, tenantId, "grid.batch-edit", definitionKey,
                    "updated=" + edits.size() + " created=" + creates.size()
                            + " deleted=" + deletes.size()
                            + " fields=" + changedFieldNames(edits));
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("updated", updated);
            out.put("created", created);
            out.put("deletedCount", deletes.size());
            if (validator.hasWarnings()) {
                out.put("warnings", validator.warningMaps());
            }
            return out;
        });
    }

    /**
     * {@code {master:{definitionKey, id, version, changes},
     * detail:{definitionKey, parentField, creates?, updates?,
     * deletes?}}} — master and all detail rows commit or roll back
     * together. Detail creates get {@code parentField} forced to
     * the master id; detail updates/deletes must already belong to
     * the master.
     */
    @Transactional
    public Map<String, Object> masterDetail(String userId, String tenantId,
                                            Set<String> groups, JsonNode body) {
        JsonNode master = body == null ? null : body.get("master");
        JsonNode detail = body == null ? null : body.get("detail");
        if (master == null || !master.isObject()
                || detail == null || !detail.isObject()) {
            throw GridRowValues.invalid(
                    "master-detail requires {master:{...}, detail:{...}}");
        }
        String masterKey = requireDefinitionKey(master);
        String detailKey = requireDefinitionKey(detail);
        String parentField = GridRowValues.requireField(
                GridRowValues.text(detail, "parentField"), "parentField");
        return withContext(userId, tenantId, groups, () -> {
            List<DataObjectInstance> masters = listAll(masterKey);
            var masterPolicy = policy(masterKey);
            boolean masterChanged = master.get("changes") != null
                    && master.get("changes").isObject()
                    && !master.get("changes").isEmpty();
            List<Map<String, Object>> conflicts = new ArrayList<>();
            List<PlannedEdit> masterPlanned = planEdits(masterKey, masters,
                    singleEditArray(master), !masterChanged, "master",
                    conflicts, masterPolicy);
            if (masterPlanned.isEmpty()) {
                throwIfInvalid(new GridSchemaValidator(), conflicts);
                throw GridRowValues.invalid("master row not found");
            }
            PlannedEdit masterEdit = masterPlanned.get(0);
            String masterIdText = String.valueOf(masterEdit.current().id());

            List<DataObjectInstance> details = listAll(detailKey);
            var detailPolicy = policy(detailKey);
            List<PlannedEdit> detailEdits = planEdits(detailKey, details,
                    detail.get("updates"), false, "detail", conflicts,
                    detailPolicy);
            List<PlannedEdit> detailDeletes = planDeletes(detailKey, details,
                    detail.get("deletes"), "detail", conflicts,
                    detailPolicy);
            // QA Q2 vong 5: khoa suy tu truong taint khong dung de
            // khop belonging/parent cho non-steward (oracle + lo gia
            // tri qua detail creates); chi numeric id + khoa sach.
            Set<String> masterIds = new java.util.HashSet<>(List.of(masterIdText));
            if (masterEdit.current().externalId() != null
                    && !externalTainted(masterPolicy)) {
                masterIds.add(masterEdit.current().externalId());
            }
            if (masterEdit.current().businessKey() != null
                    && !businessTainted(masterPolicy)) {
                masterIds.add(masterEdit.current().businessKey());
            }
            if (usableIdText(masterPolicy, masterEdit.current()) != null) {
                masterIds.add(usableIdText(masterPolicy,
                        masterEdit.current()));
            }
            for (PlannedEdit planned : concat(detailEdits, detailDeletes)) {
                String parent = GridRowValues.bucketText(GridRowValues.path(
                        dataOf(planned.current()), parentField));
                if (parent == null || !masterIds.contains(parent)) {
                    throw new FormException(ErrorCodes.FORBIDDEN, 403,
                            ProblemIds.INVALID_QUERY,
                            "detail row does not belong to the master row");
                }
            }
            // parentField giu khoa nghiep vu cua master (id text) neu
            // co, de truy van con theo khoa do van khop sau khi luu.
            String parentValue = usableIdText(masterPolicy,
                    masterEdit.current()) != null
                    ? usableIdText(masterPolicy, masterEdit.current())
                    : masterIdText;
            List<ObjectNode> detailCreates = planCreates(detail.get("creates"));
            detailCreates.forEach(data -> data.put(parentField, parentValue));
            GridSchemaValidator validator = new GridSchemaValidator();
            validateInto(validator, masterKey,
                    masterChanged ? List.of(masterEdit) : List.of(),
                    List.of(), "master");
            validateInto(validator, detailKey, detailEdits, detailCreates,
                    "detail");
            throwIfInvalid(validator, conflicts);

            DataObjectInstance savedMaster = masterChanged
                    ? writeRow(() -> instances.guardedWrite(
                            masterEdit.changedFields(),
                            () -> instances.updateExpected(masterKey,
                                    masterEdit.current().id(),
                                    masterEdit.mergedData(),
                                    masterEdit.current().version())),
                            masterEdit, "master", masterKey)
                    : masterEdit.current();
            Map<Long, ObjectNode> savedDetails = new LinkedHashMap<>();
            for (PlannedEdit edit : byId(detailEdits)) {
                ObjectNode merged = edit.mergedData();
                merged.put(parentField, parentValue);
                DataObjectInstance saved = writeRow(
                        () -> instances.guardedWrite(
                                edit.changedFields(),
                                () -> instances.updateExpected(detailKey,
                                        edit.current().id(), merged,
                                        edit.current().version())),
                        edit, "detail", detailKey);
                savedDetails.put(edit.current().id(),
                        rowView(detailKey, saved, detailPolicy));
            }
            ArrayNode updatedDetails = GridRowValues.MAPPER.createArrayNode();
            for (PlannedEdit edit : detailEdits) {
                ObjectNode row = savedDetails.get(edit.current().id());
                if (row != null) {
                    updatedDetails.add(row);
                }
            }
            ArrayNode createdDetails = GridRowValues.MAPPER.createArrayNode();
            for (ObjectNode data : detailCreates) {
                createdDetails.add(rowView(detailKey,
                        instances.create(detailKey, data), detailPolicy));
            }
            for (PlannedEdit delete : byId(detailDeletes)) {
                deleteRow(() -> instances.deleteExpected(detailKey,
                        delete.current().id(), delete.current().version()),
                        delete, "detail");
            }
            audit(userId, tenantId, "grid.master-detail",
                    masterKey + "/" + detailKey,
                    "master=" + masterIdText + " detailUpdated="
                            + detailEdits.size() + " detailCreated="
                            + detailCreates.size() + " detailDeleted="
                            + detailDeletes.size());
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("master", rowView(masterKey, savedMaster, masterPolicy));
            out.put("detailUpdated", updatedDetails);
            out.put("detailCreated", createdDetails);
            out.put("detailDeletedCount", detailDeletes.size());
            if (validator.hasWarnings()) {
                out.put("warnings", validator.warningMaps());
            }
            return out;
        });
    }

    // ---------- planning (validate everything before any write) ----------

    private ArrayNode singleEditArray(JsonNode master) {
        ArrayNode array = GridRowValues.MAPPER.createArrayNode();
        ObjectNode edit = array.addObject();
        edit.set("id", master.get("id"));
        edit.set("version", master.get("version"));
        edit.set("changes", master.get("changes"));
        if (master.get("previous") != null) {
            edit.set("previous", master.get("previous"));
        }
        return array;
    }

    private List<PlannedEdit> planEdits(String definitionKey,
                                        List<DataObjectInstance> existing,
                                        JsonNode editsNode,
                                        boolean allowEmptyChanges,
                                        String scope,
                                        List<Map<String, Object>> conflicts,
                                        DataObjectInstanceService
                                                .BatchResolvePolicy policy) {
        List<PlannedEdit> planned = new ArrayList<>();
        if (editsNode == null || editsNode.isNull()) {
            return planned;
        }
        if (!editsNode.isArray() || editsNode.size() > GridTypes.MAX_BATCH_EDITS) {
            throw GridRowValues.invalid("edits must be an array of at most "
                    + GridTypes.MAX_BATCH_EDITS);
        }
        int rowIndex = 0;
        for (JsonNode edit : editsNode) {
            int currentRow = rowIndex++;
            DataObjectInstance current = resolve(existing, edit, scope,
                    conflicts, definitionKey, policy);
            boolean conflicted = current == null;
            if (conflicted) {
                current = findIgnoringVersion(existing, edit, policy);
                if (current == null) {
                    continue;
                }
            }
            JsonNode changes = edit.get("changes");
            if (changes == null || !changes.isObject()
                    || (changes.isEmpty() && !allowEmptyChanges)) {
                throw GridRowValues.invalid("each edit requires non-empty changes");
            }
            // previous (gia tri client da thay) phai khop hien tai:
            // lech = nguoi khac da sua o do, 409 khong ghi gi.
            JsonNode previous = edit.get("previous");
            if (previous != null && previous.isObject()) {
                ObjectNode currentData = dataOf(current);
                var fields = previous.properties().iterator();
                boolean stale = false;
                while (fields.hasNext()) {
                    var field = fields.next();
                    // QA Q2 vong 5: previous truong taint cua
                    // non-steward bo qua so sanh moi gia tri (dung/
                    // sai/*** deu nhu nhau, khong oracle doan-xac-
                    // nhan; client masked gui *** van luu duoc).
                    if (!policy.steward() && (policy.maskAll()
                            || policy.taintedFields()
                                    .contains(field.getKey()))) {
                        continue;
                    }
                    JsonNode now = currentData.get(field.getKey());
                    JsonNode seen = field.getValue();
                    boolean equal;
                    if (now == null || now.isNull()) {
                        equal = seen == null || seen.isNull();
                    } else if (seen == null || seen.isNull()) {
                        equal = false;
                    } else if (now.isNumber() && seen.isNumber()) {
                        equal = now.decimalValue()
                                .compareTo(seen.decimalValue()) == 0;
                    } else {
                        equal = now.asString().equals(seen.asString());
                    }
                    if (!equal) {
                        stale = true;
                        break;
                    }
                }
                if (stale) {
                    conflicts.add(conflict(edit, current, scope,
                            definitionKey, policy));
                    conflicted = true;
                }
            }
            ObjectNode merged = dataOf(current);
            if (changes.isObject()) {
                changes.properties().forEach(e -> merged.set(e.getKey(),
                        e.getValue().deepCopy()));
            }
            Set<String> changed = new java.util.LinkedHashSet<>();
            if (changes.isObject()) {
                changes.propertyNames().forEach(changed::add);
            }
            planned.add(new PlannedEdit(current, merged, currentRow, changed, conflicted));
        }
        return planned;
    }

    private DataObjectInstance findIgnoringVersion(
            List<DataObjectInstance> existing, JsonNode edit,
            DataObjectInstanceService.BatchResolvePolicy policy) {
        String idText = edit.get("id").asString();
        for (DataObjectInstance instance : existing) {
            if (idText.equals(String.valueOf(instance.id()))) {
                return instance;
            }
        }
        for (DataObjectInstance instance : existing) {
            if (matchesAlternateKey(policy, instance, idText)) {
                return instance;
            }
        }
        return null;
    }

    // ---------- QA Q2 vong 5: resolve/previous theo taint ----------

    private DataObjectInstanceService.BatchResolvePolicy policy(
            String definitionKey) {
        var policy = instances.batchResolvePolicy(definitionKey);
        return policy == null
                ? new DataObjectInstanceService.BatchResolvePolicy(
                        true, false, Set.of(), null, null)
                : policy;
    }

    private static boolean externalTainted(
            DataObjectInstanceService.BatchResolvePolicy policy) {
        return !policy.steward() && (policy.maskAll()
                || (policy.externalIdField() != null
                        && policy.taintedFields()
                                .contains(policy.externalIdField())));
    }

    private static boolean businessTainted(
            DataObjectInstanceService.BatchResolvePolicy policy) {
        return !policy.steward() && (policy.maskAll()
                || (policy.lookupKeyField() != null
                        && policy.taintedFields()
                                .contains(policy.lookupKeyField())));
    }

    private static boolean idFieldTainted(
            DataObjectInstanceService.BatchResolvePolicy policy) {
        return !policy.steward() && (policy.maskAll()
                || policy.taintedFields().contains("id"));
    }

    /**
     * Khoa thay the (externalId/businessKey/data.id) chi khop khi
     * truong nguon khong taint doi voi non-steward; steward giu
     * nguyen. Khong khop = nhu id khong ton tai (conflict
     * current=null dong nhat dung/sai, khong oracle).
     */
    private boolean matchesAlternateKey(
            DataObjectInstanceService.BatchResolvePolicy policy,
            DataObjectInstance instance, String idText) {
        if (policy.steward()) {
            return idText.equals(instance.externalId())
                    || idText.equals(instance.businessKey())
                    || idText.equals(idText(instance));
        }
        return (!externalTainted(policy)
                        && idText.equals(instance.externalId()))
                || (!businessTainted(policy)
                        && idText.equals(instance.businessKey()))
                || usableIdText(policy, instance) != null
                        && idText.equals(usableIdText(policy, instance));
    }

    /**
     * data.id dung lam khoa/parent duoc khi khong taint va khong
     * trung gia tri externalId/businessKey suy tu truong taint.
     */
    private String usableIdText(
            DataObjectInstanceService.BatchResolvePolicy policy,
            DataObjectInstance instance) {
        String value = idText(instance);
        if (value == null || policy.steward()) {
            return value;
        }
        if (idFieldTainted(policy)
                || (externalTainted(policy)
                        && value.equals(instance.externalId()))
                || (businessTainted(policy)
                        && value.equals(instance.businessKey()))) {
            return null;
        }
        return value;
    }

    private List<PlannedEdit> planDeletes(String definitionKey,
                                          List<DataObjectInstance> existing,
                                          JsonNode deletesNode, String scope,
                                          List<Map<String, Object>> conflicts,
                                          DataObjectInstanceService
                                                  .BatchResolvePolicy policy) {
        List<PlannedEdit> planned = new ArrayList<>();
        if (deletesNode == null || deletesNode.isNull()) {
            return planned;
        }
        if (!deletesNode.isArray()
                || deletesNode.size() > GridTypes.MAX_BATCH_EDITS) {
            throw GridRowValues.invalid("deletes must be an array of at most "
                    + GridTypes.MAX_BATCH_EDITS);
        }
        for (JsonNode delete : deletesNode) {
            DataObjectInstance current = resolve(existing, delete, scope,
                    conflicts, definitionKey, policy);
            if (current != null) {
                planned.add(new PlannedEdit(current, null));
            }
        }
        return planned;
    }

    private List<ObjectNode> planCreates(JsonNode createsNode) {
        List<ObjectNode> creates = new ArrayList<>();
        if (createsNode == null || createsNode.isNull()) {
            return creates;
        }
        if (!createsNode.isArray()
                || createsNode.size() > GridTypes.MAX_DETAIL_ROWS) {
            throw GridRowValues.invalid("creates must be an array of at most "
                    + GridTypes.MAX_DETAIL_ROWS + " objects");
        }
        for (JsonNode entry : createsNode) {
            if (entry == null || !entry.isObject()) {
                throw GridRowValues.invalid("creates entries must be objects");
            }
            creates.add((ObjectNode) entry.deepCopy());
        }
        return creates;
    }

    /**
     * Resolve by instance id, externalId or businessKey within the
     * tenant snapshot; version must match exactly. Missing row and
     * stale version are both conflicts (no existence oracle across
     * tenants: the snapshot is already tenant-scoped).
     */
    private DataObjectInstance resolve(List<DataObjectInstance> existing,
                                       JsonNode edit, String scope,
                                       List<Map<String, Object>> conflicts,
                                       String definitionKey,
                                       DataObjectInstanceService
                                               .BatchResolvePolicy policy) {
        if (edit == null || !edit.isObject() || edit.get("id") == null
                || edit.get("id").isNull()) {
            throw GridRowValues.invalid("each edit/delete requires an id");
        }
        String idText = edit.get("id").asString();
        JsonNode versionNode = edit.get("version");
        if (versionNode == null || !versionNode.isIntegralNumber()) {
            throw GridRowValues.invalid(
                    "each edit/delete requires the row version it saw");
        }
        // Numeric id truoc (khoa duy nhat non-steward duoc dung khi
        // khoa thay the suy tu truong taint), khoa thay the sau va
        // chi khi nguon sach/steward (QA Q2 vong 5).
        for (DataObjectInstance instance : existing) {
            if (idText.equals(String.valueOf(instance.id()))) {
                if (instance.version() != versionNode.asInt()) {
                    conflicts.add(conflict(edit, instance, scope,
                            definitionKey, policy));
                    return null;
                }
                return instance;
            }
        }
        for (DataObjectInstance instance : existing) {
            if (matchesAlternateKey(policy, instance, idText)) {
                if (instance.version() != versionNode.asInt()) {
                    conflicts.add(conflict(edit, instance, scope,
                            definitionKey, policy));
                    return null;
                }
                return instance;
            }
        }
        conflicts.add(conflict(edit, null, scope, definitionKey, policy));
        return null;
    }

    /** Q2 S2 structured conflict: current row + per-field diff. */
    private Map<String, Object> conflict(JsonNode edit,
                                         DataObjectInstance current,
                                         String scope, String definitionKey,
                                         DataObjectInstanceService
                                                 .BatchResolvePolicy policy) {
        Map<String, Object> conflict = new LinkedHashMap<>();
        JsonNode idNode = edit.get("id");
        conflict.put("id", idNode != null && idNode.isNumber()
                ? idNode.asLong() : idNode == null ? null : idNode.asString());
        JsonNode versionNode = edit.get("version");
        conflict.put("expectedVersion",
                versionNode == null ? null : versionNode.asInt());
        conflict.put("currentVersion",
                current == null ? null : current.version());
        if (scope != null) {
            conflict.put("scope", scope);
        }
        if (current == null) {
            conflict.put("current", null);
            conflict.put("diff", List.of());
            return conflict;
        }
        ObjectNode currentRow = rowView(definitionKey, current, policy);
        conflict.put("current", currentRow);
        List<Map<String, Object>> diff = new ArrayList<>();
        JsonNode changes = edit.get("changes");
        if (changes != null && changes.isObject()) {
            changes.properties().forEach(entry -> {
                JsonNode currentValue = currentRow.get(entry.getKey());
                if (currentValue == null
                        || !currentValue.equals(entry.getValue())) {
                    Map<String, Object> fieldDiff = new LinkedHashMap<>();
                    fieldDiff.put("field", entry.getKey());
                    fieldDiff.put("submitted", entry.getValue());
                    fieldDiff.put("current", currentValue);
                    diff.add(fieldDiff);
                }
            });
        }
        conflict.put("diff", diff);
        return conflict;
    }

    private GridSchemaValidator validate(String definitionKey,
                                         List<PlannedEdit> edits,
                                         List<ObjectNode> creates,
                                         String scope) {
        GridSchemaValidator validator = new GridSchemaValidator();
        validateInto(validator, definitionKey, edits, creates, scope);
        return validator;
    }

    private void validateInto(GridSchemaValidator validator,
                              String definitionKey, List<PlannedEdit> edits,
                              List<ObjectNode> creates, String scope) {
        GridDataQuery query = gridQuery.getIfAvailable();
        if (query == null) {
            return;
        }
        GridDataQuery.Schema schema;
        try {
            schema = query.schema(definitionKey);
        } catch (RuntimeException e) {
            return;
        }
        for (PlannedEdit edit : edits) {
            validator.validateRow(schema, edit.rowIndex(),
                    edit.current().id(), edit.mergedData(),
                    edit.changedFields(), scope);
        }
        for (int i = 0; i < creates.size(); i++) {
            Set<String> changed = new java.util.LinkedHashSet<>();
            creates.get(i).propertyNames().forEach(changed::add);
            validator.validateRow(schema, i, null, creates.get(i), changed,
                    scope);
        }
    }

    /** Validation errors win over conflicts; both are reported. */
    private void throwIfInvalid(GridSchemaValidator validator,
                                List<Map<String, Object>> conflicts) {
        if (validator.hasErrors()) {
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("errors", validator.errorMaps());
            details.put("warnings", validator.warningMaps());
            if (!conflicts.isEmpty()) {
                details.put("conflicts", conflicts);
            }
            throw new FormException(GridTypes.VALIDATION, 400,
                    ProblemIds.INVALID_QUERY,
                    "Dữ liệu chưa hợp lệ, chưa lưu thay đổi nào", details);
        }
        if (!conflicts.isEmpty()) {
            throw new FormException(GridTypes.VERSION_CONFLICT, 409,
                    ProblemIds.INVALID_QUERY,
                    "Dòng dữ liệu đã thay đổi từ lúc đọc, chưa lưu thay đổi nào",
                    Map.of("conflicts", conflicts,
                            "warnings", validator.warningMaps()));
        }
    }

    private String changedFieldNames(List<PlannedEdit> edits) {
        Set<String> names = new java.util.TreeSet<>();
        edits.forEach(edit -> names.addAll(edit.changedFields()));
        return String.join(",", names);
    }

    private String idText(DataObjectInstance instance) {
        JsonNode id = dataOf(instance).get("id");
        return id == null || id.isNull() ? null : id.asString();
    }

    private ObjectNode dataOf(DataObjectInstance instance) {
        return instance.data() != null && instance.data().isObject()
                ? (ObjectNode) instance.data().deepCopy()
                : GridRowValues.MAPPER.createObjectNode();
    }

    private ObjectNode rowView(String definitionKey,
                               DataObjectInstance instance,
                               DataObjectInstanceService
                                       .BatchResolvePolicy policy) {
        ObjectNode row = dataOf(instance);
        // Server-side ABAC mask (S9): sensitive fields never leave
        // unmasked in batch/conflict responses either.
        GridDataQuery query = gridQuery.getIfAvailable();
        if (query != null && definitionKey != null) {
            try {
                for (GridDataQuery.Field field
                        : query.schema(definitionKey).fields()) {
                    if (field.masked() && row.has(field.field())) {
                        row.put(field.field(), "***");
                    }
                }
            } catch (RuntimeException ignored) {
                // schema unavailable: keep legacy row shape
            }
        }
        // Mask theo taint policy ke ca khi schema khong khai masked
        // (creates/conflict/batch response khong lo sensitive).
        if (policy != null && !policy.steward()) {
            if (policy.maskAll()) {
                row.propertyNames().forEach(field -> {
                    if (!"id".equals(field)
                            && !"version".equals(field)) {
                        row.put(field, "***");
                    }
                });
            } else {
                policy.taintedFields().forEach(field -> {
                    if (row.has(field)) {
                        row.put(field, "***");
                    }
                });
            }
        }
        if (!row.has("id")) {
            row.put("id", instance.id());
        }
        row.put("version", instance.version());
        return row;
    }

    private String requireDefinitionKey(JsonNode body) {
        String key = GridRowValues.text(body, "definitionKey");
        if (key == null || key.isBlank()) {
            throw GridRowValues.invalid("definitionKey is required");
        }
        return key.trim();
    }

    private List<DataObjectInstance> listAll(String definitionKey) {
        try {
            return instances.listAll(definitionKey);
        } catch (DataObjectException e) {
            throw new FormException(e.getStatus() == 404
                    ? ErrorCodes.DATASOURCE_NOT_FOUND : ErrorCodes.QUERY_INVALID,
                    e.getStatus(), ProblemIds.INVALID_QUERY, e.getMessage());
        }
    }

    private List<PlannedEdit> concat(List<PlannedEdit> a, List<PlannedEdit> b) {
        List<PlannedEdit> all = new ArrayList<>(a);
        all.addAll(b);
        return all;
    }

    private void audit(String userId, String tenantId, String action,
                       String resourceId, String detail) {
        auditTrail.recordInCallerTransaction(AuditTrail.AuditEvent.user(
                tenantId, "grid", action, userId, "dataObject", resourceId,
                "success", detail)
                .withContext(AuditTrail.Context.of("form", "grid")));
    }

    private Map<String, Object> withContext(String userId, String tenantId,
                                            Set<String> groups,
                                            java.util.function.Supplier<Map<String, Object>> work) {
        userContext.set(new CurrentUserContext.Principal(userId, tenantId,
                groups == null ? Set.of() : groups));
        try {
            return work.get();
        } catch (DataObjectException e) {
            throw new FormException(e.getStatus() == 404
                    ? ErrorCodes.DATASOURCE_NOT_FOUND : ErrorCodes.QUERY_INVALID,
                    e.getStatus(), ProblemIds.INVALID_QUERY, e.getMessage());
        } finally {
            userContext.clear();
        }
    }
}
