package com.example.spike.recordstore.domain;

import java.util.List;
import java.util.Map;

import com.example.spike.recordmodel.api.FieldDef;
import com.example.spike.recordmodel.api.FieldKind;
import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordstore.api.DataGrant;
import com.example.spike.recordstore.api.FieldAccess;
import com.example.spike.recordstore.api.Operation;

/** Định nghĩa loại dùng chung cho test GĐ5 lát A. */
public final class DataAccessTestFixtures {

    private DataAccessTestFixtures() {
    }

    /** Grant nhóm đọc mọi hàng, trường mặc định READ (test tích hợp). */
    public static DataGrant groupRead(String group, String typeKey) {
        return new DataGrant(DataGrant.SubjectKind.GROUP, group, typeKey,
                java.util.Set.of(Operation.READ), null, FieldAccess.READ,
                Map.of(), java.util.Set.of());
    }

    /** Grant nhóm theo predicate JSON, thao tác + quyền trường tuỳ chọn. */
    public static DataGrant groupGrant(String group, String typeKey,
                                       java.util.Set<Operation> operations,
                                       String rowPredicate,
                                       FieldAccess fieldDefault,
                                       Map<String, FieldAccess> overrides) {
        return new DataGrant(DataGrant.SubjectKind.GROUP, group, typeKey,
                operations, rowPredicate, fieldDefault, overrides,
                java.util.Set.of());
    }

    /** Predicate eq trường = thuộc tính chủ thể, dạng JSON đóng băng. */
    public static String eqSubjectAttr(String field, String subjectAttr) {
        return "{\"op\":\"cmp\",\"field\":\"" + field
                + "\",\"cmp\":\"eq\",\"subjectAttr\":\""
                + subjectAttr + "\"}";
    }

    public static FieldDef field(String name, String typeRef) {
        return field(name, typeRef, false);
    }

    public static FieldDef field(String name, String typeRef, boolean sensitive) {
        return new FieldDef(name, typeRef, FieldKind.SCALAR, false,
                false, false, false, false, null, null, null, null,
                null, null, null, null, Map.of(), null, false, sensitive, null, null);
    }

    public static RecordTypeDefinition definition() {
        return new RecordTypeDefinition("tenant-a", "salesOrder", 1,
                RecordTypeDefinition.DefinitionStatus.PUBLISHED, null,
                List.of(field("region", "string"),
                        field("ownerId", "string"),
                        field("amount", "decimal"),
                        field("team", "string"),
                        field("salary", "decimal", true)),
                List.of("sales"), "active", null, Map.of());
    }

}
