package com.example.spike.recordstore.application;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.example.spike.recordmodel.api.FieldDef;
import com.example.spike.recordmodel.api.FieldKind;
import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.CompiledAccess;
import com.example.spike.recordstore.api.ErrorCodes;
import com.example.spike.recordstore.api.Operation;
import com.example.spike.recordstore.api.RecordQuery;
import com.example.spike.recordstore.api.RecordStoreException;
import com.example.spike.recordstore.domain.FieldTypes;

/**
 * Biên dịch bộ lọc xuất Excel sang SQL trên JSONB (alias
 * {@code r}). Mọi trường lọc phải qua
 * {@code assertFieldQueryable} của cổng EXPORT — trường ẩn/
 * sensitive/không đồng nhất bị chối nêu trường, không thành
 * oracle. Giá trị bind tham số, ép kiểu theo trường bằng hàm
 * safe-cast của V32; trường con qua {@code ChildExists} kiểm
 * quyền READ loại con như query thường.
 */
final class ExcelFilterCompiler {

    private static final int MAX_DEPTH = 3;
    private static final int MAX_NODES = 100;

    private final ExcelSupport support;
    private final ActorContext actor;
    private int nodes;

    ExcelFilterCompiler(ExcelSupport support, ActorContext actor) {
        this.support = support;
        this.actor = actor;
    }

    record Compiled(String sql, List<Object> params) {
    }

    Compiled compile(ExcelSupport.TypeContext context,
                     CompiledAccess access,
                     RecordQuery.FilterNode filter) {
        if (filter == null) {
            return new Compiled("TRUE", List.of());
        }
        List<Object> params = new ArrayList<>();
        String sql = node(context, access, filter, "r", 0, params);
        return new Compiled(sql, params);
    }

    /** Mô tả bộ lọc dạng đọc được cho trang thông tin file xuất. */
    static String describe(RecordQuery.FilterNode filter) {
        if (filter == null) {
            return "";
        }
        StringBuilder out = new StringBuilder();
        describe(filter, out);
        return out.toString();
    }

    private static void describe(RecordQuery.FilterNode node,
                                 StringBuilder out) {
        switch (node) {
            case RecordQuery.FilterNode.And and -> join(and.children(),
                    " VÀ ", out);
            case RecordQuery.FilterNode.Or or -> join(or.children(),
                    " HOẶC ", out);
            case RecordQuery.FilterNode.Not not -> {
                out.append("KHÔNG (");
                describe(not.child(), out);
                out.append(")");
            }
            case RecordQuery.FilterNode.Comparison cmp -> out
                    .append(cmp.field()).append(" ")
                    .append(cmp.op()).append(" ")
                    .append(String.valueOf(cmp.value()));
            case RecordQuery.FilterNode.IsNull isNull -> out
                    .append(isNull.field())
                    .append(isNull.negated() ? " có giá trị"
                            : " trống");
            case RecordQuery.FilterNode.ReferenceEq ref -> out
                    .append(ref.field()).append(" = ")
                    .append(ref.targetId());
            case RecordQuery.FilterNode.ChildExists child -> {
                out.append("có dòng con ").append(child.childField());
                if (child.filter() != null) {
                    out.append(" (");
                    describe(child.filter(), out);
                    out.append(")");
                }
            }
        }
    }

    private static void join(List<RecordQuery.FilterNode> children,
                             String separator, StringBuilder out) {
        out.append("(");
        for (int i = 0; i < children.size(); i++) {
            if (i > 0) {
                out.append(separator);
            }
            describe(children.get(i), out);
        }
        out.append(")");
    }

    private String node(ExcelSupport.TypeContext context,
                        CompiledAccess access,
                        RecordQuery.FilterNode node, String alias,
                        int depth, List<Object> params) {
        if (++nodes > MAX_NODES || depth > MAX_DEPTH) {
            throw validation("Bộ lọc quá phức tạp");
        }
        return switch (node) {
            case RecordQuery.FilterNode.And and -> joinSql(context,
                    access, and.children(), alias, depth, params,
                    " AND ");
            case RecordQuery.FilterNode.Or or -> joinSql(context,
                    access, or.children(), alias, depth, params,
                    " OR ");
            case RecordQuery.FilterNode.Not not -> "NOT (" + node(
                    context, access, not.child(), alias, depth + 1,
                    params) + ")";
            case RecordQuery.FilterNode.Comparison cmp -> comparison(
                    context, access, cmp, alias, params);
            case RecordQuery.FilterNode.IsNull isNull -> {
                String expr = fieldExpression(context, access,
                        isNull.field(), alias);
                yield expr + (isNull.negated() ? " IS NOT NULL"
                        : " IS NULL");
            }
            case RecordQuery.FilterNode.ReferenceEq ref -> {
                support.gate().assertFieldQueryable(access, ref.field());
                FieldDef field = requireField(context, ref.field());
                if (field.effectiveKind() != FieldKind.REFERENCE) {
                    throw validation("Trường " + ref.field()
                            + " không phải tham chiếu");
                }
                params.add(ref.targetId() == null ? null
                        : ref.targetId().toString());
                yield alias + ".data->>'" + field.name() + "' = ?";
            }
            case RecordQuery.FilterNode.ChildExists child ->
                    childExists(context, child, alias, depth, params);
        };
    }

    private String joinSql(ExcelSupport.TypeContext context,
                           CompiledAccess access,
                           List<RecordQuery.FilterNode> children,
                           String alias, int depth,
                           List<Object> params, String separator) {
        if (children == null || children.isEmpty()) {
            return "TRUE";
        }
        List<String> parts = new ArrayList<>();
        for (RecordQuery.FilterNode child : children) {
            parts.add("(" + node(context, access, child, alias,
                    depth + 1, params) + ")");
        }
        return String.join(separator, parts);
    }

    private String comparison(ExcelSupport.TypeContext context,
                              CompiledAccess access,
                              RecordQuery.FilterNode.Comparison cmp,
                              String alias, List<Object> params) {
        String expr = fieldExpression(context, access, cmp.field(),
                alias);
        FieldDef field = context.definition().field(cmp.field());
        return switch (cmp.op()) {
            case EQ -> {
                params.add(coerce(field, cmp.field(), cmp.value()));
                yield expr + " = ?";
            }
            case NE -> {
                params.add(coerce(field, cmp.field(), cmp.value()));
                yield expr + " IS DISTINCT FROM ?";
            }
            case LT -> {
                params.add(coerce(field, cmp.field(), cmp.value()));
                yield expr + " < ?";
            }
            case LTE -> {
                params.add(coerce(field, cmp.field(), cmp.value()));
                yield expr + " <= ?";
            }
            case GT -> {
                params.add(coerce(field, cmp.field(), cmp.value()));
                yield expr + " > ?";
            }
            case GTE -> {
                params.add(coerce(field, cmp.field(), cmp.value()));
                yield expr + " >= ?";
            }
            case IN -> {
                List<?> values = requireList(cmp);
                if (values.isEmpty()) {
                    yield "FALSE";
                }
                List<String> marks = new ArrayList<>();
                for (Object value : values) {
                    params.add(coerce(field, cmp.field(), value));
                    marks.add("?");
                }
                yield expr + " IN (" + String.join(", ", marks) + ")";
            }
            case RANGE -> {
                List<?> values = requireList(cmp);
                if (values.size() != 2) {
                    throw validation("Lọc khoảng trường " + cmp.field()
                            + " cần hai đầu");
                }
                params.add(coerce(field, cmp.field(), values.get(0)));
                params.add(coerce(field, cmp.field(), values.get(1)));
                yield expr + " BETWEEN ? AND ?";
            }
            case CONTAINS -> {
                params.add("%" + escapeLike(textValue(cmp)) + "%");
                yield expr + " ILIKE ? ESCAPE '\\'";
            }
            case STARTS_WITH -> {
                params.add(escapeLike(textValue(cmp)) + "%");
                yield expr + " ILIKE ? ESCAPE '\\'";
            }
            case ENDS_WITH -> {
                params.add("%" + escapeLike(textValue(cmp)));
                yield expr + " ILIKE ? ESCAPE '\\'";
            }
        };
    }

    private String childExists(ExcelSupport.TypeContext context,
                               RecordQuery.FilterNode.ChildExists child,
                               String alias, int depth,
                               List<Object> params) {
        FieldDef field = requireField(context, child.childField());
        if (field.effectiveKind() != FieldKind.CHILD_COLLECTION
                || field.child() == null) {
            throw validation("Trường " + child.childField()
                    + " không phải tập dòng con");
        }
        ExcelSupport.TypeContext childContext = support.typeContext(
                actor, field.child().childTypeKey());
        CompiledAccess childAccess = support.authorize(actor,
                childContext.definition(), Operation.READ);
        String childAlias = "c" + depth;
        StringBuilder sql = new StringBuilder("EXISTS (SELECT 1 FROM"
                + " record_instance " + childAlias + " WHERE "
                + childAlias + ".tenant_id = " + alias + ".tenant_id"
                + " AND " + childAlias + ".type_key = ?"
                + " AND " + childAlias + ".parent_id = " + alias + ".id"
                + " AND " + childAlias + ".deleted_at IS NULL"
                + " AND (" + childAccess.sqlPredicate()
                        .replaceAll("\\br\\.", childAlias + ".")
                + ")");
        params.add(field.child().childTypeKey());
        params.addAll(childAccess.params());
        if (child.filter() != null) {
            sql.append(" AND (").append(node(childContext, childAccess,
                    child.filter(), childAlias, depth + 1, params))
                    .append(")");
        }
        return sql.append(")").toString();
    }

    /**
     * Biểu thức SQL của một trường lọc sau khi cổng cho phép.
     * Trường hệ thống map cột thật; trường dữ liệu đi JSONB +
     * safe-cast theo kiểu lưu trữ.
     */
    private String fieldExpression(ExcelSupport.TypeContext context,
                                   CompiledAccess access, String name,
                                   String alias) {
        support.gate().assertFieldQueryable(access, name);
        String system = switch (name == null ? "" : name) {
            case "id" -> alias + ".id";
            case "status" -> alias + ".status";
            case "businessKey" -> alias + ".business_key";
            case "externalId" -> alias + ".external_id";
            case "createdAt" -> alias + ".created_at";
            case "updatedAt" -> alias + ".updated_at";
            case "createdBy" -> alias + ".created_by";
            case "updatedBy" -> alias + ".updated_by";
            default -> null;
        };
        if (system != null) {
            return system;
        }
        FieldDef field = requireField(context, name);
        if (field.effectiveKind() == FieldKind.CHILD_COLLECTION
                || field.effectiveKind() == FieldKind.RELATION) {
            throw validation("Trường " + name
                    + " không lọc trực tiếp được");
        }
        String raw = alias + ".data->>'" + field.name() + "'";
        String cast = FieldTypes.safeCastFunction(
                FieldTypes.storageKind(field));
        return cast == null ? raw : cast + "(" + raw + ")";
    }

    private FieldDef requireField(ExcelSupport.TypeContext context,
                                  String name) {
        FieldDef field = name == null ? null
                : context.definition().field(name);
        if (field == null) {
            throw validation("Trường lọc " + name
                    + " không có trong định nghĩa loại");
        }
        return field;
    }

    private Object coerce(FieldDef field, String name, Object value) {
        if (value == null) {
            return null;
        }
        try {
            if (field == null) {
                return switch (name) {
                    case "id" -> UUID.fromString(
                            String.valueOf(value).trim());
                    case "createdAt", "updatedAt" -> Instant.parse(
                            String.valueOf(value).trim());
                    default -> String.valueOf(value);
                };
            }
            return switch (FieldTypes.storageKind(field)) {
                case NUMERIC -> new BigDecimal(
                        String.valueOf(value).trim());
                case BOOLEAN -> value instanceof Boolean bool ? bool
                        : Boolean.parseBoolean(
                                String.valueOf(value).trim());
                case DATE -> LocalDate.parse(
                        String.valueOf(value).trim());
                case TIMESTAMP -> Instant.parse(
                        String.valueOf(value).trim());
                case TEXT, OTHER -> String.valueOf(value);
            };
        } catch (RuntimeException e) {
            throw validation("Giá trị lọc trường " + name
                    + " không hợp kiểu");
        }
    }

    private List<?> requireList(
            RecordQuery.FilterNode.Comparison cmp) {
        if (cmp.value() instanceof List<?> list) {
            return list;
        }
        throw validation("Lọc trường " + cmp.field()
                + " cần danh sách giá trị");
    }

    private String textValue(RecordQuery.FilterNode.Comparison cmp) {
        if (cmp.value() == null) {
            throw validation("Lọc trường " + cmp.field()
                    + " thiếu giá trị");
        }
        return String.valueOf(cmp.value());
    }

    private static String escapeLike(String value) {
        return value.replace("\\", "\\\\").replace("%", "\\%")
                .replace("_", "\\_");
    }

    private static RecordStoreException validation(String message) {
        return new RecordStoreException(ErrorCodes.VALIDATION_FAILED,
                message);
    }
}
