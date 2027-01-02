package com.example.spike.dataobject.api;

import java.util.List;
import java.util.Map;

import tools.jackson.databind.JsonNode;

/**
 * Public contract of the data object module for instance runtime:
 * internal CRUD/search/lookup with dictionary validation,
 * service-backed delegation, and reference links. Tenant and
 * allowed-groups checks use the caller context, as before. The audit
 * trail is exposed separately through {@link DataObjectAuditTrail}.
 */
public interface DataObjectInstanceService {

    DataObjectInstance create(String definitionKey, JsonNode data);

    DataObjectInstance get(String definitionKey, Long id);

    DataObjectInstance lookup(String definitionKey, String externalId);

    DataObjectInstance.Page search(String definitionKey, String query,
                                   Map<String, String> filters, int page, int size);

    /**
     * Every instance of a definition in the caller's tenant, oldest
     * first, for server-side filtering/sorting callers that need the
     * full set rather than one search page. Same definition existence,
     * allowedGroups and service-backed delegation as {@link #search};
     * the caller is responsible for bounding what it returns to clients.
     */
    List<DataObjectInstance> listAll(String definitionKey);

    DataObjectInstance update(String definitionKey, Long id, JsonNode data);

    /**
     * Write huong nguoi dung khong qua egress REST (grid batch/
     * master-detail): {@code changedFields} la truong client sua
     * tuong minh, payload ghi la ban merge nguyen trang + changes.
     * Non-steward dat gia tri khac "***" vao truong sensitive/taint
     * trong tap nay bi chan 400 (blind-write, QA Q2 vong 4); omit/
     * echo "***" giu gia tri dang luu. Mac dinh chi chay body cho
     * impl khong co du lieu sensitive.
     */
    default <T> T guardedWrite(java.util.Set<String> changedFields,
                               java.util.function.Supplier<T> body) {
        return body.get();
    }

    /**
     * Chinh sach resolve/previous cho grid batch/master-detail
     * (QA Q2 vong 5): caller non-steward chi resolve bang numeric
     * id khi externalId/businessKey suy tu truong taint (khop dung
     * gia tri doan la oracle guess-confirm sensitive, ghi/xoa
     * duoc), va previous cua truong taint bi bo qua khi so sanh
     * (dung/sai/*** deu khong tao oracle, client masked gui
     * previous day du van luu duoc). Steward giu nguyen ngu nghia
     * cu. maskAll = dictionary khai nhung khong giai duoc
     * (fail-closed nhu egress mask).
     */
    record BatchResolvePolicy(boolean steward, boolean maskAll,
                              java.util.Set<String> taintedFields,
                              String externalIdField,
                              String lookupKeyField) {
        public BatchResolvePolicy {
            taintedFields = taintedFields == null
                    ? java.util.Set.of()
                    : java.util.Set.copyOf(taintedFields);
        }
    }

    /** Mac dinh steward (impl khong co du lieu sensitive). */
    default BatchResolvePolicy batchResolvePolicy(String definitionKey) {
        return new BatchResolvePolicy(true, false, java.util.Set.of(),
                null, null);
    }

    void delete(String definitionKey, Long id);

    /**
     * Version-conditional update (QA Q2 S3): the write only lands
     * when the stored version still equals {@code expectedVersion}
     * (the version the caller read); otherwise 409 and nothing is
     * written. Joins the caller's transaction, so a batch of these
     * commits or rolls back as one unit.
     */
    default DataObjectInstance updateExpected(String definitionKey, Long id,
                                              JsonNode data,
                                              int expectedVersion) {
        return update(definitionKey, id, data);
    }

    /** Version-conditional delete; see {@link #updateExpected}. */
    default void deleteExpected(String definitionKey, Long id,
                                int expectedVersion) {
        delete(definitionKey, id);
    }

    /**
     * Truong sensitive/taint cua definition doi voi caller co
     * {@code groups} (QA Q2 vong 3): steward tra tap rong, dictionary
     * khai nhung khong giai duoc tra {@code null} = mask tat ca
     * (fail-closed). Be mat egress ngoai REST (datasource provider)
     * dung de khai masking descriptor khop instance API.
     */
    default java.util.Set<String> taintedFieldNames(
            String tenantId, DataObjectDefinition definition,
            java.util.Set<String> groups) {
        return null;
    }

    DataObjectInstance.IdentityLink addLink(Long instanceId, String linkType,
                                            String targetType, String targetId);

    List<DataObjectInstance.IdentityLink> links(Long instanceId);
}
