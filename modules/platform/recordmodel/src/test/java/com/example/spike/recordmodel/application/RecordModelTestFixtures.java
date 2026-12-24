package com.example.spike.recordmodel.application;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.example.spike.datadictionary.api.DataDictionaryDefinition;
import com.example.spike.datadictionary.api.DataDictionaryException;
import com.example.spike.datadictionary.api.DataDictionaryService;
import com.example.spike.datadictionary.api.ErrorCodes;
import com.example.spike.expression.api.ExpressionSource;
import com.example.spike.recordmodel.api.FieldDef;
import com.example.spike.recordmodel.api.FieldKind;
import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordmodel.api.RecordTypeDefinition.DefinitionStatus;
import tools.jackson.databind.JsonNode;

/** Builder + fake dùng chung cho test recordmodel (không cần DB/Spring). */
public final class RecordModelTestFixtures {

    private RecordModelTestFixtures() {
    }

    public static FieldBuilder field(String name, String typeRef) {
        return new FieldBuilder(name, typeRef);
    }

    public static final class FieldBuilder {
        private final String name;
        private final String typeRef;
        private FieldKind kind = FieldKind.SCALAR;
        private boolean required;
        private boolean unique;
        private boolean indexed;
        private boolean searchable;
        private boolean aggregatable;
        private ExpressionSource defaultExpression;
        private ExpressionSource computedExpression;
        private String pattern;
        private String minValue;
        private String maxValue;
        private ExpressionSource requiredWhen;
        private FieldDef.ReferenceDef reference;
        private FieldDef.ChildDef child;
        private Map<String, String> labels = Map.of("vi", "Trường", "en", "Field");
        private Integer order;
        private boolean projectable;
        private boolean sensitive;

        private FieldBuilder(String name, String typeRef) {
            this.name = name;
            this.typeRef = typeRef;
        }

        public FieldBuilder kind(FieldKind value) { this.kind = value; return this; }
        public FieldBuilder required() { this.required = true; return this; }
        public FieldBuilder unique() { this.unique = true; return this; }
        public FieldBuilder indexed() { this.indexed = true; return this; }
        public FieldBuilder searchable() { this.searchable = true; return this; }
        public FieldBuilder aggregatable() { this.aggregatable = true; return this; }
        public FieldBuilder projectable() { this.projectable = true; return this; }
        public FieldBuilder sensitive() { this.sensitive = true; return this; }
        public FieldBuilder order(int value) { this.order = value; return this; }
        public FieldBuilder pattern(String value) { this.pattern = value; return this; }
        public FieldBuilder min(String value) { this.minValue = value; return this; }
        public FieldBuilder max(String value) { this.maxValue = value; return this; }
        public FieldBuilder labels(Map<String, String> value) { this.labels = value; return this; }

        public FieldBuilder defaultExpr(String source) {
            this.defaultExpression = ExpressionSource.of(source, 2);
            return this;
        }

        public FieldBuilder computedExpr(String source) {
            this.computedExpression = ExpressionSource.of(source, 2);
            return this;
        }

        public FieldBuilder computedLegacy(String source) {
            this.computedExpression = new ExpressionSource(source, null, 1, true);
            return this;
        }

        public FieldBuilder requiredWhen(String source) {
            this.requiredWhen = ExpressionSource.of(source, 2);
            return this;
        }

        public FieldBuilder reference(String targetTypeKey) {
            this.kind = FieldKind.REFERENCE;
            this.reference = new FieldDef.ReferenceDef(targetTypeKey,
                    FieldDef.OnDeleteBehavior.BLOCK);
            return this;
        }

        public FieldBuilder relation(String targetTypeKey) {
            this.kind = FieldKind.RELATION;
            this.reference = new FieldDef.ReferenceDef(targetTypeKey,
                    FieldDef.OnDeleteBehavior.DETACH);
            return this;
        }

        public FieldBuilder child(String childTypeKey, String orderBy) {
            this.kind = FieldKind.CHILD_COLLECTION;
            this.child = new FieldDef.ChildDef(childTypeKey, orderBy);
            return this;
        }

        public FieldDef build() {
            return new FieldDef(name, typeRef, kind, required, unique, indexed,
                    searchable, aggregatable, defaultExpression, computedExpression,
                    pattern, minValue, maxValue, requiredWhen, reference, child,
                    labels, order, projectable, sensitive, null, null);
        }
    }

    public static RecordTypeDefinition definition(String typeKey, FieldDef... fields) {
        return new RecordTypeDefinition("tenant-a", typeKey, 0,
                DefinitionStatus.DRAFT, "dict", List.of(fields),
                List.of("sales"), "ACTIVE", null,
                Map.of("vi", "Loại", "en", "Type"));
    }

    public static RecordTypeDefinition definition(String tenant, String typeKey,
                                                  List<String> allowedGroups,
                                                  FieldDef... fields) {
        return new RecordTypeDefinition(tenant, typeKey, 0,
                DefinitionStatus.DRAFT, "dict", List.of(fields),
                allowedGroups, "ACTIVE", null, Map.of("vi", "Loại"));
    }

    public static DataDictionaryDefinition dictionary() {
        return new DataDictionaryDefinition("dict", "Dict", "tenant-a", 1, List.of(
                new DataDictionaryDefinition.TypeDef("Status", "enum", List.of(),
                        null, List.of("NEW", "DONE"), Map.of()),
                new DataDictionaryDefinition.TypeDef("Address", "object", List.of(
                        new DataDictionaryDefinition.FieldDef("city", "string", true,
                                null, Map.of(), 1),
                        new DataDictionaryDefinition.FieldDef("zip", "string", false,
                                null, Map.of(), 2)),
                        null, null, Map.of()),
                new DataDictionaryDefinition.TypeDef("TagList", "array", List.of(),
                        "string", null, Map.of())));
    }

    /** Repository trong bộ nhớ mô phỏng đúng ngữ nghĩa JDBC. */
    public static final class InMemoryRepository implements RecordDefinitionRepository {
        private final Map<String, RecordTypeDefinition> rows = new LinkedHashMap<>();

        private String key(RecordTypeDefinition def) {
            return def.tenantId() + "|" + def.typeKey() + "|" + def.version()
                    + "|" + def.status();
        }

        private List<RecordTypeDefinition> all(String tenant, String typeKey) {
            return rows.values().stream()
                    .filter(d -> d.tenantId().equals(tenant)
                            && d.typeKey().equals(typeKey))
                    .toList();
        }

        @Override
        public Optional<RecordTypeDefinition> findDraft(String tenant, String typeKey) {
            return all(tenant, typeKey).stream()
                    .filter(d -> d.status() == DefinitionStatus.DRAFT).findFirst();
        }

        @Override
        public Optional<RecordTypeDefinition> findPublished(String tenant, String typeKey) {
            return all(tenant, typeKey).stream()
                    .filter(d -> d.status() == DefinitionStatus.PUBLISHED).findFirst();
        }

        @Override
        public Optional<RecordTypeDefinition> findVersion(String tenant, String typeKey,
                                                          int version) {
            return all(tenant, typeKey).stream()
                    .filter(d -> d.version() == version
                            && d.status() != DefinitionStatus.DRAFT)
                    .findFirst();
        }

        @Override
        public List<RecordTypeDefinition> findVersions(String tenant, String typeKey) {
            return all(tenant, typeKey).stream()
                    .filter(d -> d.status() != DefinitionStatus.DRAFT)
                    .sorted(java.util.Comparator.comparingInt(
                            RecordTypeDefinition::version))
                    .toList();
        }

        @Override
        public List<String> findTypeKeys(String tenant) {
            return rows.values().stream()
                    .filter(d -> d.tenantId().equals(tenant))
                    .map(RecordTypeDefinition::typeKey)
                    .distinct().sorted().toList();
        }

        @Override
        public int maxVersion(String tenant, String typeKey) {
            return all(tenant, typeKey).stream()
                    .mapToInt(RecordTypeDefinition::version).max().orElse(0);
        }

        @Override
        public RecordTypeDefinition upsertDraft(RecordTypeDefinition draft,
                                                String userId, Instant now) {
            rows.values().removeIf(d -> d.tenantId().equals(draft.tenantId())
                    && d.typeKey().equals(draft.typeKey())
                    && d.status() == DefinitionStatus.DRAFT);
            rows.put(key(draft), draft);
            return draft;
        }

        @Override
        public boolean markPublished(RecordTypeDefinition published, String userId,
                                     Instant now) {
            Optional<RecordTypeDefinition> draft =
                    findDraft(published.tenantId(), published.typeKey());
            if (draft.isEmpty() || draft.get().version() != published.version()) {
                return false;
            }
            List<RecordTypeDefinition> retired = new ArrayList<>();
            rows.values().removeIf(d -> {
                if (d.tenantId().equals(published.tenantId())
                        && d.typeKey().equals(published.typeKey())
                        && (d.status() == DefinitionStatus.PUBLISHED
                        || d.status() == DefinitionStatus.DRAFT)) {
                    if (d.status() == DefinitionStatus.PUBLISHED) {
                        retired.add(withStatus(d, DefinitionStatus.RETIRED));
                    }
                    return true;
                }
                return false;
            });
            retired.forEach(d -> rows.put(key(d), d));
            rows.put(key(published), published);
            return true;
        }

        /** Giả lập sửa nội dung đã đóng băng ngoài hệ thống. */
        public void tamperPublished(String tenant, String typeKey,
                                    RecordTypeDefinition replacement) {
            rows.values().removeIf(d -> d.tenantId().equals(tenant)
                    && d.typeKey().equals(typeKey)
                    && d.status() == DefinitionStatus.PUBLISHED);
            rows.put(key(replacement), replacement);
        }

        private RecordTypeDefinition withStatus(RecordTypeDefinition def,
                                                DefinitionStatus status) {
            return new RecordTypeDefinition(def.tenantId(), def.typeKey(),
                    def.version(), status, def.dictionaryKey(), def.safeFields(),
                    def.safeAllowedGroups(), def.initialStatus(), def.contentHash(),
                    def.safeLabels(), def.safeTransitions());
        }
    }

    public static final class FakeDictionaryService implements DataDictionaryService {
        private final Map<String, DataDictionaryDefinition> byKey = new LinkedHashMap<>();

        public FakeDictionaryService add(DataDictionaryDefinition definition) {
            byKey.put(definition.effectiveTenant() + "|" + definition.key(), definition);
            return this;
        }

        @Override
        public DataDictionaryDefinition deploy(DataDictionaryDefinition definition) {
            add(definition);
            return definition;
        }

        @Override
        public DataDictionaryDefinition getRequired(String tenantId, String key) {
            DataDictionaryDefinition found = byKey.get(tenantId + "|" + key);
            if (found == null) {
                throw new DataDictionaryException(ErrorCodes.DEFINITION_NOT_FOUND,
                        404, "not found");
            }
            return found;
        }

        @Override
        public DataDictionaryDefinition getRequired(String tenantId, String key,
                                                    Integer version) {
            return getRequired(tenantId, key);
        }

        @Override
        public List<DataDictionaryDefinition> list(String tenantId) {
            return List.copyOf(byKey.values());
        }

        @Override
        public void delete(String tenantId, String key) {
            byKey.remove(tenantId + "|" + key);
        }

        @Override
        public List<String> validateValue(String tenantId, String dictionaryKey,
                                          String typeName, JsonNode value) {
            return List.of();
        }

        @Override
        public void validateValueOrThrow(String tenantId, String dictionaryKey,
                                         String typeName, JsonNode value) {
        }
    }
}
