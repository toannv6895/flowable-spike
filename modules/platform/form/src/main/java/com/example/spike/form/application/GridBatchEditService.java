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
 * listing every conflicting row, with nothing written. Known
 * partial: the legacy instance entity has no JPA {@code @Version},
 * so the check-then-write window inside the transaction is not
 * fully race-proof against a concurrent writer that commits
 * between check and write; presence (GridPresenceService) is the
 * cooperative guard until the entity gains a version column.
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

    public GridBatchEditService(DataObjectInstanceService instances,
                                CurrentUserContext userContext,
                                AuditTrail auditTrail) {
        this.instances = instances;
        this.userContext = userContext;
        this.auditTrail = auditTrail;
    }

    private record PlannedEdit(DataObjectInstance current, ObjectNode mergedData) {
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
            List<PlannedEdit> edits = planEdits(definitionKey, existing,
                    body.get("edits"));
            List<PlannedEdit> deletes = planDeletes(existing, body.get("deletes"));
            List<ObjectNode> creates = planCreates(body.get("creates"));

            ArrayNode updated = GridRowValues.MAPPER.createArrayNode();
            for (PlannedEdit edit : edits) {
                DataObjectInstance saved = instances.update(definitionKey,
                        edit.current().id(), edit.mergedData());
                updated.add(rowView(saved));
            }
            ArrayNode created = GridRowValues.MAPPER.createArrayNode();
            for (ObjectNode data : creates) {
                created.add(rowView(instances.create(definitionKey, data)));
            }
            for (PlannedEdit delete : deletes) {
                instances.delete(definitionKey, delete.current().id());
            }
            audit(userId, tenantId, "grid.batch-edit", definitionKey,
                    "updated=" + edits.size() + " created=" + creates.size()
                            + " deleted=" + deletes.size());
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("updated", updated);
            out.put("created", created);
            out.put("deletedCount", deletes.size());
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
            boolean masterChanged = master.get("changes") != null
                    && master.get("changes").isObject()
                    && !master.get("changes").isEmpty();
            PlannedEdit masterEdit = planEdits(masterKey, masters,
                    singleEditArray(master), !masterChanged).get(0);
            String masterIdText = String.valueOf(masterEdit.current().id());

            List<DataObjectInstance> details = listAll(detailKey);
            List<PlannedEdit> detailEdits = planEdits(detailKey, details,
                    detail.get("updates"));
            List<PlannedEdit> detailDeletes = planDeletes(details,
                    detail.get("deletes"));
            Set<String> masterIds = new java.util.HashSet<>(List.of(masterIdText));
            if (masterEdit.current().externalId() != null) {
                masterIds.add(masterEdit.current().externalId());
            }
            if (masterEdit.current().businessKey() != null) {
                masterIds.add(masterEdit.current().businessKey());
            }
            if (idText(masterEdit.current()) != null) {
                masterIds.add(idText(masterEdit.current()));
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
            String parentValue = idText(masterEdit.current()) != null
                    ? idText(masterEdit.current()) : masterIdText;
            List<ObjectNode> detailCreates = planCreates(detail.get("creates"));
            detailCreates.forEach(data -> data.put(parentField, parentValue));

            DataObjectInstance savedMaster = masterChanged
                    ? instances.update(masterKey,
                            masterEdit.current().id(), masterEdit.mergedData())
                    : masterEdit.current();
            ArrayNode updatedDetails = GridRowValues.MAPPER.createArrayNode();
            for (PlannedEdit edit : detailEdits) {
                ObjectNode merged = edit.mergedData();
                merged.put(parentField, parentValue);
                updatedDetails.add(rowView(instances.update(detailKey,
                        edit.current().id(), merged)));
            }
            ArrayNode createdDetails = GridRowValues.MAPPER.createArrayNode();
            for (ObjectNode data : detailCreates) {
                createdDetails.add(rowView(instances.create(detailKey, data)));
            }
            for (PlannedEdit delete : detailDeletes) {
                instances.delete(detailKey, delete.current().id());
            }
            audit(userId, tenantId, "grid.master-detail",
                    masterKey + "/" + detailKey,
                    "master=" + masterIdText + " detailUpdated="
                            + detailEdits.size() + " detailCreated="
                            + detailCreates.size() + " detailDeleted="
                            + detailDeletes.size());
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("master", rowView(savedMaster));
            out.put("detailUpdated", updatedDetails);
            out.put("detailCreated", createdDetails);
            out.put("detailDeletedCount", detailDeletes.size());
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
                                        JsonNode editsNode) {
        return planEdits(definitionKey, existing, editsNode, false);
    }

    private List<PlannedEdit> planEdits(String definitionKey,
                                        List<DataObjectInstance> existing,
                                        JsonNode editsNode,
                                        boolean allowEmptyChanges) {
        List<PlannedEdit> planned = new ArrayList<>();
        if (editsNode == null || editsNode.isNull()) {
            return planned;
        }
        if (!editsNode.isArray() || editsNode.size() > GridTypes.MAX_BATCH_EDITS) {
            throw GridRowValues.invalid("edits must be an array of at most "
                    + GridTypes.MAX_BATCH_EDITS);
        }
        List<String> conflicts = new ArrayList<>();
        for (JsonNode edit : editsNode) {
            DataObjectInstance current = resolve(existing, edit, conflicts);
            if (current == null) {
                continue;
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
                    conflicts.add(edit.get("id").asString()
                            + " (previous value changed)");
                    continue;
                }
            }
            ObjectNode merged = dataOf(current);
            if (changes.isObject()) {
                changes.properties().forEach(e -> merged.set(e.getKey(),
                        e.getValue().deepCopy()));
            }
            planned.add(new PlannedEdit(current, merged));
        }
        throwIfConflicts(conflicts);
        return planned;
    }

    private List<PlannedEdit> planDeletes(List<DataObjectInstance> existing,
                                          JsonNode deletesNode) {
        List<PlannedEdit> planned = new ArrayList<>();
        if (deletesNode == null || deletesNode.isNull()) {
            return planned;
        }
        if (!deletesNode.isArray()
                || deletesNode.size() > GridTypes.MAX_BATCH_EDITS) {
            throw GridRowValues.invalid("deletes must be an array of at most "
                    + GridTypes.MAX_BATCH_EDITS);
        }
        List<String> conflicts = new ArrayList<>();
        for (JsonNode delete : deletesNode) {
            DataObjectInstance current = resolve(existing, delete, conflicts);
            if (current != null) {
                planned.add(new PlannedEdit(current, null));
            }
        }
        throwIfConflicts(conflicts);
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
                                       JsonNode edit, List<String> conflicts) {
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
        for (DataObjectInstance instance : existing) {
            if (idText.equals(String.valueOf(instance.id()))
                    || idText.equals(instance.externalId())
                    || idText.equals(instance.businessKey())
                    || idText.equals(idText(instance))) {
                if (instance.version() != versionNode.asInt()) {
                    conflicts.add(idText + " (version " + versionNode.asInt()
                            + " != current " + instance.version() + ")");
                    return null;
                }
                return instance;
            }
        }
        conflicts.add(idText + " (not found)");
        return null;
    }

    private String idText(DataObjectInstance instance) {
        JsonNode id = dataOf(instance).get("id");
        return id == null || id.isNull() ? null : id.asString();
    }

    private void throwIfConflicts(List<String> conflicts) {
        if (!conflicts.isEmpty()) {
            throw new FormException(GridTypes.VERSION_CONFLICT, 409,
                    ProblemIds.INVALID_QUERY,
                    "rows changed since they were read: "
                            + String.join(", ", conflicts));
        }
    }

    private ObjectNode dataOf(DataObjectInstance instance) {
        return instance.data() != null && instance.data().isObject()
                ? (ObjectNode) instance.data().deepCopy()
                : GridRowValues.MAPPER.createObjectNode();
    }

    private ObjectNode rowView(DataObjectInstance instance) {
        ObjectNode row = dataOf(instance);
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
