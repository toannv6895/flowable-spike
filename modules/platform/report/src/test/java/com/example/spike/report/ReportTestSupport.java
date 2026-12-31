package com.example.spike.report;

import java.lang.reflect.Proxy;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import com.example.spike.audit.api.AuditTrail;
import com.example.spike.recordmodel.api.FieldDef;
import com.example.spike.recordmodel.api.FieldKind;
import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordstore.api.CompiledAccess;
import com.example.spike.recordstore.api.DataAccessGate;
import com.example.spike.recordstore.api.Operation;
import com.example.spike.recordstore.api.RecordPage;
import com.example.spike.recordstore.api.RecordQuery;
import com.example.spike.recordstore.api.RecordStore;
import com.example.spike.recordstore.api.RecordView;
import com.example.spike.report.application.ReportPolicyStore;

/** Fake RecordStore/DataAccessGate/AuditTrail cho test report. */
final class ReportTestSupport {

    private ReportTestSupport() {
    }

    static FieldDef field(String name, String typeRef,
                          boolean sensitive) {
        return new FieldDef(name, typeRef, FieldKind.SCALAR, false,
                false, false, false, false, null, null, null, null,
                null, null, null, null, Map.of(), null, false,
                sensitive, null, null);
    }

    static RecordTypeDefinition invoiceType() {
        return new RecordTypeDefinition("tenant-a", "invoice", 1,
                RecordTypeDefinition.DefinitionStatus.PUBLISHED, null,
                List.of(field("customer", "text", false),
                        field("amount", "decimal", false),
                        field("salary", "decimal", true),
                        field("secret", "text", false),
                        field("note", "text", false)),
                List.of("access-design"), "DRAFT", "hash", Map.of());
    }

    static RecordView view(Map<String, Object> data) {
        return new RecordView(UUID.randomUUID(), "tenant-a",
                "invoice", 1, null, null, "HD-1", null, "APPROVED",
                data, 1, Instant.now(), "user-a", Instant.now(),
                "user-a", null);
    }

    static RecordStore store(RecordPage page,
                             AtomicReference<RecordQuery> captured) {
        return store(Optional.of(invoiceType()), page, captured);
    }

    static RecordStore store(
            Optional<RecordTypeDefinition> definition,
            RecordPage page,
            AtomicReference<RecordQuery> captured) {
        return (RecordStore) Proxy.newProxyInstance(
                ReportTestSupport.class.getClassLoader(),
                new Class<?>[] {RecordStore.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "definition" -> definition;
                    case "query" -> {
                        if (captured != null) {
                            captured.set((RecordQuery) args[2]);
                        }
                        yield page;
                    }
                    case "toString" -> "fake-record-store";
                    default -> throw new UnsupportedOperationException(
                            method.getName());
                });
    }

    static DataAccessGate gate(Set<String> uniform,
                               Set<String> partial,
                               AtomicReference<Operation> captured) {
        return (DataAccessGate) Proxy.newProxyInstance(
                ReportTestSupport.class.getClassLoader(),
                new Class<?>[] {DataAccessGate.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "authorize" -> {
                        Operation operation = (Operation) args[2];
                        if (captured != null) {
                            captured.set(operation);
                        }
                        yield new CompiledAccess(true, operation,
                                "TRUE", List.of(), uniform, uniform,
                                partial, Set.of(), Set.of("salary"),
                                List.of(), Set.of(), false,
                                "test", 1);
                    }
                    case "assertFieldQueryable" -> {
                        CompiledAccess compiled =
                                (CompiledAccess) args[0];
                        String field = (String) args[1];
                        if (!compiled.readableFieldsUniform()
                                .contains(field)) {
                            throw new com.example.spike.recordstore
                                    .api.RecordStoreException(
                                    "DATA_FIELD_NOT_QUERYABLE",
                                    "not queryable " + field);
                        }
                        yield null;
                    }
                    case "toString" -> "fake-gate";
                    default -> throw new UnsupportedOperationException(
                            method.getName());
                });
    }

    /** Gate chi cho phep cac operation chi dinh, con lai 403. */
    static DataAccessGate gateAllowing(Set<Operation> allowed) {
        return (DataAccessGate) Proxy.newProxyInstance(
                ReportTestSupport.class.getClassLoader(),
                new Class<?>[] {DataAccessGate.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "authorize" -> {
                        Operation operation = (Operation) args[2];
                        if (!allowed.contains(operation)) {
                            throw new com.example.spike.recordstore
                                    .api.RecordStoreException(
                                    "DATA_ACCESS_DENIED",
                                    "denied " + operation);
                        }
                        yield new CompiledAccess(true, operation,
                                "TRUE", List.of(),
                                Set.of("customer", "amount", "salary"),
                                Set.of("customer", "amount", "salary"),
                                Set.of(), Set.of(), Set.of("salary"),
                                List.of(), Set.of(), false,
                                "test", 1);
                    }
                    case "assertFieldQueryable" -> null;
                    case "toString" -> "fake-gate-allowing";
                    default -> throw new UnsupportedOperationException(
                            method.getName());
                });
    }

    /** Empty policy store: ACL present but no entries, so
     *  ReportAclPolicy returns NO_ACL and flat RBAC/dataset
     *  gates decide. Robert-3 made a missing store fail
     *  closed; tests exercising real-data paths must supply
     *  a store explicitly instead of relying on absence. */
    static ReportPolicyStore policyStore() {
        return (ReportPolicyStore) Proxy.newProxyInstance(
                ReportTestSupport.class.getClassLoader(),
                new Class<?>[] {ReportPolicyStore.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "aclEntries", "findVersions" -> List.of();
                    case "findDraft", "findPublished" ->
                        Optional.empty();
                    case "maxVersion" -> 0;
                    case "markPublished" -> false;
                    case "toString" -> "fake-policy-store";
                    default -> throw new UnsupportedOperationException(
                            method.getName());
                });
    }

    static AuditTrail audit(List<AuditTrail.AuditEvent> events) {
        return (AuditTrail) Proxy.newProxyInstance(
                ReportTestSupport.class.getClassLoader(),
                new Class<?>[] {AuditTrail.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "record", "recordNow" -> {
                        if (args != null && args.length == 1
                                && args[0] instanceof
                                        AuditTrail.AuditEvent event) {
                            events.add(event);
                        }
                        yield 1L;
                    }
                    case "mirroredSourceIds" -> Set.of();
                    case "toString" -> "fake-audit";
                    default -> 1L;
                });
    }

    static Map<String, Object> definition() {
        return definition(Map.of());
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> definition(
            Map<String, Object> datasetExtra) {
        Map<String, Object> dataset = new java.util.LinkedHashMap<>(
                Map.of("sourceType", "RECORD_TYPE",
                        "sourceKey", "invoice", "maxRows", 10_000,
                        "fields", List.of(
                                Map.of("key", "customer",
                                        "label", "Khách hàng",
                                        "type", "STRING"),
                                Map.of("key", "amount",
                                        "label", "Số tiền",
                                        "type", "MONEY"),
                                Map.of("key", "salary",
                                        "label", "Lương",
                                        "type", "MONEY"))));
        dataset.putAll(datasetExtra);
        return Map.of(
                "schemaVersion", 1, "key", "hoa-don",
                "name", "Hoá đơn", "locale", "vi-VN",
                "page", Map.of("size", "A4",
                        "orientation", "PORTRAIT",
                        "margins", Map.of(
                                "top", Map.of("value", 12,
                                        "unit", "mm"),
                                "right", Map.of("value", 12,
                                        "unit", "mm"),
                                "bottom", Map.of("value", 12,
                                        "unit", "mm"),
                                "left", Map.of("value", 12,
                                        "unit", "mm"))),
                "dataset", dataset,
                "bands", List.of(
                        Map.of("key", "title", "type", "TITLE",
                                "height", Map.of("value", 14,
                                        "unit", "mm"),
                                "elements", List.of(Map.of(
                                        "key", "t", "type", "TEXT",
                                        "text", "HOÁ ĐƠN",
                                        "x", Map.of("value", 0,
                                                "unit", "mm"),
                                        "y", Map.of("value", 0,
                                                "unit", "mm"),
                                        "width", Map.of("value", 100,
                                                "unit", "mm"),
                                        "height", Map.of("value", 8,
                                                "unit", "mm")))),
                        Map.of("key", "detail", "type", "DETAIL",
                                "height", Map.of("value", 8,
                                        "unit", "mm"),
                                "elements", List.of(Map.of(
                                        "key", "c", "type", "FIELD",
                                        "expression", Map.of(
                                                "kind", "FIELD",
                                                "ref", "customer"),
                                        "x", Map.of("value", 0,
                                                "unit", "mm"),
                                        "y", Map.of("value", 0,
                                                "unit", "mm"),
                                        "width", Map.of("value", 100,
                                                "unit", "mm"),
                                        "height", Map.of("value", 6,
                                                "unit", "mm"))))));
    }

    static List<Map<String, Object>> rows(int count) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            rows.add(Map.of("customer", "Khách " + i,
                    "amount", "1000", "salary", "999"));
        }
        return rows;
    }
}
