package com.example.spike.recordstore.application;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.example.spike.recordmodel.api.FieldDef;
import com.example.spike.recordmodel.api.FieldSensitivity;
import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.CompiledAccess;
import com.example.spike.recordstore.api.DataAccessErrorCodes;
import com.example.spike.recordstore.api.DataAccessGate;
import com.example.spike.recordstore.api.DataAccessPolicy;
import com.example.spike.recordstore.api.DataGrant;
import com.example.spike.recordstore.api.FieldAccess;
import com.example.spike.recordstore.api.Operation;
import com.example.spike.recordstore.api.RecordStoreException;
import com.example.spike.recordstore.api.SubjectAttributes;
import com.example.spike.recordstore.domain.LegacyDataPolicy;
import com.example.spike.recordstore.domain.RowPredicate;
import com.example.spike.recordstore.domain.RowPredicateEvaluator;
import com.example.spike.recordstore.domain.RowPredicateParser;
import com.example.spike.recordstore.domain.RowPredicateSqlCompiler;
import com.example.spike.recordstore.domain.SubjectAttributeResolver;

/**
 * Cài đặt cổng phân quyền GĐ5 (gd5-design.md §4). Đọc chính sách
 * published khoá {@link DataAccessPolicy#DEFAULT_POLICY_KEY} của
 * tenant actor; chưa có thì grant legacy từ {@code allowedGroups}.
 * Admin tenant (nhóm {@code admin}) bypass predicate mọi thao tác
 * trừ EXPORT (own-decision 2026-12-28, QA28-F-1): xuất dữ liệu
 * cần grant EXPORT tường minh trên loại như actor thường, kể cả
 * admin; thu hồi grant có hiệu lực ở truy vấn kế tiếp (không
 * cache). Seed V80 cấp grant EXPORT group admin cho các loại đã
 * có trong chính sách published/draft hiện tại, thu hồi được.
 * Sensitive/taint theo quyền trường (CRM lát B): SEARCH/AGGREGATE/
 * READ chỉ chứa trường sensitive khi grant cho đọc đồng nhất trên
 * mọi hàng actor thấy (admin: mọi trường); partial/hidden bị cấm
 * truy vấn (oracle). EXPORT là ngoại lệ duy nhất: không bao giờ
 * chứa sensitive/taint, kể cả admin (xuất hàng loạt).
 *
 * <p>Không cache ở lát A: thu hồi quyền có hiệu lực ở truy vấn kế
 * tiếp (thiết kế §7); cache biên dịch khoá (tenant, policyVersion,
 * hash thuộc tính) là việc lát B khi đo hiệu năng.
 */
@Component
@org.springframework.context.annotation.Profile("postgres")
public class DefaultDataAccessGate implements DataAccessGate {

    private final DataAccessPolicyRepository policies;
    private final SubjectAttributeResolver attributes;
    private final DataAccessPolicyService.DefinitionLookup definitions;
    private final RowPredicateParser parser = new RowPredicateParser();

    public DefaultDataAccessGate(DataAccessPolicyRepository policies,
                                 SubjectAttributes subjectAttributes) {
        this(policies, subjectAttributes, null);
    }

    /**
     * Bản đầy đủ: {@code definitions} tra định nghĩa published theo
     * (tenant, typeKey) cho overload rowMap của lát C; integrator
     * cấp cùng lookup với {@link DataAccessPolicyService}.
     */
    @org.springframework.beans.factory.annotation.Autowired
    public DefaultDataAccessGate(
            DataAccessPolicyRepository policies,
            SubjectAttributes subjectAttributes,
            DataAccessPolicyService.DefinitionLookup definitions) {
        this.policies = policies;
        this.attributes = new SubjectAttributeResolver(subjectAttributes);
        this.definitions = definitions;
    }

    /** Không có kho chính sách (profile stub): chỉ legacy + admin. */
    public DefaultDataAccessGate(SubjectAttributes subjectAttributes) {
        this(null, subjectAttributes, null);
    }

    @Override
    public boolean rowMatches(ActorContext actor, DataGrant grant,
                              Map<String, Object> rowMap) {
        RecordTypeDefinition definition = definitionFor(actor, rowMap);
        return definition != null
                && rowMatches(actor, definition, grant, rowMap);
    }

    @Override
    public Set<String> readableFieldsForRow(ActorContext actor,
                                            CompiledAccess compiled,
                                            Map<String, Object> rowMap) {
        RecordTypeDefinition definition = definitionFor(actor, rowMap);
        return definition == null ? Set.of()
                : readableFieldsForRow(actor, definition, compiled,
                        rowMap);
    }

    private RecordTypeDefinition definitionFor(
            ActorContext actor, Map<String, Object> rowMap) {
        if (definitions == null || rowMap == null
                || !(rowMap.get("typeKey") instanceof String typeKey)) {
            return null;
        }
        return definitions.published(actor.tenantId(), typeKey);
    }

    @Override
    public CompiledAccess authorize(ActorContext actor,
                                    RecordTypeDefinition definition,
                                    Operation operation) {
        return authorize(actor, definition, operation, DEFAULT_ALIAS);
    }

    @Override
    public CompiledAccess authorize(ActorContext actor,
                                    RecordTypeDefinition definition,
                                    Operation operation, String alias) {
        Set<String> sensitive = FieldSensitivity.taintedFieldNames(
                definition.safeFields());
        boolean maskSensitive = operation == Operation.EXPORT;
        if (operation != Operation.EXPORT
                && actor.groups().contains(
                        LegacyDataPolicy.ADMIN_GROUP)) {
            Set<String> readable = new LinkedHashSet<>();
            for (FieldDef field : definition.safeFields()) {
                if (!maskSensitive || !sensitive.contains(field.name())) {
                    readable.add(field.name());
                }
            }
            Set<String> hidden = new LinkedHashSet<>(sensitive);
            hidden.removeAll(readable);
            return new CompiledAccess(true, operation, "TRUE", List.of(),
                    readable, readable, Set.of(), hidden, sensitive,
                    List.of(), Set.of(), true,
                    currentPolicyKey(actor), currentPolicyVersion(actor));
        }

        Optional<DataAccessPolicy> published = policies == null
                ? Optional.empty()
                : policies.findPublished(actor.tenantId(),
                        DataAccessPolicy.DEFAULT_POLICY_KEY);
        List<DataGrant> source = published
                .map(DataAccessPolicy::safeGrants)
                .orElseGet(() -> LegacyDataPolicy.grantsFor(definition));
        String policyKey = published.map(DataAccessPolicy::policyKey)
                .orElse(LegacyDataPolicy.POLICY_KEY);
        int policyVersion = published.map(DataAccessPolicy::version)
                .orElse(LegacyDataPolicy.POLICY_VERSION);

        List<DataGrant> matched = source.stream()
                .filter(grant -> grant != null
                        && definition.typeKey().equals(grant.typeKey())
                        && grant.operations().contains(operation)
                        && subjectMatches(actor, grant))
                .toList();
        if (matched.isEmpty()) {
            // Thấy loại = có grant thao tác khác trên loại (hoặc
            // thuộc allowedGroups ở legacy, grant legacy mang đủ
            // thao tác cơ bản nên EXPORT/AGGREGATE/SEARCH thiếu là
            // ACCESS_FORBIDDEN); không grant nào trên loại =
            // NOT_FOUND thống nhất như loại không tồn tại.
            boolean typeVisible = source.stream().anyMatch(grant ->
                    grant != null
                            && definition.typeKey().equals(grant.typeKey())
                            && subjectMatches(actor, grant));
            if (typeVisible) {
                throw new RecordStoreException(
                        DataAccessErrorCodes.ACCESS_FORBIDDEN,
                        "Actor không có quyền " + operation
                                + " trên loại " + definition.typeKey());
            }
            throw new RecordStoreException(
                    com.example.spike.recordstore.api.ErrorCodes.NOT_FOUND,
                    "Không tìm thấy loại " + definition.typeKey());
        }

        Map<String, Object> attrs = attributes.resolve(actor);
        List<String> predicates = new ArrayList<>();
        List<Object> params = new ArrayList<>();
        for (DataGrant grant : matched) {
            RowPredicate predicate = parser.parse(grant.rowPredicate());
            RowPredicateSqlCompiler.Compiled compiled =
                    RowPredicateSqlCompiler.compile(predicate, definition,
                            alias, attrs);
            if (compiled.sql().equals("TRUE")) {
                predicates.clear();
                params.clear();
                predicates.add("TRUE");
                break;
            }
            predicates.add("(" + compiled.sql() + ")");
            params.addAll(compiled.params());
        }
        String sql = predicates.size() == 1
                ? predicates.get(0)
                : "(" + String.join(" OR ", predicates) + ")";

        Set<String> readableUniform = null;
        Set<String> writableUniform = null;
        Set<String> readableAny = new LinkedHashSet<>();
        for (DataGrant grant : matched) {
            Set<String> readable = fieldsAtLeast(definition, grant,
                    FieldAccess.READ, sensitive, maskSensitive);
            Set<String> writable = fieldsAtLeast(definition, grant,
                    FieldAccess.WRITE, sensitive, maskSensitive);
            readableAny.addAll(readable);
            readableUniform = readableUniform == null ? readable
                    : intersect(readableUniform, readable);
            writableUniform = writableUniform == null ? writable
                    : intersect(writableUniform, writable);
        }
        Set<String> partial = new LinkedHashSet<>(readableAny);
        partial.removeAll(readableUniform);
        Set<String> hidden = fieldNames(definition);
        hidden.removeAll(readableAny);
        Set<String> actions = new LinkedHashSet<>();
        matched.forEach(grant -> actions.addAll(grant.actions()));
        return new CompiledAccess(true, operation, sql, params,
                readableUniform, writableUniform, partial, hidden,
                sensitive, matched, actions, false,
                policyKey, policyVersion);
    }

    @Override
    public boolean rowMatches(ActorContext actor,
                              RecordTypeDefinition definition,
                              DataGrant grant,
                              Map<String, Object> data) {
        if (!subjectMatches(actor, grant)) {
            return false;
        }
        RowPredicate predicate = parser.parse(grant.rowPredicate());
        return RowPredicateEvaluator.evaluate(predicate, definition,
                data, attributes.resolve(actor));
    }

    @Override
    public Set<String> readableFieldsForRow(ActorContext actor,
                                            RecordTypeDefinition definition,
                                            CompiledAccess compiled,
                                            Map<String, Object> data) {
        return fieldsForRow(actor, definition, compiled, data,
                FieldAccess.READ);
    }

    @Override
    public Set<String> writableFieldsForRow(ActorContext actor,
                                            CompiledAccess compiled,
                                            Map<String, Object> rowMap) {
        RecordTypeDefinition definition = definitionFor(actor, rowMap);
        return definition == null
                ? compiled.writableFieldsUniform()
                : writableFieldsForRow(actor, definition, compiled,
                        rowMap);
    }

    @Override
    public Set<String> writableFieldsForRow(ActorContext actor,
                                            RecordTypeDefinition definition,
                                            CompiledAccess compiled,
                                            Map<String, Object> data) {
        return fieldsForRow(actor, definition, compiled, data,
                FieldAccess.WRITE);
    }

    private Set<String> fieldsForRow(ActorContext actor,
                                     RecordTypeDefinition definition,
                                     CompiledAccess compiled,
                                     Map<String, Object> data,
                                     FieldAccess level) {
        if (!compiled.allowed()) {
            return Set.of();
        }
        if (compiled.adminBypass()) {
            return level == FieldAccess.READ
                    ? compiled.readableFieldsUniform()
                    : compiled.writableFieldsUniform();
        }
        boolean maskSensitive = compiled.operation() == Operation.EXPORT;
        Set<String> out = new LinkedHashSet<>();
        for (DataGrant grant : compiled.matchedGrants()) {
            if (rowMatches(actor, definition, grant, data)) {
                out.addAll(fieldsAtLeast(definition, grant, level,
                        compiled.sensitiveFields(), maskSensitive));
            }
        }
        return Set.copyOf(out);
    }

    @Override
    public void assertFieldQueryable(CompiledAccess compiled,
                                     String field) {
        if (!compiled.allowed()) {
            throw new RecordStoreException(
                    DataAccessErrorCodes.DATA_ACCESS_DENIED,
                    "Actor không có quyền " + compiled.operation()
                            + " trên loại này");
        }
        if (field != null && SYSTEM_QUERYABLE_FIELDS.contains(field)) {
            return;
        }
        // Sensitive không còn cấm cứng: đọc đồng nhất (uniform) là
        // sàn quyền duy nhất; partial/hidden vắng khỏi uniform nên
        // bị chối ở đây, EXPORT đã loại sensitive khỏi uniform.
        if (!compiled.readableFieldsUniform().contains(field)) {
            throw notQueryable(field);
        }
    }

    static boolean subjectMatches(ActorContext actor, DataGrant grant) {
        if (grant.subjectKind() == null || grant.subjectKey() == null) {
            return false;
        }
        return switch (grant.subjectKind()) {
            case GROUP, TENANT_ROLE ->
                    actor.groups().contains(grant.subjectKey());
            case USER -> actor.userId().equals(grant.subjectKey());
            case AUTOMATION -> actor.userId().equals(grant.subjectKey())
                    && (actor.source() == ActorContext.Source.PROCESS
                            || actor.source() == ActorContext.Source.IMPORT
                            || actor.source()
                                    == ActorContext.Source.MIGRATION);
            case AGENT -> actor.userId().equals(grant.subjectKey())
                    && actor.source() == ActorContext.Source.AGENT;
        };
    }

    private Set<String> fieldsAtLeast(RecordTypeDefinition definition,
                                      DataGrant grant, FieldAccess level,
                                      Set<String> sensitive,
                                      boolean maskSensitive) {
        Set<String> out = new LinkedHashSet<>();
        for (FieldDef field : definition.safeFields()) {
            if (maskSensitive && sensitive.contains(field.name())) {
                continue;
            }
            if (grant.accessFor(field.name()).atLeast(level)) {
                out.add(field.name());
            }
        }
        return out;
    }

    private String currentPolicyKey(ActorContext actor) {
        return policies == null ? LegacyDataPolicy.POLICY_KEY
                : policies.findPublished(actor.tenantId(),
                        DataAccessPolicy.DEFAULT_POLICY_KEY)
                        .map(DataAccessPolicy::policyKey)
                        .orElse(LegacyDataPolicy.POLICY_KEY);
    }

    private int currentPolicyVersion(ActorContext actor) {
        return policies == null ? LegacyDataPolicy.POLICY_VERSION
                : policies.findPublished(actor.tenantId(),
                        DataAccessPolicy.DEFAULT_POLICY_KEY)
                        .map(DataAccessPolicy::version)
                        .orElse(LegacyDataPolicy.POLICY_VERSION);
    }

    private static Set<String> fieldNames(
            RecordTypeDefinition definition) {
        Set<String> out = new LinkedHashSet<>();
        definition.safeFields().forEach(field -> out.add(field.name()));
        return out;
    }

    private static Set<String> intersect(Set<String> a, Set<String> b) {
        Set<String> out = new LinkedHashSet<>(a);
        out.retainAll(b);
        return out;
    }

    private RecordStoreException notQueryable(String field) {
        return new RecordStoreException(
                DataAccessErrorCodes.DATA_FIELD_NOT_QUERYABLE,
                "Trường " + field + " không được phép truy vấn");
    }
}
