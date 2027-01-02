package com.example.spike.recordstore.infrastructure;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

import com.example.spike.recordmodel.api.FieldDef;
import com.example.spike.recordmodel.api.FieldKind;
import com.example.spike.recordmodel.api.FieldSensitivity;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.CompiledAccess;
import com.example.spike.recordstore.api.DataAccessGate;
import com.example.spike.recordstore.api.ErrorCodes;
import com.example.spike.recordstore.api.RecordQuery;
import com.example.spike.recordstore.api.RecordStoreException;
import com.example.spike.recordstore.domain.CursorCodec;
import com.example.spike.recordstore.domain.DefinitionSnapshot;
import com.example.spike.recordstore.domain.FieldTypes;

/**
 * Biên dịch filter AST + sort + cursor thành SQL tham số hoá đẩy
 * xuống PostgreSQL (gd1-design §4.1). Mọi giá trị là bind parameter;
 * tên trường chỉ lấy từ allowlist định nghĩa published và phải khớp
 * mẫu tên an toàn trước khi vào SQL. Không lọc trong bộ nhớ, không
 * quét ngầm: trường/op ngoài allowlist là lỗi nêu trường.
 *
 * <p>Đường đọc trường: cột hệ thống → slot promotion đã ready →
 * biểu thức safe-cast trên JSONB. Predicate tenant + loại +
 * {@code deleted_at IS NULL} do store gắn ngoài compiler này, tại
 * một cổng duy nhất (cổng E4); caller không thêm/bỏ được.
 *
 * <p>GĐ5: khi có {@link CompiledAccess} của cổng phân quyền, mọi
 * trường chạm ở filter/sort (kể cả trong {@code ChildExists}) phải
 * qua {@code gate.assertFieldQueryable} — trường ẩn hoặc quyền
 * không đồng nhất giữa các grant bị từ chối nêu trường, vì lọc/
 * sắp/đếm trên trường ẩn là oracle dò giá trị. Predicate hàng của
 * loại con cũng được nhúng vào {@code EXISTS} để dòng con ngoài
 * phạm vi không làm cha hiện diện.
 */
final class QueryCompiler {

    static final int MAX_DEPTH = 5;
    static final int MAX_NODES = 50;
    static final int MAX_SORT_KEYS = 3;
    static final int MAX_IN_VALUES = 200;
    static final int MAX_LIMIT = 200;
    static final int MAX_OFFSET = 10_000;

    private final DefinitionSnapshot def;
    private final Map<String, PromotionRegistry.Slot> slots;
    private final ActorContext actor;
    private final Function<String, DefinitionSnapshot> childDefinitions;
    private final DataAccessGate gate;
    private final CompiledAccess access;
    private final Function<String, CompiledAccess> childAccess;
    /** Trường sensitive + computed taint từ sensitive (QA GĐ5). */
    private final java.util.Set<String> tainted;
    private int nodes;

    QueryCompiler(DefinitionSnapshot def,
                  Map<String, PromotionRegistry.Slot> slots,
                  ActorContext actor,
                  Function<String, DefinitionSnapshot> childDefinitions) {
        this(def, slots, actor, childDefinitions, null, null, null);
    }

    /**
     * @param access quyền đã biên dịch của chính loại này (null =
     *               đường nội bộ/test cũ, chỉ sàn sensitive)
     * @param childAccess tra quyền READ của loại con theo typeKey;
     *                    trả null/ném NOT_FOUND = loại con ngoài
     *                    quyền, lọc ChildExists bị từ chối
     */
    QueryCompiler(DefinitionSnapshot def,
                  Map<String, PromotionRegistry.Slot> slots,
                  ActorContext actor,
                  Function<String, DefinitionSnapshot> childDefinitions,
                  DataAccessGate gate, CompiledAccess access,
                  Function<String, CompiledAccess> childAccess) {
        this.def = def;
        this.slots = slots == null ? Map.of() : slots;
        this.actor = actor;
        this.childDefinitions = childDefinitions;
        this.gate = gate;
        this.access = access;
        this.childAccess = childAccess;
        this.tainted = FieldSensitivity.taintedFieldNames(def.fields());
    }

    record CompiledFilter(String sql, List<Object> params) {
    }

    record CompiledSort(String orderBySql, List<String> expressions,
                        List<Boolean> ascending, List<FieldDef> fields,
                        List<String> names) {
    }

    CompiledFilter compileFilter(RecordQuery.FilterNode filter, String alias) {
        if (filter == null) {
            return new CompiledFilter("TRUE", List.of());
        }
        nodes = 0;
        List<Object> params = new ArrayList<>();
        String sql = node(filter, alias, 1, params);
        return new CompiledFilter(sql, params);
    }

    private String node(RecordQuery.FilterNode filter, String alias,
                        int depth, List<Object> params) {
        if (depth > MAX_DEPTH || ++nodes > MAX_NODES) {
            throw notAllowed("Bộ lọc vượt trần sâu " + MAX_DEPTH
                    + " / nút " + MAX_NODES);
        }
        if (filter instanceof RecordQuery.FilterNode.And and) {
            return join(and.children(), alias, depth, params, " AND ");
        }
        if (filter instanceof RecordQuery.FilterNode.Or or) {
            return join(or.children(), alias, depth, params, " OR ");
        }
        if (filter instanceof RecordQuery.FilterNode.Not not) {
            return "NOT (" + node(not.child(), alias, depth + 1, params) + ")";
        }
        if (filter instanceof RecordQuery.FilterNode.IsNull isNull) {
            String expr = isSystemTextField(isNull.field())
                    && def.field(isNull.field()) == null
                    ? alias + "." + systemTextColumn(isNull.field())
                    : fieldExpression(requireField(isNull.field()),
                            alias);
            return expr + (isNull.negated() ? " IS NOT NULL" : " IS NULL");
        }
        if (filter instanceof RecordQuery.FilterNode.ReferenceEq ref) {
            FieldDef field = requireField(ref.field());
            if (field.effectiveKind() != FieldKind.REFERENCE) {
                throw notAllowed("Trường " + ref.field()
                        + " không phải reference");
            }
            params.add(ref.targetId().toString());
            return fieldExpression(field, alias) + " = ?";
        }
        if (filter instanceof RecordQuery.FilterNode.ChildExists child) {
            return childExists(child, alias, depth, params);
        }
        if (filter instanceof RecordQuery.FilterNode.Comparison cmp) {
            return comparison(cmp, alias, params);
        }
        throw notAllowed("Nút bộ lọc không được hỗ trợ");
    }

    private String join(List<RecordQuery.FilterNode> children, String alias,
                        int depth, List<Object> params, String operator) {
        if (children == null || children.isEmpty()) {
            throw notAllowed("Bộ lọc rỗng không hợp lệ");
        }
        List<String> parts = new ArrayList<>();
        for (RecordQuery.FilterNode child : children) {
            parts.add("(" + node(child, alias, depth + 1, params) + ")");
        }
        return String.join(operator, parts);
    }

    private String childExists(RecordQuery.FilterNode.ChildExists child,
                               String alias, int depth,
                               List<Object> params) {
        FieldDef field = requireField(child.childField());
        if (field.effectiveKind() != FieldKind.CHILD_COLLECTION
                || field.child() == null) {
            throw notAllowed("Trường " + child.childField()
                    + " không phải tập dòng con");
        }
        DefinitionSnapshot childDef =
                childDefinitions.apply(field.child().childTypeKey());
        CompiledAccess childCompiled = null;
        if (access != null) {
            // GĐ5: quyền loại con do cổng quyết (gồm fallback
            // allowedGroups), không tự kiểm allowedGroups ở đây.
            try {
                childCompiled = childAccess == null ? null
                        : childAccess.apply(field.child().childTypeKey());
            } catch (RecordStoreException e) {
                childCompiled = null;
            }
            if (childDef == null || childCompiled == null) {
                // Không vượt quyền loại đích: cùng lỗi như trường lạ.
                throw notAllowed("Trường " + child.childField()
                        + " không được phép lọc");
            }
        } else if (childDef == null || !childDef.actorAllowed(actor)) {
            throw notAllowed("Trường " + child.childField()
                    + " không được phép lọc");
        }
        QueryCompiler sub = new QueryCompiler(childDef, Map.of(), actor,
                childDefinitions, gate, childCompiled, childAccess);
        sub.nodes = nodes;
        String inner = child.filter() == null ? "TRUE"
                : sub.node(child.filter(), "c", depth + 1, params);
        nodes = sub.nodes;
        params.add(field.child().childTypeKey());
        StringBuilder sql = new StringBuilder(
                "EXISTS (SELECT 1 FROM record_instance c "
                        + "WHERE c.tenant_id = " + alias + ".tenant_id "
                        + "AND c.parent_id = " + alias + ".id "
                        + "AND c.deleted_at IS NULL AND (" + inner + ") "
                        + "AND c.type_key = ?");
        if (childCompiled != null) {
            // Predicate hàng của loại con viết theo alias r (hợp
            // đồng cổng): bọc một lớp EXISTS theo id để alias r
            // trỏ đúng dòng con c mà không phá tương quan cha.
            sql.append(" AND EXISTS (SELECT 1 FROM record_instance r "
                    + "WHERE r.id = c.id AND (")
                    .append(JdbcRecordStore.predicateSql(childCompiled))
                    .append("))");
            params.addAll(JdbcRecordStore.predicateParams(childCompiled));
        }
        return sql.append(")").toString();
    }

    private String comparison(RecordQuery.FilterNode.Comparison cmp,
                              String alias, List<Object> params) {
        if (isSystemTextField(cmp.field())
                && def.field(cmp.field()) == null) {
            // Cot he thong (status/createdBy/...): bao cao loc theo
            // trang thai duyet, dong bo duyet loc pending.
            if ("status".equals(cmp.field()) && access != null
                    && gate != null) {
                gate.assertFieldQueryable(access, "status");
            }
            String expr = alias + "."
                    + systemTextColumn(cmp.field());
            return switch (cmp.op()) {
                case EQ -> {
                    params.add(requireTextValue(cmp));
                    yield expr + " = ?";
                }
                case NE -> {
                    params.add(requireTextValue(cmp));
                    yield "(" + expr + " IS NULL OR " + expr
                            + " <> ?)";
                }
                case IN -> {
                    if (!(cmp.value() instanceof List<?> values)
                            || values.isEmpty()
                            || values.size() > MAX_IN_VALUES) {
                        throw notAllowed("Trường " + cmp.field()
                                + ": danh sách IN cần 1.."
                                + MAX_IN_VALUES + " giá trị");
                    }
                    List<String> marks = new ArrayList<>();
                    for (Object item : values) {
                        if (!(item instanceof String text)) {
                            throw notAllowed("Trường " + cmp.field()
                                    + ": cần chuỗi");
                        }
                        params.add(text);
                        marks.add("?");
                    }
                    yield expr + " IN ("
                            + String.join(", ", marks) + ")";
                }
                case STARTS_WITH -> {
                    params.add(escapeLike(requireTextValue(cmp))
                            + "%");
                    yield expr + " LIKE ? ESCAPE '\\'";
                }
                case ENDS_WITH -> {
                    params.add("%" + escapeLike(requireTextValue(cmp)));
                    yield expr + " LIKE ? ESCAPE '\\'";
                }
                default -> throw notAllowed("Trường " + cmp.field()
                        + " không lọc được với toán tử này");
            };
        }
        FieldDef field = requireField(cmp.field());
        FieldTypes.StorageKind kind = FieldTypes.storageKind(field);
        if (kind == FieldTypes.StorageKind.OTHER
                || field.effectiveKind() == FieldKind.CHILD_COLLECTION
                || field.effectiveKind() == FieldKind.RELATION) {
            throw notAllowed("Trường " + cmp.field() + " không lọc được");
        }
        String expr = fieldExpression(field, alias);
        return switch (cmp.op()) {
            case EQ -> bind(expr + " = ?", field, cmp.value(), params);
            case NE -> "(" + expr + " IS NULL OR "
                    + bind(expr + " <> ?", field, cmp.value(), params) + ")";
            case LT -> ordered(expr + " < ?", field, cmp, params);
            case LTE -> ordered(expr + " <= ?", field, cmp, params);
            case GT -> ordered(expr + " > ?", field, cmp, params);
            case GTE -> ordered(expr + " >= ?", field, cmp, params);
            case IN -> inList(expr, field, cmp.value(), params);
            case RANGE -> range(expr, field, cmp.value(), params);
            case CONTAINS -> contains(expr, field, cmp.value(), params);
            case STARTS_WITH -> startsWith(expr, field, cmp.value(), params);
            case ENDS_WITH -> endsWith(expr, field, cmp.value(), params);
        };
    }

    private String statusValue(Object value) {
        if (value instanceof String text && !text.isBlank()) {
            return text.trim();
        }
        throw notAllowed("Trường status: cần chuỗi trạng thái");
    }

    private String ordered(String sql, FieldDef field,
                           RecordQuery.FilterNode.Comparison cmp,
                           List<Object> params) {
        if (FieldTypes.storageKind(field) == FieldTypes.StorageKind.BOOLEAN) {
            throw notAllowed("Trường " + cmp.field()
                    + " là boolean, không so sánh thứ tự");
        }
        return bind(sql, field, cmp.value(), params);
    }

    private String bind(String sql, FieldDef field, Object value,
                        List<Object> params) {
        params.add(bindValue(field, value));
        return sql;
    }

    private String inList(String expr, FieldDef field, Object value,
                          List<Object> params) {
        List<?> values = requireList(field, value);
        if (values.isEmpty() || values.size() > MAX_IN_VALUES) {
            throw notAllowed("Trường " + field.name() + ": danh sách IN cần 1.."
                    + MAX_IN_VALUES + " giá trị");
        }
        List<String> marks = new ArrayList<>();
        for (Object item : values) {
            params.add(bindValue(field, item));
            marks.add("?");
        }
        return expr + " IN (" + String.join(", ", marks) + ")";
    }

    private String range(String expr, FieldDef field, Object value,
                         List<Object> params) {
        List<?> values = requireList(field, value);
        if (values.size() != 2) {
            throw notAllowed("Trường " + field.name()
                    + ": RANGE cần đúng 2 giá trị [từ, đến]");
        }
        params.add(bindValue(field, values.get(0)));
        params.add(bindValue(field, values.get(1)));
        return expr + " BETWEEN ? AND ?";
    }

    private String contains(String expr, FieldDef field, Object value,
                            List<Object> params) {
        if (!field.searchable()) {
            throw notAllowed("Trường " + field.name()
                    + " chưa khai searchable, không tìm chuỗi con");
        }
        params.add("%" + escapeLike(requireText(field, value)) + "%");
        return expr + " ILIKE ? ESCAPE '\\'";
    }

    private String startsWith(String expr, FieldDef field, Object value,
                              List<Object> params) {
        if (FieldTypes.storageKind(field) != FieldTypes.StorageKind.TEXT) {
            throw notAllowed("Trường " + field.name()
                    + " không phải chuỗi, không dùng startsWith");
        }
        params.add(escapeLike(requireText(field, value)) + "%");
        return expr + " LIKE ? ESCAPE '\\'";
    }

    private String endsWith(String expr, FieldDef field, Object value,
                            List<Object> params) {
        if (FieldTypes.storageKind(field) != FieldTypes.StorageKind.TEXT) {
            throw notAllowed("Trường " + field.name()
                    + " không phải chuỗi, không dùng endsWith");
        }
        params.add("%" + escapeLike(requireText(field, value)));
        return expr + " LIKE ? ESCAPE '\\'";
    }

    private static String escapeLike(String text) {
        return text.replace("\\", "\\\\").replace("%", "\\%")
                .replace("_", "\\_");
    }

    private List<?> requireList(FieldDef field, Object value) {
        if (value instanceof List<?> list) {
            return list;
        }
        throw notAllowed("Trường " + field.name() + ": cần danh sách giá trị");
    }

    private String requireText(FieldDef field, Object value) {
        if (value instanceof String text) {
            return text;
        }
        throw notAllowed("Trường " + field.name() + ": cần chuỗi");
    }

    /** Giá trị bind theo kiểu trường; decimal chuỗi, không float. */
    Object bindValue(FieldDef field, Object value) {
        if (value == null) {
            throw notAllowed("Trường " + field.name()
                    + ": giá trị lọc không được null, dùng isNull");
        }
        return switch (FieldTypes.storageKind(field)) {
            case NUMERIC -> numericValue(field, value);
            case BOOLEAN -> booleanValue(field, value);
            case DATE -> dateValue(field, value);
            case TIMESTAMP -> timestampValue(field, value);
            case TEXT, OTHER -> textValue(field, value);
        };
    }

    private Object numericValue(FieldDef field, Object value) {
        if (value instanceof BigDecimal decimal) {
            return decimal;
        }
        if (value instanceof String text) {
            try {
                return new BigDecimal(text.trim());
            } catch (NumberFormatException e) {
                throw notAllowed("Trường " + field.name()
                        + ": cần số dạng chuỗi thập phân");
            }
        }
        if (value instanceof Double || value instanceof Float) {
            throw notAllowed("Trường " + field.name()
                    + ": số lọc phải dạng chuỗi thập phân, không number float");
        }
        if (value instanceof Number number) {
            return BigDecimal.valueOf(number.longValue());
        }
        throw notAllowed("Trường " + field.name() + ": cần số dạng chuỗi");
    }

    private Object booleanValue(FieldDef field, Object value) {
        if (value instanceof Boolean bool) {
            return bool;
        }
        if (value instanceof String text
                && (text.equalsIgnoreCase("true")
                || text.equalsIgnoreCase("false"))) {
            return Boolean.valueOf(text);
        }
        throw notAllowed("Trường " + field.name() + ": cần true/false");
    }

    private Object dateValue(FieldDef field, Object value) {
        try {
            LocalDate date = value instanceof LocalDate local ? local
                    : LocalDate.parse(value.toString().trim());
            return date.atStartOfDay(java.time.ZoneOffset.UTC)
                    .toOffsetDateTime();
        } catch (Exception e) {
            throw notAllowed("Trường " + field.name()
                    + ": cần ngày ISO yyyy-MM-dd");
        }
    }

    private Object timestampValue(FieldDef field, Object value) {
        try {
            if (value instanceof OffsetDateTime odt) {
                return odt;
            }
            if (value instanceof Instant instant) {
                return OffsetDateTime.ofInstant(instant,
                        java.time.ZoneOffset.UTC);
            }
            String text = value.toString().trim();
            try {
                return OffsetDateTime.parse(text);
            } catch (Exception ignored) {
                return OffsetDateTime.ofInstant(Instant.parse(text),
                        java.time.ZoneOffset.UTC);
            }
        } catch (Exception e) {
            throw notAllowed("Trường " + field.name()
                    + ": cần datetime ISO có múi giờ");
        }
    }

    private Object textValue(FieldDef field, Object value) {
        if (value instanceof UUID uuid) {
            return uuid.toString();
        }
        if (value instanceof String text) {
            return text;
        }
        throw notAllowed("Trường " + field.name() + ": cần chuỗi");
    }

    FieldDef requireField(String name) {
        if (name == null) {
            throw notAllowed("Thiếu tên trường lọc");
        }
        FieldDef field = def.field(name);
        if (field == null) {
            throw notAllowed("Trường " + name
                    + " không có trong định nghĩa loại " + def.typeKey());
        }
        if (access != null && gate != null) {
            // GĐ5 điều khoản quan trọng nhất: trường ẩn/không đồng
            // nhất cấm ở mọi vị trí truy vấn, lỗi nêu trường.
            gate.assertFieldQueryable(access, name);
        }
        if ((field.sensitive() || tainted.contains(name))
                && (access == null || gate == null
                        || access.operation()
                                == com.example.spike.recordstore.api
                                        .Operation.EXPORT)) {
            // CRM lát B: có cổng thì sàn quyền là readable đồng
            // nhất do gate.assertFieldQueryable ở trên quyết —
            // actor đọc được giá trị trên mọi hàng trong phạm vi
            // thì lọc/tìm/tổng hợp không lộ thêm gì; thiếu quyền
            // (partial/hidden) đã bị chối trước khi tới đây.
            // Không cổng (đường nội bộ/test cũ) hoặc EXPORT:
            // fail-closed cấm cứng như QA GĐ5 #3.
            throw notAllowed("Trường " + name + " không được phép lọc");
        }
        requireSafeName(name);
        return field;
    }

    static void requireSafeName(String name) {
        if (!name.matches("[A-Za-z_][A-Za-z0-9_]*")) {
            throw notAllowed("Tên trường " + name + " không hợp lệ");
        }
    }

    /** Biểu thức SQL đọc trường: slot ready thắng, còn lại JSONB. */
    String fieldExpression(FieldDef field, String alias) {
        PromotionRegistry.Slot slot = slots.get(field.name());
        if (slot != null && slot.ready()) {
            return alias + "." + slot.column();
        }
        return PromotionRegistry.jsonbExpression(field, alias);
    }

    boolean isSortable(FieldDef field) {
        return FieldTypes.isPromoted(field) || field.indexed()
                || field.searchable();
    }

    CompiledSort compileSort(List<RecordQuery.SortKey> sort, String alias) {
        List<RecordQuery.SortKey> keys = sort == null ? List.of() : sort;
        if (keys.size() > MAX_SORT_KEYS) {
            throw notAllowed("Sắp xếp tối đa " + MAX_SORT_KEYS + " khoá");
        }
        List<String> expressions = new ArrayList<>();
        List<Boolean> ascending = new ArrayList<>();
        List<FieldDef> fields = new ArrayList<>();
        List<String> names = new ArrayList<>();
        List<String> orderParts = new ArrayList<>();
        for (RecordQuery.SortKey key : keys) {
            String expr;
            FieldDef field = null;
            if (isSystemSortField(key.field())) {
                expr = alias + "." + systemColumn(key.field());
            } else {
                field = requireField(key.field());
                if (!isSortable(field)) {
                    throw notAllowed("Trường " + key.field()
                            + " chưa khai indexed/promotion, không sắp xếp được");
                }
                expr = fieldExpression(field, alias);
            }
            expressions.add(expr);
            ascending.add(key.ascending());
            fields.add(field);
            names.add(key.field());
            orderParts.add(expr + (key.ascending() ? " ASC" : " DESC")
                    + " NULLS LAST");
        }
        orderParts.add(alias + ".id ASC");
        return new CompiledSort(String.join(", ", orderParts),
                expressions, ascending, fields, names);
    }

    static boolean isSystemTextField(String name) {
        return name != null && (name.equals("status")
                || name.equals("createdBy")
                || name.equals("updatedBy")
                || name.equals("businessKey")
                || name.equals("externalId"));
    }

    static String systemTextColumn(String name) {
        return switch (name) {
            case "createdBy" -> "created_by";
            case "updatedBy" -> "updated_by";
            case "businessKey" -> "business_key";
            case "externalId" -> "external_id";
            default -> "status";
        };
    }

    private String requireTextValue(
            RecordQuery.FilterNode.Comparison cmp) {
        if (cmp.value() instanceof String text) {
            return text;
        }
        throw notAllowed("Trường " + cmp.field() + ": cần chuỗi");
    }

    static boolean isSystemSortField(String name) {
        return name != null && (name.equals("createdAt")
                || name.equals("updatedAt") || name.equals("status")
                || name.equals("businessKey") || name.equals("externalId")
                || name.equals("lineNo"));
    }

    static String systemColumn(String name) {
        return switch (name) {
            case "createdAt" -> "created_at";
            case "updatedAt" -> "updated_at";
            case "businessKey" -> "business_key";
            case "externalId" -> "external_id";
            case "lineNo" -> "line_no";
            default -> "status";
        };
    }

    /**
     * Vị từ keyset cho trang sau cursor: OR-chain theo từng khoá,
     * NULLS LAST cả hai chiều, id làm khoá cuối xác định.
     */
    CompiledFilter keysetPredicate(CompiledSort sort, String cursor,
                                   String alias) {
        List<String> values = CursorCodec.decode(cursor,
                sort.expressions().size());
        List<Object> params = new ArrayList<>();
        List<String> alternatives = new ArrayList<>();
        for (int i = 0; i <= sort.expressions().size(); i++) {
            List<String> conjuncts = new ArrayList<>();
            for (int j = 0; j < i; j++) {
                conjuncts.add(equality(sort, j, values.get(j), params));
            }
            if (i < sort.expressions().size()) {
                conjuncts.add(strictlyAfter(sort, i, values.get(i), params));
            } else {
                params.add(UUID.fromString(values.get(values.size() - 1)));
                conjuncts.add(alias + ".id > ?");
            }
            alternatives.add("(" + String.join(" AND ", conjuncts) + ")");
        }
        return new CompiledFilter(
                "(" + String.join(" OR ", alternatives) + ")", params);
    }

    private String equality(CompiledSort sort, int index, String rawValue,
                            List<Object> params) {
        String expr = sort.expressions().get(index);
        if (rawValue == null) {
            return expr + " IS NULL";
        }
        params.add(cursorBindValue(sort, index, rawValue));
        return expr + " = ?";
    }

    private String strictlyAfter(CompiledSort sort, int index,
                                 String rawValue, List<Object> params) {
        String expr = sort.expressions().get(index);
        if (rawValue == null) {
            // Đang ở vùng NULL cuối thứ tự: chỉ id phân định tiếp,
            // nhánh id ở alternative cuối xử lý; nhánh này rỗng.
            return "FALSE";
        }
        params.add(cursorBindValue(sort, index, rawValue));
        String operator = sort.ascending().get(index) ? ">" : "<";
        return "(" + expr + " " + operator + " ? OR " + expr + " IS NULL)";
    }

    private Object cursorBindValue(CompiledSort sort, int index,
                                   String rawValue) {
        FieldDef field = sort.fields().get(index);
        if (field == null) {
            String name = sort.names().get(index);
            if (name.equals("lineNo")) {
                return Integer.valueOf(rawValue);
            }
            if (name.equals("createdAt") || name.equals("updatedAt")) {
                return OffsetDateTime.parse(rawValue);
            }
            return rawValue;
        }
        return bindValue(field, rawValue);
    }

    static RecordStoreException notAllowed(String message) {
        return new RecordStoreException(
                ErrorCodes.QUERY_FIELD_NOT_ALLOWED, message);
    }
}
